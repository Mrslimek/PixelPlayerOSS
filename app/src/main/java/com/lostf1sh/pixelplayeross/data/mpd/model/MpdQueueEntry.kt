package com.lostf1sh.pixelplayeross.data.mpd.model

/**
 * One entry of the MPD server queue (`playlistinfo`), identified by its
 * queue position and server-assigned song id.
 *
 * @property position 0-based position in the server queue
 * @property id Server-assigned song id (stable while queued)
 * @property path Server-relative file path
 */
data class MpdQueueEntry(
    val position: Int,
    val id: Int,
    val path: String,
    /** Full song metadata parsed from the same `playlistinfo` block. */
    val song: MpdSong? = null
)
