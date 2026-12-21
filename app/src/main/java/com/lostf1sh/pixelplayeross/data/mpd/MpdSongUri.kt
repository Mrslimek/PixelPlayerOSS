package com.lostf1sh.pixelplayeross.data.mpd

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Canonical `mpd://<path>` song URIs.
 *
 * MPD identifies songs by their server-relative file path, which may contain
 * slashes, spaces and non-ASCII characters. The whole path is percent-encoded
 * into a single URI token (like [com.lostf1sh.pixelplayeross.data.navidrome.NavidromeSongUri]
 * does for Subsonic ids) and decoded when read back. URIs written before
 * encoding existed (raw paths) are still read as raw paths.
 */
object MpdSongUri {
    private const val PREFIX = "mpd://"
    private const val UTF_8 = "UTF-8"

    fun build(path: String): String = PREFIX + encodePath(path)

    /** The server-relative song path of an `mpd://` URI, or null for any other URI. */
    fun parsePath(uri: String?): String? {
        if (uri == null || !uri.startsWith(PREFIX)) return null
        val tail = uri.substring(PREFIX.length).takeIf { it.isNotEmpty() } ?: return null
        return decodePath(tail)?.takeIf { encodePath(it) == tail } ?: tail
    }

    /** Percent-encodes a server path as one URI token (spaces as %20, never '+'). */
    fun encodePath(path: String): String = URLEncoder.encode(path, UTF_8).replace("+", "%20")

    /** Decodes one encoded URI token back to the server path, or null when malformed. */
    fun decodePath(encoded: String): String? =
        runCatching { URLDecoder.decode(encoded.replace("+", "%2B"), UTF_8) }
            .getOrNull()
}
