package com.lostf1sh.pixelplayeross.data.mpd

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MpdSongUriTest {

    @Test
    fun `server paths round trip through the uri`() {
        listOf(
            "Popular music/Stevie Wonder - Higher Ground.flac",
            "Game music/2025 - Clair Obscur (Original Soundtrack)/CD 1/01. Alicia.mp3",
            "Björk/01. Bachelorette.flac",
            "a+b c/song: with? weird#chars.mp3"
        ).forEach { path ->
            val uri = MpdSongUri.build(path)
            assertTrue(uri.removePrefix("mpd://").matches(Regex("[A-Za-z0-9%._*-]+")), uri)
            assertEquals(path, MpdSongUri.parsePath(uri))
        }
    }

    @Test
    fun `uris stored with raw paths keep their path`() {
        listOf("Popular music/Song.flac", "a+b c.mp3", "100% legit/track.flac")
            .forEach { path -> assertEquals(path, MpdSongUri.parsePath("mpd://$path")) }
    }

    @Test
    fun `non mpd or empty uris are rejected`() {
        assertNull(MpdSongUri.parsePath("navidrome://abc"))
        assertNull(MpdSongUri.parsePath("mpd://"))
        assertNull(MpdSongUri.parsePath(null))
    }
}
