package com.lostf1sh.pixelplayeross.data.mpd.model

import android.os.Parcelable
import androidx.compose.runtime.Immutable
import kotlinx.parcelize.Parcelize

/**
 * Represents a stored playlist on an MPD server.
 *
 * MPD playlist names are their identity (there are no numeric playlist IDs),
 * so [id] is the playlist name itself.
 *
 * @property name The playlist name as stored on the server
 * @property lastModified When the playlist was last changed on the server, epoch millis (0 if unknown)
 */
@Immutable
@Parcelize
data class MpdPlaylist(
    val id: String,
    val name: String,
    val lastModified: Long = 0L
) : Parcelable {
    companion object {
        fun empty() = MpdPlaylist(id = "", name = "")
    }
}
