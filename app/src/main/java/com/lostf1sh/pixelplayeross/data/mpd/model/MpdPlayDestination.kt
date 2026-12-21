package com.lostf1sh.pixelplayeross.data.mpd.model


/**
 * Where audio of an MPD song played from this app should be heard.
 *
 * MPD can play through several enabled outputs at once, so the destination
 * is applied server-side whenever a queue is sent (see MpdApiService):
 * enabling the matching outputs and disabling the others.
 */
enum class MpdPlayDestination {
    /** Only the httpd stream (this device). The server's other outputs are disabled. */
    PHONE,

    /** httpd stream and the server's local (PipeWire/Pulse) output(s) together. */
    BOTH,

    /** Only the server's local output(s); this device acts as a remote control. */
    SERVER;

    companion object {
        fun fromStorageKey(key: String?): MpdPlayDestination =
            entries.firstOrNull { it.name == key } ?: PHONE
    }
}
