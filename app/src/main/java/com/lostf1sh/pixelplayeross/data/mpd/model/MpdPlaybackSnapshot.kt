package com.lostf1sh.pixelplayeross.data.mpd.model

/**
 * One authoritative snapshot of the MPD server playback state, fetched with a
 * single poll cycle (`status` + `currentsong` + `playlistinfo` when the
 * playlist version changed).
 *
 * In MPD mode the server is the only source of truth for what is playing:
 * the player UI projects this snapshot (current song, queue, play state,
 * position, repeat/shuffle) instead of deriving anything from the local
 * player or a restored snapshot.
 *
 * @property status Server `status` report (state, elapsed, song position,
 *  playlist version/length, repeat/random/single, volume, audio format).
 * @property currentSong The server's current song, or null when stopped.
 * @property queue The full server queue in queue order (index == position);
 *  refreshed only when the playlist version/length changes, otherwise the
 *  previously fetched queue is carried over.
 */
data class MpdPlaybackSnapshot(
    val status: MpdStatus,
    val currentSong: MpdSong?,
    val queue: List<MpdSong> = emptyList(),
    /**
     * Poll time of this snapshot. Keeps successive snapshots distinct so
     * collectors re-evaluate context gates on every poll even when the
     * server state itself is unchanged (e.g. paused).
     */
    val fetchedAtMs: Long = 0L
)
