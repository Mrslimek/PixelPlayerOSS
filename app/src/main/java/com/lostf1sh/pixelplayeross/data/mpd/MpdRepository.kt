@file:Suppress("DEPRECATION")

package com.lostf1sh.pixelplayeross.data.mpd

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.database.AlbumEntity
import com.lostf1sh.pixelplayeross.data.database.ArtistEntity
import com.lostf1sh.pixelplayeross.data.database.MpdDao
import com.lostf1sh.pixelplayeross.data.database.MpdPlaylistEntity
import com.lostf1sh.pixelplayeross.data.database.MpdSongEntity
import com.lostf1sh.pixelplayeross.data.database.MusicDao
import com.lostf1sh.pixelplayeross.data.database.SongArtistCrossRef
import com.lostf1sh.pixelplayeross.data.database.SongEntity
import com.lostf1sh.pixelplayeross.data.database.SourceType
import com.lostf1sh.pixelplayeross.data.database.toEntity
import com.lostf1sh.pixelplayeross.data.database.toSong
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdCredentials
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdSong
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdStatus
import com.lostf1sh.pixelplayeross.data.network.mpd.MpdApiService
import com.lostf1sh.pixelplayeross.data.preferences.PlaylistPreferencesRepository
import com.lostf1sh.pixelplayeross.data.preferences.UserPreferencesRepository
import com.lostf1sh.pixelplayeross.data.stream.BulkSyncResult
import com.lostf1sh.pixelplayeross.data.stream.CloudMusicUtils
import com.lostf1sh.pixelplayeross.utils.GenreParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.absoluteValue
import androidx.core.content.edit

/**
 * Repository for MPD (Music Player Daemon) servers.
 *
 * Mirrors the Navidrome repository's structure (encrypted credential prefs,
 * cache tables, unified-library projection, app-playlist mirrors), adapted to
 * MPD's model: songs are identified by server-relative paths, the library is
 * fetched with a single `listallinfo`, playlists are named stored playlists,
 * and playback is server-side — the local player consumes the server's httpd
 * stream (see [getStreamUrl]) while transport commands go to the server.
 */
@Suppress("DEPRECATION")
@Singleton
class MpdRepository @Inject constructor(
    private val api: MpdApiService,
    private val dao: MpdDao,
    private val musicDao: MusicDao,
    private val playlistPreferencesRepository: PlaylistPreferencesRepository,
    private val userPreferencesRepository: UserPreferencesRepository,
    @ApplicationContext private val context: Context
) {
    companion object {
        const val SYNC_THRESHOLD_MS = 24 * 60 * 60 * 1000L
        private const val TAG = "MpdRepo"
        private const val PREFS_NAME = "mpd_prefs"
        private const val KEY_HOST = "host"
        private const val KEY_PORT = "port"
        private const val KEY_PASSWORD = "password"
        private const val KEY_STREAM_PORT = "stream_port"
        private const val KEY_STREAM_PATH = "stream_path"
        private const val KEY_PLAY_DESTINATION = "play_destination"
        private const val KEY_LAST_PLAYBACK_WAS_MPD = "last_playback_was_mpd"
        private const val KEY_LAST_FULL_SYNC = "last_full_sync"

        private const val MPD_SONG_ID_OFFSET = 12_000_000_000_000L
        private const val MPD_ALBUM_ID_OFFSET = 13_000_000_000_000L
        private const val MPD_ARTIST_ID_OFFSET = 14_000_000_000_000L
        private const val MPD_PARENT_DIRECTORY = "/Cloud/MPD"
        private const val MPD_GENRE = GenreParser.MPD_PLACEHOLDER
        private const val MPD_PLAYLIST_PREFIX = "mpd_playlist:"
        const val LIBRARY_PLAYLIST_ID = "__library__"

        private const val NOW_PLAYING_POLL_INTERVAL_MS = 3_000L
    }

    private val prefs: SharedPreferences = createCredentialPrefs()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var nowPlayingPollJob: Job? = null

    private fun createEncryptedPrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun createCredentialPrefs(): SharedPreferences = try {
        createEncryptedPrefs()
    } catch (e: Exception) {
        Timber.e(e, "$TAG: EncryptedSharedPreferences unreadable, deleting and recreating")
        context.deleteSharedPreferences(PREFS_NAME)
        try {
            createEncryptedPrefs()
        } catch (e2: Exception) {
            Timber.e(e2, "$TAG: Encrypted prefs unavailable, falling back to plain")
            context.getSharedPreferences("${PREFS_NAME}_plain", Context.MODE_PRIVATE)
        }
    }

    private val _isLoggedInFlow = MutableStateFlow(false)
    val isLoggedInFlow: StateFlow<Boolean> = _isLoggedInFlow.asStateFlow()

    /** Last successfully saved connection settings, for pre-filling the edit form. */
    var savedCredentials: MpdCredentials? = null
        private set

    private val _playDestinationFlow = MutableStateFlow(
        MpdPlayDestination.fromStorageKey(prefs.getString(KEY_PLAY_DESTINATION, null))
    )

    /** Where MPD audio should be heard; applied server-side on every play. */
    val playDestinationFlow: StateFlow<MpdPlayDestination> = _playDestinationFlow.asStateFlow()

    val playDestination: MpdPlayDestination
        get() = _playDestinationFlow.value

    fun setPlayDestination(destination: MpdPlayDestination) {
        _playDestinationFlow.value = destination
        prefs.edit { putString(KEY_PLAY_DESTINATION, destination.name) }
    }

    /**
     * Whether the user's last initiated playback session was MPD. Set when
     * playback is started on the server from this app, cleared when a local
     * song becomes current. Lets a cold start know that the restored
     * session belongs to the MPD server (whose snapshot is the truth),
     * without asking the (possibly still empty) local player.
     */
    var lastPlaybackWasMpd: Boolean
        get() = prefs.getBoolean(KEY_LAST_PLAYBACK_WAS_MPD, false)
        set(value) {
            prefs.edit { putBoolean(KEY_LAST_PLAYBACK_WAS_MPD, value) }
        }

    private val _nowPlayingSongFlow = MutableStateFlow<MpdSong?>(null)
    val nowPlayingSongFlow: StateFlow<MpdSong?> = _nowPlayingSongFlow.asStateFlow()

    private val _nowPlayingStatusFlow = MutableStateFlow<MpdStatus?>(null)
    val nowPlayingStatusFlow: StateFlow<MpdStatus?> = _nowPlayingStatusFlow.asStateFlow()

    private val _serverSnapshotFlow =
        MutableStateFlow<com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlaybackSnapshot?>(null)

    /**
     * The server-authoritative playback snapshot (status + current song +
     * queue). In MPD mode the player UI renders exclusively from this.
     */
    val serverSnapshotFlow: StateFlow<com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlaybackSnapshot?> =
        _serverSnapshotFlow.asStateFlow()

    @Volatile
    private var cachedQueueVersion: Int = -1

    @Volatile
    private var cachedQueueLength: Int = -1

    @Volatile
    private var cachedQueueSongs: List<com.lostf1sh.pixelplayeross.data.mpd.model.MpdSong> =
        emptyList()

    init {
        initFromSavedCredentials()
        if (isLoggedIn) startNowPlayingPolling()
    }

    private fun initFromSavedCredentials() {
        val host = prefs.getString(KEY_HOST, null)
        if (host.isNullOrBlank()) return

        val credentials = MpdCredentials(
            host = host,
            port = prefs.getInt(KEY_PORT, MpdCredentials.DEFAULT_PORT),
            password = prefs.getString(KEY_PASSWORD, "").orEmpty(),
            streamPort = prefs.getInt(KEY_STREAM_PORT, MpdCredentials.DEFAULT_STREAM_PORT),
            streamPath = prefs.getString(KEY_STREAM_PATH, MpdCredentials.DEFAULT_STREAM_PATH)
                ?: MpdCredentials.DEFAULT_STREAM_PATH
        )
        if (!credentials.isValid) {
            Timber.w("$TAG: Ignoring invalid saved MPD settings: ${credentials.connectionValidationError()}")
            api.clearCredentials()
            _isLoggedInFlow.value = false
            return
        }
        api.setCredentials(credentials)
        savedCredentials = credentials
        _isLoggedInFlow.value = true
        Timber.d("$TAG: Restored MPD settings for ${credentials.normalizedHost}:${credentials.port}")
    }

    val isLoggedIn: Boolean
        get() = _isLoggedInFlow.value

    val serverHost: String?
        get() = prefs.getString(KEY_HOST, null)

    val serverPort: Int
        get() = prefs.getInt(KEY_PORT, MpdCredentials.DEFAULT_PORT)

    var lastFullSyncTime: Long
        get() = prefs.getLong(KEY_LAST_FULL_SYNC, 0L)
        set(value) = prefs.edit { putLong(KEY_LAST_FULL_SYNC, value) }

    /**
     * Connect to an MPD server with the given settings.
     *
     * @return Result with the normalized host on success, error on failure
     */
    suspend fun login(
        host: String,
        port: Int,
        password: String,
        streamPort: Int,
        streamPath: String
    ): Result<String> {
        return withContext(Dispatchers.IO) {
            try {
                val credentials = MpdCredentials(
                    host = host,
                    port = port,
                    password = password,
                    streamPort = streamPort,
                    streamPath = streamPath
                )
                val validationError = credentials.connectionValidationError()
                if (validationError != null) {
                    api.clearCredentials()
                    return@withContext Result.failure(IllegalArgumentException(validationError))
                }
                api.setCredentials(credentials)

                val pingResult = api.ping()
                if (pingResult.isFailure) {
                    api.clearCredentials()
                    return@withContext Result.failure(
                        pingResult.exceptionOrNull() ?: Exception("Connection failed")
                    )
                }

                prefs.edit {
                    putString(KEY_HOST, credentials.normalizedHost)
                        .putInt(KEY_PORT, credentials.port)
                        .putString(KEY_PASSWORD, password)
                        .putInt(KEY_STREAM_PORT, credentials.streamPort)
                        .putString(KEY_STREAM_PATH, credentials.streamPath.trim().trimStart('/'))
                }

                savedCredentials = credentials
                _isLoggedInFlow.value = true
                startNowPlayingPolling()
                Timber.d("$TAG: Login successful for ${credentials.normalizedHost}:${credentials.port}")
                Result.success(credentials.normalizedHost)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.e(e, "$TAG: Login failed")
                api.clearCredentials()
                _isLoggedInFlow.value = false
                Result.failure(e)
            }
        }
    }

    /**
     * Logout and clear all cached data.
     */
    suspend fun logout() {
        Timber.d("$TAG: Logging out")
        stopNowPlayingPolling()
        api.clearCredentials()
        prefs.edit { clear() }

        dao.getAllPlaylistsList().forEach { playlist ->
            deleteAppPlaylistForMpdPlaylist(playlist.id)
        }

        savedCredentials = null
        dao.clearAllSongs()
        musicDao.clearAllMpdSongs()
        dao.clearAllPlaylists()
        _playDestinationFlow.value = MpdPlayDestination.PHONE
        _nowPlayingSongFlow.value = null
        _nowPlayingStatusFlow.value = null
        _serverSnapshotFlow.value = null
        cachedQueueVersion = -1
        cachedQueueLength = -1
        cachedQueueSongs = emptyList()
        _isLoggedInFlow.value = false
    }

    // ------------------------------------------------------------ now playing

    private fun startNowPlayingPolling() {
        if (nowPlayingPollJob?.isActive == true) return
        nowPlayingPollJob = scope.launch {
            var consecutiveFailures = 0
            while (isLoggedIn) {
                val ok = refreshNowPlaying()
                // Back off while the server is unreachable so a dead network
                // cannot monopolize the shared connection mutex: transport
                // taps would otherwise queue behind 10s+ timeouts.
                val backoffMs = when {
                    ok -> {
                        consecutiveFailures = 0
                        NOW_PLAYING_POLL_INTERVAL_MS
                    }
                    consecutiveFailures == 0 -> 6_000L
                    consecutiveFailures == 1 -> 12_000L
                    else -> 30_000L
                }
                if (!ok) consecutiveFailures++
                delay(backoffMs)
            }
        }
    }

    private fun stopNowPlayingPolling() {
        nowPlayingPollJob?.cancel()
        nowPlayingPollJob = null
    }

    /**
     * Fetches status + current song once (and the queue when the playlist
     * version/length changed) and publishes the authoritative snapshot.
     */
    suspend fun refreshNowPlaying(): Boolean {
        if (!isLoggedIn) return false
        val status = api.getStatus().getOrNull() ?: return false
        val song = if (status.state != "stop") {
            api.getCurrentSong().getOrNull()
        } else {
            null
        }
        val queue = if (
            status.playlistVersion != cachedQueueVersion ||
            status.playlistLength != cachedQueueLength
        ) {
            val fetched = api.queueInfo().getOrNull()
            if (fetched != null) {
                cachedQueueSongs = fetched
                    .sortedBy { it.position }
                    .mapNotNull { it.song }
                cachedQueueVersion = status.playlistVersion
                cachedQueueLength = status.playlistLength
            }
            cachedQueueSongs
        } else {
            cachedQueueSongs
        }
        _nowPlayingStatusFlow.value = status
        _nowPlayingSongFlow.value = song
        _serverSnapshotFlow.value =
            com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlaybackSnapshot(
                status = status,
                currentSong = song,
                queue = queue,
                fetchedAtMs = System.currentTimeMillis()
            )
        return true
    }

    // --------------------------------------------------------------- playback

    /**
     * The httpd stream URL on this server (the single live stream all MPD
     * songs resolve to — MPD streams whatever it currently plays).
     */
    fun getStreamUrl(): String? = api.getStreamUrl()

    /**
     * Replaces the server queue with the MPD songs from [songs] (in order) and
     * starts playing [startSong] on the server. Local playback should then
     * consume [getStreamUrl]; the server advances through the queue itself.
     */
    suspend fun playSongsOnServer(songs: List<Song>, startSong: Song): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val mpdSongs = songs.filter { !it.mpdPath.isNullOrBlank() }
        if (mpdSongs.isEmpty()) return Result.failure(Exception("No MPD songs in queue"))
        val startIndex = mpdSongs.indexOfFirst { it.id == startSong.id }.coerceAtLeast(0)
        val result = api.playQueue(mpdSongs.mapNotNull { it.mpdPath }, startIndex, playDestination)
        if (result.isSuccess) {
            // Remember that the user's last initiated session was MPD so a
            // cold start can re-establish the MPD context from the server
            // snapshot alone (the local player may have no item yet).
            prefs.edit { putBoolean(KEY_LAST_PLAYBACK_WAS_MPD, true) }
            scope.launch { refreshNowPlaying() }
        }
        return result
    }

    suspend fun seekOnServer(positionMs: Long): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        return api.seekCur(positionMs / 1000f)
    }

    /** Applies the persisted [playDestination] to the server outputs immediately. */
    suspend fun applyPlayDestinationNow(): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        return api.applyPlayDestination(playDestination)
    }

    suspend fun setServerPaused(paused: Boolean): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val result = api.setPaused(paused)
        if (result.isSuccess) scope.launch { refreshNowPlaying() }
        return result
    }

    suspend fun nextOnServer(): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val result = api.next()
        if (result.isSuccess) screenRefreshSoon()
        return result
    }

    suspend fun previousOnServer(): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val result = api.previous()
        if (result.isSuccess) screenRefreshSoon()
        return result
    }

    suspend fun stopOnServer(): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val result = api.stop()
        if (result.isSuccess) scope.launch { refreshNowPlaying() }
        return result
    }

    /** [repeatMode] is a Media3 repeat mode (OFF / ONE / ALL). */
    suspend fun setServerRepeatMode(repeatMode: Int): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val (repeat, single) = when (repeatMode) {
            androidx.media3.common.Player.REPEAT_MODE_ONE -> true to true
            androidx.media3.common.Player.REPEAT_MODE_ALL -> true to false
            else -> false to false
        }
        val result = api.setRepeat(repeat, single)
        if (result.isSuccess) screenRefreshSoon()
        return result
    }

    suspend fun setShuffleOnServer(enabled: Boolean): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val result = api.setRandom(enabled)
        if (result.isSuccess) screenRefreshSoon()
        return result
    }

    /** Plays the already-queued server song at [path] (queue tap-to-play). */
    suspend fun playOnServerAt(path: String): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val entries = api.queueInfo().getOrElse { return Result.failure(it) }
        val entry = entries.firstOrNull { it.path == path }
            ?: return Result.failure(Exception("Song is not in the server queue: $path"))
        val result = api.playAtPosition(entry.position)
        if (result.isSuccess) screenRefreshSoon()
        return result
    }

    /** Removes [path] from the server queue; a no-op success when it is not queued there. */
    suspend fun removeFromServerQueue(path: String): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val entries = api.queueInfo().getOrElse { return Result.failure(it) }
        val entry = entries.firstOrNull { it.path == path } ?: return Result.success(Unit)
        val result = api.deleteQueueItem(entry.id)
        if (result.isSuccess) screenRefreshSoon()
        return result
    }

    /**
     * Moves [fromPath] to the server-queue position of [toPath]. Either path
     * may be absent from the (bounded) server queue, in which case this is a
     * no-op success — the local queue UI remains the source of truth locally.
     */
    suspend fun moveInServerQueue(fromPath: String, toPath: String): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val entries = api.queueInfo().getOrElse { return Result.failure(it) }
        val from = entries.firstOrNull { it.path == fromPath } ?: return Result.success(Unit)
        val to = entries.firstOrNull { it.path == toPath } ?: return Result.success(Unit)
        if (from.position == to.position) return Result.success(Unit)
        val result = api.moveQueueItem(from.position, to.position)
        if (result.isSuccess) screenRefreshSoon()
        return result
    }

    suspend fun setServerShuffle(enabled: Boolean): Result<Unit> {
        if (!isLoggedIn) return Result.failure(Exception("Not logged in"))
        val result = api.setRandom(enabled)
        if (result.isSuccess) screenRefreshSoon()
        return result
    }

    private fun screenRefreshSoon() {
        scope.launch {
            delay(300L)
            refreshNowPlaying()
        }
    }

    // --------------------------------------------------------------- syncing

    suspend fun syncLibrarySongs(
        onProgress: ((Float, String) -> Unit)? = null
    ): Result<Int> {
        if (!isLoggedIn) {
            return Result.failure(Exception("Not logged in"))
        }

        return withContext(Dispatchers.IO) {
            try {
                Timber.d("$TAG: Syncing library songs from server")
                onProgress?.invoke(0.1f, context.getString(R.string.dash_status_syncing_library))

                // One listallinfo round-trip returns the whole database. Navidrome syncs its
                // full library the same way; MPD's docs advise against client-side copies for
                // very large databases, which the unified-library design here accepts.
                val songs = api.listAllInfo().getOrElse { error ->
                    Timber.w(error, "$TAG: listallinfo failed, keeping cached library")
                    return@withContext Result.failure(error)
                }

                if (songs.isEmpty()) {
                    Timber.d("$TAG: No library songs found on server")
                    onProgress?.invoke(1f, context.getString(R.string.dash_status_no_songs_found))
                    return@withContext Result.success(0)
                }

                onProgress?.invoke(
                    0.95f,
                    context.getString(R.string.dash_status_saving_songs_format, songs.size)
                )
                val entities = songs.distinctBy { it.path }.map { it.toEntity(LIBRARY_PLAYLIST_ID) }
                dao.replaceLibrarySongs(entities)

                Timber.d("$TAG: Synced ${entities.size} library songs")
                onProgress?.invoke(1f, context.getString(R.string.dash_status_library_sync_complete))
                Result.success(entities.size)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.e(e, "$TAG: Failed to sync library songs")
                Result.failure(e)
            }
        }
    }

    suspend fun syncPlaylists(): Result<List<MpdPlaylistEntity>> {
        if (!isLoggedIn) {
            return Result.failure(Exception("Not logged in"))
        }

        return withContext(Dispatchers.IO) {
            try {
                Timber.d("$TAG: Syncing playlists")
                val playlists = api.listPlaylists().getOrElse { error ->
                    return@withContext Result.failure(error)
                }

                if (playlists.isEmpty()) {
                    val localCount = dao.getPlaylistCount()
                    if (localCount > 0) {
                        Timber.w("$TAG: Server returned empty playlists but we have $localCount locally. Aborting sync to prevent data loss.")
                        return@withContext Result.success(emptyList())
                    }
                }

                val now = System.currentTimeMillis()
                val entities = playlists.map { playlist ->
                    MpdPlaylistEntity(
                        id = playlist.id,
                        name = playlist.name,
                        songCount = dao.getPlaylistById(playlist.id)?.songCount ?: 0,
                        lastSyncTime = now
                    )
                }

                val localPlaylists = dao.getAllPlaylistsList()
                val remoteIds = entities.map { it.id }.toSet()
                val stalePlaylists = localPlaylists.filter { it.id !in remoteIds }

                if (stalePlaylists.isNotEmpty()) {
                    Timber.d("$TAG: Removing ${stalePlaylists.size} stale playlists")
                    stalePlaylists.forEach { stale ->
                        dao.deleteSongsByPlaylist(stale.id)
                        dao.deletePlaylist(stale.id)
                        deleteAppPlaylistForMpdPlaylist(stale.id)
                    }
                }

                entities.forEach { dao.insertPlaylist(it) }

                if (stalePlaylists.isNotEmpty()) {
                    syncUnifiedLibrarySongsFromMpd()
                }

                Timber.d("$TAG: Synced ${entities.size} playlists")
                Result.success(entities)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.e(e, "$TAG: Failed to sync playlists")
                Result.failure(e)
            }
        }
    }

    suspend fun syncPlaylistSongs(playlistId: String): Result<Int> {
        if (playlistId == LIBRARY_PLAYLIST_ID) {
            return syncLibrarySongs()
        }

        return withContext(Dispatchers.IO) {
            try {
                Timber.d("$TAG: Syncing songs for playlist $playlistId")
                val songs = api.listPlaylistInfo(playlistId).getOrElse { error ->
                    return@withContext Result.failure(error)
                }

                val entities = songs.map { it.toEntity(playlistId) }
                val playlistName = dao.getPlaylistById(playlistId)?.name ?: playlistId

                if (entities.isNotEmpty()) {
                    dao.deleteSongsByPlaylist(playlistId)
                    dao.insertSongs(entities)
                    updateAppPlaylistForMpdPlaylist(playlistId, playlistName, entities)
                } else {
                    Timber.d("$TAG: Playlist $playlistId is empty on server, clearing local cache")
                    dao.deleteSongsByPlaylist(playlistId)
                    updateAppPlaylistForMpdPlaylist(playlistId, playlistName, emptyList())
                }

                dao.getPlaylistById(playlistId)?.let { existing ->
                    dao.insertPlaylist(
                        existing.copy(
                            songCount = entities.size,
                            lastSyncTime = System.currentTimeMillis()
                        )
                    )
                }

                Timber.d("$TAG: Synced ${entities.size} songs for playlist $playlistId")
                Result.success(entities.size)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.e(e, "$TAG: Failed to sync playlist songs")
                Result.failure(e)
            }
        }
    }

    suspend fun syncAllPlaylistsAndSongs(
        onProgress: ((Float, String) -> Unit)? = null
    ): Result<BulkSyncResult> {
        return withContext(Dispatchers.IO) {
            var syncedSongCount = 0
            var failedPlaylistCount = 0

            onProgress?.invoke(0.05f, context.getString(R.string.dash_status_syncing_library))
            syncLibrarySongs { progress, message ->
                onProgress?.invoke(0.05f + (progress * 0.35f), message)
            }.fold(
                onSuccess = { count -> syncedSongCount += count },
                onFailure = { Timber.w(it, "$TAG: Failed syncing library songs") }
            )

            onProgress?.invoke(0.4f, context.getString(R.string.dash_status_fetching_playlists))
            val playlistResult = syncPlaylists().getOrElse {
                try {
                    syncUnifiedLibrarySongsFromMpd()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Timber.e(e, "$TAG: Failed to sync unified library after playlist fetch failure")
                }
                return@withContext Result.success(
                    BulkSyncResult(
                        playlistCount = 0,
                        syncedSongCount = syncedSongCount,
                        failedPlaylistCount = 0
                    )
                )
            }

            val totalPlaylists = playlistResult.size
            playlistResult.forEachIndexed { index, playlist ->
                val progressBase = 0.4f
                val progressStep = 0.5f / totalPlaylists.coerceAtLeast(1)
                val currentProgress = progressBase + (index * progressStep)

                onProgress?.invoke(
                    currentProgress,
                    context.getString(R.string.dash_status_syncing_playlist_format, playlist.name)
                )

                syncPlaylistSongs(playlist.id).fold(
                    onSuccess = { count -> syncedSongCount += count },
                    onFailure = {
                        failedPlaylistCount += 1
                        Timber.w(it, "$TAG: Failed syncing playlist ${playlist.id}")
                    }
                )
            }

            onProgress?.invoke(0.95f, context.getString(R.string.dash_status_updating_local))
            try {
                syncUnifiedLibrarySongsFromMpd()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Timber.e(e, "$TAG: Failed to sync unified library")
            }

            onProgress?.invoke(1f, context.getString(R.string.dash_status_sync_complete))

            if (failedPlaylistCount == 0) {
                lastFullSyncTime = System.currentTimeMillis()
            }

            Result.success(
                BulkSyncResult(
                    playlistCount = playlistResult.size,
                    syncedSongCount = syncedSongCount,
                    failedPlaylistCount = failedPlaylistCount
                )
            )
        }
    }

    // ------------------------------------------------------------------ reads

    fun getPlaylists(): Flow<List<MpdPlaylistEntity>> = dao.getAllPlaylists()
        .combine(dao.getLibrarySongCount()) { playlists, librarySongCount ->
            mpdPlaylistsWithLibraryFallback(
                playlists = playlists,
                librarySongCount = librarySongCount,
                libraryName = context.getString(R.string.dash_library_playlist_title)
            )
        }

    fun getPlaylistSongs(playlistId: String): Flow<List<Song>> {
        return dao.getSongsByPlaylist(playlistId).map { entities ->
            entities.map { it.toSong() }
        }
    }

    fun getAllSongs(): Flow<List<Song>> {
        return dao.getAllMpdSongs().map { entities ->
            entities.map { it.toSong() }
        }
    }

    /**
     * Searches the synced local cache (the full server library after sync),
     * rather than issuing a live MPD `search` per query.
     */
    suspend fun searchSongs(query: String, @Suppress("UNUSED_PARAMETER") limit: Int = 30): Result<List<Song>> {
        if (!isLoggedIn) {
            return Result.failure(Exception("Not logged in"))
        }
        return withContext(Dispatchers.IO) {
            Result.success(dao.searchSongs(query).first().map { it.toSong() })
        }
    }

    fun searchLocalSongs(query: String): Flow<List<Song>> {
        return dao.searchSongs(query).map { entities ->
            entities.map { it.toSong() }
        }
    }

    /** Cover art bytes for the song at [path] via `albumart`/`readpicture`, null when none. */
    suspend fun getAlbumArtBytes(path: String): ByteArray? =
        api.getAlbumArt(path).getOrNull()

    suspend fun deletePlaylist(playlistId: String) {
        if (playlistId == LIBRARY_PLAYLIST_ID) return

        dao.deleteSongsByPlaylist(playlistId)
        dao.deletePlaylist(playlistId)
        deleteAppPlaylistForMpdPlaylist(playlistId)
        syncUnifiedLibrarySongsFromMpd()
    }

    // ------------------------------------------------------- unified library

    /**
     * Sync MPD songs to the unified music library.
     */
    suspend fun syncUnifiedLibrarySongsFromMpd() {
        val mpdSongs = dao.getAllMpdSongsList()
        val existingUnifiedIds = musicDao.getAllMpdSongIds()

        if (mpdSongs.isEmpty()) {
            if (existingUnifiedIds.isNotEmpty()) {
                musicDao.clearAllMpdSongs()
            }
            return
        }

        val groupByAlbumArtist = userPreferencesRepository.groupByAlbumArtistFlow.first()

        val songs = ArrayList<SongEntity>(mpdSongs.size)
        val artists = LinkedHashMap<Long, ArtistEntity>()
        val albums = LinkedHashMap<Long, AlbumEntity>()
        val crossRefs = mutableListOf<SongArtistCrossRef>()

        mpdSongs.forEach { mpdSong ->
            val songId = toUnifiedSongId(mpdSong.mpdId)
            val artistNames = parseArtistNames(mpdSong.artist)
            val primaryArtistName = artistNames.firstOrNull() ?: "Unknown Artist"
            val primaryArtistId = toUnifiedArtistId(primaryArtistName)

            val effectiveAlbumArtistName = mpdSong.albumArtist
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: primaryArtistName
            val albumArtistId = toUnifiedArtistId(effectiveAlbumArtistName)
            artists.putIfAbsent(
                albumArtistId,
                ArtistEntity(
                    id = albumArtistId,
                    name = effectiveAlbumArtistName,
                    trackCount = 0,
                    imageUrl = null
                )
            )
            val albumDisplayArtistName = if (groupByAlbumArtist) effectiveAlbumArtistName else primaryArtistName
            val albumDisplayArtistId = if (groupByAlbumArtist) albumArtistId else primaryArtistId

            artistNames.forEachIndexed { index, artistName ->
                val artistId = toUnifiedArtistId(artistName)
                artists.putIfAbsent(
                    artistId,
                    ArtistEntity(
                        id = artistId,
                        name = artistName,
                        trackCount = 0,
                        imageUrl = null
                    )
                )
                crossRefs.add(
                    SongArtistCrossRef(
                        songId = songId,
                        artistId = artistId,
                        isPrimary = index == 0
                    )
                )
            }

            val albumId = toUnifiedAlbumId(effectiveAlbumArtistName, mpdSong.album)
            val albumName = mpdSong.album.ifBlank { "Unknown Album" }
            albums.putIfAbsent(
                albumId,
                AlbumEntity(
                    id = albumId,
                    title = albumName,
                    artistName = albumDisplayArtistName,
                    artistId = albumDisplayArtistId,
                    songCount = 0,
                    dateAdded = mpdSong.dateAdded,
                    year = mpdSong.year,
                    albumArtUriString = mpdSong.coverArtId?.takeIf { it.isNotBlank() }
                        ?.let { "mpd_cover://" + MpdSongUri.encodePath(it) },
                    albumArtist = mpdSong.albumArtist?.takeIf { it.isNotBlank() }
                )
            )

            songs.add(
                SongEntity(
                    id = songId,
                    title = mpdSong.title,
                    artistName = mpdSong.artist.ifBlank { primaryArtistName },
                    artistId = primaryArtistId,
                    albumArtist = mpdSong.albumArtist?.takeIf { it.isNotBlank() },
                    albumArtistId = albumArtistId,
                    albumName = albumName,
                    albumId = albumId,
                    contentUriString = MpdSongUri.build(mpdSong.mpdId),
                    albumArtUriString = mpdSong.coverArtId?.takeIf { it.isNotBlank() }
                        ?.let { "mpd_cover://" + MpdSongUri.encodePath(it) },
                    duration = mpdSong.duration,
                    genre = mpdSong.genre ?: MPD_GENRE,
                    filePath = mpdSong.path,
                    parentDirectoryPath = MPD_PARENT_DIRECTORY,
                    isFavorite = false,
                    lyrics = null,
                    trackNumber = mpdSong.trackNumber,
                    discNumber = CloudMusicUtils.normalizeDiscNumber(mpdSong.discNumber),
                    year = mpdSong.year,
                    dateAdded = mpdSong.dateAdded.takeIf { it > 0 }
                        ?: System.currentTimeMillis(),
                    mimeType = mpdSong.mimeType,
                    bitrate = mpdSong.bitRate?.let { it * 1000 },
                    sampleRate = null,
                    sourceType = SourceType.MPD
                )
            )
        }

        val albumCounts = songs.groupingBy { it.albumId }.eachCount()
        val finalAlbums = albums.values.map { album ->
            album.copy(songCount = albumCounts[album.id] ?: 0)
        }

        val currentUnifiedIds = songs.map { it.id }.toSet()
        val deletedUnifiedIds = existingUnifiedIds.filter { it !in currentUnifiedIds }

        musicDao.incrementalSyncMusicData(
            songs = songs,
            albums = finalAlbums,
            artists = artists.values.toList(),
            crossRefs = crossRefs,
            deletedSongIds = deletedUnifiedIds
        )
    }

    private fun parseArtistNames(rawArtist: String): List<String> =
        CloudMusicUtils.parseArtistNames(rawArtist)

    private fun toUnifiedSongId(mpdPath: String): Long {
        return -(MPD_SONG_ID_OFFSET + mpdPath.hashCode().toLong().absoluteValue)
    }

    private fun toUnifiedAlbumId(albumArtistName: String, albumName: String): Long {
        val normalized = "${albumArtistName.lowercase()}|${albumName.lowercase()}"
            .hashCode().toLong().absoluteValue
        return -(MPD_ALBUM_ID_OFFSET + normalized)
    }

    private fun toUnifiedArtistId(artistName: String): Long {
        return -(MPD_ARTIST_ID_OFFSET + artistName.lowercase().hashCode().toLong().absoluteValue)
    }

    private fun getAppPlaylistIdForMpd(mpdPlaylistId: String): String {
        return "$MPD_PLAYLIST_PREFIX$mpdPlaylistId"
    }

    private suspend fun updateAppPlaylistForMpdPlaylist(
        mpdPlaylistId: String,
        playlistName: String,
        mpdEntities: List<MpdSongEntity>
    ) {
        try {
            val unifiedSongIds = mpdEntities.map { entity ->
                toUnifiedSongId(entity.mpdId).toString()
            }

            val appPlaylistId = getAppPlaylistIdForMpd(mpdPlaylistId)
            val existingPlaylist = withContext(Dispatchers.IO) {
                playlistPreferencesRepository.userPlaylistsFlow.map { playlists ->
                    playlists.find { it.id == appPlaylistId }
                }.first()
            }

            if (existingPlaylist != null) {
                playlistPreferencesRepository.updatePlaylist(
                    existingPlaylist.copy(
                        name = playlistName,
                        songIds = unifiedSongIds,
                        lastModified = System.currentTimeMillis(),
                        source = "MPD"
                    )
                )
                Timber.d("$TAG: Updated app playlist for MPD playlist $mpdPlaylistId")
            } else {
                playlistPreferencesRepository.createPlaylist(
                    name = playlistName,
                    songIds = unifiedSongIds,
                    customId = appPlaylistId,
                    source = "MPD"
                )
                Timber.d("$TAG: Created app playlist for MPD playlist $mpdPlaylistId")
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Timber.e(e, "$TAG: Failed to update app playlist for MPD playlist $mpdPlaylistId")
        }
    }

    private suspend fun deleteAppPlaylistForMpdPlaylist(mpdPlaylistId: String) {
        try {
            val appPlaylistId = getAppPlaylistIdForMpd(mpdPlaylistId)
            playlistPreferencesRepository.deletePlaylist(appPlaylistId)
            Timber.d("$TAG: Deleted app playlist for MPD playlist $mpdPlaylistId")
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Timber.w(e, "$TAG: Failed to delete app playlist for MPD playlist $mpdPlaylistId")
        }
    }
}

internal fun mpdPlaylistsWithLibraryFallback(
    playlists: List<MpdPlaylistEntity>,
    librarySongCount: Int,
    libraryName: String,
    nowMs: Long = System.currentTimeMillis()
): List<MpdPlaylistEntity> {
    if (playlists.isNotEmpty() || librarySongCount <= 0) return playlists

    return listOf(
        MpdPlaylistEntity(
            id = MpdRepository.LIBRARY_PLAYLIST_ID,
            name = libraryName,
            songCount = librarySongCount,
            lastSyncTime = nowMs
        )
    )
}

/**
 * Convert an MpdSong to a Song model.
 */
fun MpdSong.toSong(): Song {
    return Song(
        id = "mpd_$path",
        title = title,
        artist = artist,
        artistId = -1L,
        album = album,
        albumId = -1L,
        albumArtist = albumArtist,
        path = path,
        contentUriString = MpdSongUri.build(path),
        albumArtUriString = "mpd_cover://" + MpdSongUri.encodePath(path),
        duration = duration,
        genre = genre,
        mimeType = resolvedMimeType,
        bitrate = bitRate?.let { it * 1000 },
        sampleRate = sampleRate,
        year = year,
        trackNumber = trackNumber,
        discNumber = CloudMusicUtils.normalizeDiscNumber(discNumber),
        dateAdded = dateAddedOr(System.currentTimeMillis()),
        isFavorite = false,
        mpdPath = path
    )
}
