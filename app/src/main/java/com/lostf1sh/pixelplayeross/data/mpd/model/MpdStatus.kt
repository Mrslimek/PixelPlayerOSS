package com.lostf1sh.pixelplayeross.data.mpd.model

/**
 * Snapshot of the MPD player state, parsed from the `status` command.
 *
 * @property state One of `play`, `pause`, `stop`
 * @property songId Queue song id of the current song (-1 when stopped)
 * @property elapsedSeconds Position inside the current song, seconds (-1 when stopped)
 * @property durationSeconds Duration of the current song, seconds (-1 when unknown)
 * @property bitrateKbps Stream bitrate reported by the server (0 when unknown)
 * @property audioSampleRate Sample rate of the playing stream in Hz (0 when unknown)
 * @property repeat Whether repeat-all is on
 * @property random Whether random mode is on
 * @property single Whether single (repeat-one) mode is on
 * @property consume Whether consume mode is on
 * @property error Last player error reported by the server, if any
 */
data class MpdStatus(
    val state: String = "stop",
    val songId: Int = -1,
    val elapsedSeconds: Float = -1f,
    val durationSeconds: Float = -1f,
    val bitrateKbps: Int = 0,
    val audioSampleRate: Int = 0,
    val repeat: Boolean = false,
    val random: Boolean = false,
    val single: Boolean = false,
    val consume: Boolean = false,
    val error: String? = null,
    /** 0-based position of the current song in the server queue (-1 when stopped). */
    val songPos: Int = -1,
    /** Server playlist version; changes whenever the queue content changes. */
    val playlistVersion: Int = 0,
    /** Number of entries in the server queue. */
    val playlistLength: Int = 0,
    /** Server volume 0-100 (-1 when the server has no mixer). */
    val volume: Int = -1,
    /** Raw `audio:` value of the playing stream, e.g. `44100:16:2`. */
    val audioFormat: String? = null
) {
    val isPlaying: Boolean get() = state == "play"
    val isPaused: Boolean get() = state == "pause"
}
