package com.lostf1sh.pixelplayeross.data.mpd.model

import android.os.Parcelable
import androidx.compose.runtime.Immutable
import kotlinx.parcelize.Parcelize

/**
 * Represents a song from an MPD (Music Player Daemon) server.
 *
 * MPD has no opaque song IDs: a song is identified by its path inside the
 * server's music directory (the `file:` value of the protocol), which
 * propagates through the app as [path] and as `mpd://` URIs (see MpdSongUri).
 *
 * @property path The server-relative file path, e.g. "Popular music/Song.flac"
 * @property duration The duration in milliseconds
 * @property trackNumber The track number (0 if unknown)
 * @property discNumber The disc number (0 if unknown)
 * @property year The release year (0 if unknown)
 * @property bitRate The bitrate in kbps (null when the server did not report one)
 * @property sampleRate Sample rate in Hz from the `Format:` tag (null if unknown)
 * @property created When the song was added to the server database, epoch millis (0 if unknown)
 */
@Immutable
@Parcelize
data class MpdSong(
    val path: String,
    val title: String,
    val artist: String,
    val albumArtist: String? = null,
    val album: String,
    val duration: Long,
    val trackNumber: Int = 0,
    val discNumber: Int = 0,
    val year: Int = 0,
    val genre: String? = null,
    val bitRate: Int? = null,
    val sampleRate: Int? = null,
    val contentType: String? = null,
    val suffix: String? = null,
    val created: Long = 0L
) : Parcelable {
    /** MPD-native identifier: the server-relative path itself. */
    val id: String get() = path

    companion object {
        fun empty() = MpdSong(
            path = "",
            title = "",
            artist = "",
            albumArtist = null,
            album = "",
            duration = 0L
        )
    }

    /**
     * The date-added timestamp to store locally: the server's `Added:` time, or
     * [fallbackMs] when the server did not report one.
     */
    fun dateAddedOr(fallbackMs: Long): Long = created.takeIf { it > 0L } ?: fallbackMs

    /**
     * Returns the MIME type, with fallback based on file suffix.
     */
    val resolvedMimeType: String
        get() = when {
            contentType != null -> contentType
            suffix != null -> when (suffix.lowercase()) {
                "mp3" -> "audio/mpeg"
                "flac" -> "audio/flac"
                "ogg", "oga" -> "audio/ogg"
                "opus" -> "audio/opus"
                "m4a", "mp4", "aac" -> "audio/mp4"
                "wav" -> "audio/wav"
                "wma" -> "audio/x-ms-wma"
                else -> "audio/mpeg"
            }
            else -> "audio/mpeg"
        }
}
