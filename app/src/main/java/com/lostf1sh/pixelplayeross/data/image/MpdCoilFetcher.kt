package com.lostf1sh.pixelplayeross.data.image

import android.net.Uri
import coil.ImageLoader
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import coil.size.Size
import com.lostf1sh.pixelplayeross.data.mpd.MpdRepository
import com.lostf1sh.pixelplayeross.data.mpd.MpdSongUri
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * Custom Coil Fetcher for MPD album art.
 * Handles URIs in format: mpd_cover://<percent-encoded song path>
 *
 * The encoded path is a song in the album whose art is wanted; the bytes come
 * from the server's `albumart`/`readpicture` commands (original size — MPD
 * does not resize, so the requested size only selects the cache bucket,
 * exactly like the Navidrome/Jellyfin fetchers).
 */
class MpdCoilFetcher(
    private val uri: Uri,
    private val repository: MpdRepository,
    private val cacheDir: File,
    private val requestedSize: Size? = null
) : Fetcher {

    companion object {
        private const val TAG = "MpdCoilFetcher"
        private const val SCHEME_PREFIX = "mpd_cover://"
        private val recentlyLoggedFailures = ConcurrentHashMap<String, Long>()
        private const val LOG_FAILURE_COOLDOWN_MS = 60_000L

        private fun shouldLogFailure(key: String): Boolean {
            val now = System.currentTimeMillis()
            val lastLogged = recentlyLoggedFailures[key]
            return if (lastLogged == null || now - lastLogged > LOG_FAILURE_COOLDOWN_MS) {
                recentlyLoggedFailures[key] = now
                if (recentlyLoggedFailures.size > 100) {
                    recentlyLoggedFailures.entries.removeIf { now - it.value > LOG_FAILURE_COOLDOWN_MS }
                }
                true
            } else {
                false
            }
        }
    }

    override suspend fun fetch(): FetchResult? {
        Timber.v("$TAG: Fetching $uri")

        // The encoded path is one URI token (slashes are percent-encoded), so
        // it cannot be recovered from Uri.host/path reliably — parse raw.
        val rawUri = uri.toString()
        val encodedPath = rawUri
            .removePrefix(SCHEME_PREFIX)
            .substringBefore('?')
            .substringBefore('#')
        val songPath = MpdSongUri.decodePath(encodedPath)
        if (songPath.isNullOrBlank()) {
            Timber.w("$TAG: Invalid URI format: $uri")
            return null
        }

        if (!repository.isLoggedIn) {
            Timber.v("$TAG: Not logged in, skipping fetch")
            return null
        }

        val sizeParam = resolveCloudCoverSize(
            explicitSizeParam = uri.getQueryParameter("size")?.toIntOrNull(),
            requestedSize = requestedSize
        )

        val cachedFile = File(
            cacheDir,
            RemoteArtworkCache.cacheFileName("mpd_cover", encodedPath, sizeParam)
        )
        RemoteArtworkCache.cachedResult(cachedFile)?.let { return it }

        return try {
            val bytes = repository.getAlbumArtBytes(songPath)
            if (bytes == null || bytes.isEmpty()) {
                if (shouldLogFailure("no_art_$songPath")) {
                    Timber.w("$TAG: No cover art on server for $songPath")
                }
                return null
            }
            RemoteArtworkCache.cacheBytes(cachedFile, bytes)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (shouldLogFailure("fetch_$songPath")) {
                Timber.w(e, "$TAG: Failed to fetch cover art for $songPath")
            }
            null
        }
    }

    /**
     * Factory for creating MpdCoilFetcher instances.
     * Registered with Coil's ImageLoader to handle mpd_cover:// URIs.
     */
    class Factory @Inject constructor(
        private val repository: MpdRepository
    ) : Fetcher.Factory<Uri> {

        private var cacheDir: File? = null

        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            return if (data.scheme == "mpd_cover") {
                val cache = cacheDir ?: options.context.cacheDir.also { cacheDir = it }
                MpdCoilFetcher(data, repository, cache, options.size)
            } else {
                null
            }
        }
    }
}
