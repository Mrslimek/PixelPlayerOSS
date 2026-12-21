package com.lostf1sh.pixelplayeross.data.mpd.model

import com.lostf1sh.pixelplayeross.data.stream.CloudStreamSecurity

/**
 * Connection settings for an MPD server.
 *
 * MPD is a plain TCP text protocol (default port 6600) with an optional
 * password; playback on this device additionally uses the server's built-in
 * HTTP streaming output ([streamPort]/[streamPath], httpd output in mpd.conf).
 *
 * @property host Server host/IP as typed by the user (scheme, if pasted, is stripped)
 * @property port MPD protocol port
 * @property password Optional MPD password (empty = no password)
 * @property streamPort Port of the MPD httpd streaming output
 * @property streamPath Mount path of the httpd stream, without a leading slash
 */
data class MpdCredentials(
    val host: String,
    val port: Int = DEFAULT_PORT,
    val password: String = "",
    val streamPort: Int = DEFAULT_STREAM_PORT,
    val streamPath: String = DEFAULT_STREAM_PATH
) {
    /** Host with any pasted scheme/trailing path removed, without brackets. */
    val normalizedHost: String
        get() = host.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore(":")
            .trim()
            .removeSurrounding("[", "]")

    /** Full HTTP URL of the streaming output on this server. */
    val streamUrl: String
        get() {
            val h = normalizedHost
            val hostPart = if (h.contains(":")) "[$h]" else h
            val path = streamPath.trim().trimStart('/')
            return "http://$hostPart:$streamPort/$path"
        }

    val isValid: Boolean get() = connectionValidationError() == null

    /** True when the server is on the local network (Android 16/17 permission gate). */
    val requiresLocalNetworkAccess: Boolean
        get() = CloudStreamSecurity.isLocalServerHost(normalizedHost)

    /**
     * Returns a human-readable (English, matching the credentials-validation
     * style of the other backends) error, or null when the settings are usable.
     */
    fun connectionValidationError(): String? {
        if (normalizedHost.isBlank()) return "Server host is required"
        if (port !in 1..65535) return "MPD port must be between 1 and 65535"
        if (streamPort !in 1..65535) return "Stream port must be between 1 and 65535"
        if (streamPath.isBlank()) return "Stream path is required"
        return null
    }

    companion object {
        const val DEFAULT_PORT = 6600
        const val DEFAULT_STREAM_PORT = 8000
        const val DEFAULT_STREAM_PATH = "mpd.flac"
    }
}
