package com.lostf1sh.pixelplayeross.presentation.mpd.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.lostf1sh.pixelplayeross.data.database.MpdPlaylistEntity
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.mpd.MpdRepository
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdSong
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdStatus
import com.lostf1sh.pixelplayeross.data.worker.MpdSyncWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

@HiltViewModel
class MpdDashboardViewModel @Inject constructor(
    private val repository: MpdRepository,
    private val workManager: WorkManager
) : ViewModel() {

    val playlists: StateFlow<ImmutableList<MpdPlaylistEntity>> = repository.getPlaylists()
        .map { it.toImmutableList() }
        .stateIn(viewModelScope, SharingStarted.Lazily, persistentListOf())

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _syncProgress = MutableStateFlow<Float?>(null)
    val syncProgress: StateFlow<Float?> = _syncProgress.asStateFlow()

    private val _syncMessage = MutableStateFlow<String?>(null)
    val syncMessage: StateFlow<String?> = _syncMessage.asStateFlow()

    private val _selectedPlaylistSongs = MutableStateFlow<ImmutableList<Song>>(persistentListOf())
    val selectedPlaylistSongs: StateFlow<ImmutableList<Song>> = _selectedPlaylistSongs.asStateFlow()

    private val _selectedPlaylistName = MutableStateFlow<String?>(null)
    val selectedPlaylistName: StateFlow<String?> = _selectedPlaylistName.asStateFlow()

    private var selectedPlaylistJob: Job? = null

    val serverHost: String? get() = repository.serverHost
    val serverPort: Int get() = repository.serverPort
    val streamUrl: String? get() = repository.getStreamUrl()
    val isLoggedIn: StateFlow<Boolean> = repository.isLoggedInFlow
    val lastSyncTime: Long get() = repository.lastFullSyncTime
    val playDestination: StateFlow<MpdPlayDestination> = repository.playDestinationFlow

    fun setPlayDestination(destination: MpdPlayDestination) {
        repository.setPlayDestination(destination)
    }

    val nowPlayingSong: StateFlow<MpdSong?> = repository.nowPlayingSongFlow
    val nowPlayingStatus: StateFlow<MpdStatus?> = repository.nowPlayingStatusFlow

    init {
        observeSyncWorker()
        val lastSync = repository.lastFullSyncTime
        val currentTime = System.currentTimeMillis()
        if (currentTime - lastSync > MpdRepository.SYNC_THRESHOLD_MS) {
            syncAllPlaylistsAndSongs()
        }
    }

    private fun observeSyncWorker() {
        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(WORK_NAME_SYNC_ALL).collect { workInfos ->
                val workInfo = workInfos.firstOrNull() ?: return@collect

                when (workInfo.state) {
                    WorkInfo.State.RUNNING -> {
                        _isSyncing.value = true
                        val progress = workInfo.progress.getFloat(MpdSyncWorker.PROGRESS_VALUE, 0f)
                        _syncProgress.value = if (progress > 0f) progress else null
                        _syncMessage.value = workInfo.progress.getString(MpdSyncWorker.PROGRESS_MESSAGE)
                    }
                    WorkInfo.State.SUCCEEDED -> {
                        _isSyncing.value = false
                        _syncProgress.value = null
                    }
                    WorkInfo.State.FAILED -> {
                        _isSyncing.value = false
                        _syncProgress.value = null
                        _syncMessage.value = workInfo.outputData.getString(MpdSyncWorker.ERROR_MESSAGE) ?: "Sync failed"
                    }
                    else -> {
                        _isSyncing.value = false
                        _syncProgress.value = null
                    }
                }
            }
        }
    }

    fun syncAllPlaylistsAndSongs() {
        workManager.enqueueUniqueWork(
            WORK_NAME_SYNC_ALL,
            ExistingWorkPolicy.KEEP,
            MpdSyncWorker.startAllSync()
        )
    }

    fun syncPlaylistSongs(playlistId: String) {
        workManager.enqueueUniqueWork(
            "mpd_sync_playlist_$playlistId",
            ExistingWorkPolicy.REPLACE,
            MpdSyncWorker.startPlaylistSync(playlistId)
        )
    }

    fun loadPlaylistSongs(playlistId: String, playlistName: String) {
        _selectedPlaylistName.value = playlistName
        selectedPlaylistJob?.cancel()
        selectedPlaylistJob = viewModelScope.launch {
            repository.getPlaylistSongs(playlistId).collect { songs ->
                _selectedPlaylistSongs.value = songs.toImmutableList()
            }
        }
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            repository.deletePlaylist(playlistId)
        }
    }

    fun clearSyncMessage() {
        _syncMessage.value = null
    }

    fun logout() {
        viewModelScope.launch {
            repository.logout()
        }
    }

    companion object {
        private const val WORK_NAME_SYNC_ALL = MpdSyncWorker.WORK_NAME_ALL
    }
}
