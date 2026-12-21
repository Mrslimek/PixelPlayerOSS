package com.lostf1sh.pixelplayeross.data.network.mpd

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class MpdResponseParserTest {

    private val sampleSong = listOf(
        "file: Popular music/Dr. Dre feat. Snoop Dogg - Still D.R.E.flac",
        "Last-Modified: 2026-12-14T16:46:33Z",
        "Added: 2026-12-09T08:12:36Z",
        "Format: 44100:16:2",
        "Artist: Dr. Dre featuring Snoop Dogg",
        "AlbumArtist: Dr. Dre",
        "Title: Still D.R.E.",
        "Album: 2001",
        "Track: 4/13",
        "Disc: 1/2",
        "Genre: Hip Hop",
        "Genre: West Coast",
        "Date: 1999-11-16",
        "Time: 269",
        "duration: 269.213"
    )

    @Test
    fun `song block is parsed with tags and metadata`() {
        val parsed = MpdResponseParser.parseSongs(sampleSong).single()

        assertThat(parsed.path).isEqualTo("Popular music/Dr. Dre feat. Snoop Dogg - Still D.R.E.flac")
        assertThat(parsed.id).isEqualTo(parsed.path)
        assertThat(parsed.title).isEqualTo("Still D.R.E.")
        assertThat(parsed.artist).isEqualTo("Dr. Dre featuring Snoop Dogg")
        assertThat(parsed.albumArtist).isEqualTo("Dr. Dre")
        assertThat(parsed.album).isEqualTo("2001")
        assertThat(parsed.trackNumber).isEqualTo(4)
        assertThat(parsed.discNumber).isEqualTo(1)
        assertThat(parsed.year).isEqualTo(1999)
        assertThat(parsed.genre).isEqualTo("Hip Hop; West Coast")
        assertThat(parsed.duration).isEqualTo(269_213L)
        assertThat(parsed.sampleRate).isEqualTo(44100)
        assertThat(parsed.suffix).isEqualTo("flac")
        assertThat(parsed.resolvedMimeType).isEqualTo("audio/flac")
        assertThat(parsed.created).isEqualTo(Instant.parse("2026-12-09T08:12:36Z").toEpochMilli())
    }

    @Test
    fun `multiple song blocks are segmented at each file line`() {
        val lines = sampleSong + listOf(
            "file: Popular music/Second Song.mp3",
            "Title: Second Song",
            "Time: 180"
        )

        val parsed = MpdResponseParser.parseSongs(lines)

        assertThat(parsed).hasSize(2)
        assertThat(parsed[1].title).isEqualTo("Second Song")
        assertThat(parsed[1].duration).isEqualTo(180_000L)
    }

    @Test
    fun `untagged files fall back to filename and unknown credits`() {
        val parsed = MpdResponseParser.parseSongs(
            listOf("file: Trailer [abc123].mp3")
        ).single()

        assertThat(parsed.title).isEqualTo("Trailer [abc123]")
        assertThat(parsed.artist).isEqualTo("Unknown Artist")
        assertThat(parsed.album).isEqualTo("Unknown Album")
        assertThat(parsed.created).isEqualTo(0L)
    }

    @Test
    fun `playlists are parsed from listplaylists output`() {
        val parsed = MpdResponseParser.parsePlaylists(
            listOf(
                "playlist: Saved queue",
                "Last-Modified: 2026-08-12T19:51:01Z",
                "playlist: Favorites",
                "Last-Modified: not-a-date"
            )
        )

        assertThat(parsed.map { it.name }).containsExactly("Saved queue", "Favorites")
        assertThat(parsed[0].id).isEqualTo("Saved queue")
        assertThat(parsed[0].lastModified)
            .isEqualTo(Instant.parse("2026-08-12T19:51:01Z").toEpochMilli())
        assertThat(parsed[1].lastModified).isEqualTo(0L)
    }

    @Test
    fun `status is parsed including single oneshot and error`() {
        val status = MpdResponseParser.parseStatus(
            listOf(
                "repeat: 1",
                "random: 0",
                "single: oneshot",
                "consume: 0",
                "playlist: 10",
                "playlistlength: 7",
                "state: play",
                "song: 1",
                "songid: 42",
                "elapsed: 66.250",
                "duration: 285.000",
                "bitrate: 773",
                "audio: 48000:16:2",
                "error: All audio outputs are disabled"
            )
        )

        assertThat(status.state).isEqualTo("play")
        assertThat(status.isPlaying).isTrue()
        assertThat(status.songId).isEqualTo(42)
        assertThat(status.elapsedSeconds).isEqualTo(66.25f)
        assertThat(status.durationSeconds).isEqualTo(285f)
        assertThat(status.bitrateKbps).isEqualTo(773)
        assertThat(status.audioSampleRate).isEqualTo(48000)
        assertThat(status.repeat).isTrue()
        assertThat(status.random).isFalse()
        assertThat(status.single).isTrue()
        assertThat(status.error).isEqualTo("All audio outputs are disabled")
        assertThat(status.songPos).isEqualTo(1)
        assertThat(status.playlistVersion).isEqualTo(10)
        assertThat(status.playlistLength).isEqualTo(7)
        assertThat(status.audioFormat).isEqualTo("48000:16:2")
    }

    @Test
    fun `queue entries carry position id and parsed song`() {
        val entries = MpdResponseParser.parseQueueEntries(
            sampleSong + listOf("Pos: 0", "Id: 11") + listOf(
                "file: Popular music/Second Song.mp3",
                "Title: Second Song",
                "Artist: Someone",
                "Time: 180",
                "Pos: 1",
                "Id: 12"
            )
        )

        assertThat(entries).hasSize(2)
        assertThat(entries[0].position).isEqualTo(0)
        assertThat(entries[0].id).isEqualTo(11)
        assertThat(entries[0].path)
            .isEqualTo("Popular music/Dr. Dre feat. Snoop Dogg - Still D.R.E.flac")
        assertThat(entries[0].song?.title).isEqualTo("Still D.R.E.")
        assertThat(entries[1].position).isEqualTo(1)
        assertThat(entries[1].id).isEqualTo(12)
        assertThat(entries[1].song?.title).isEqualTo("Second Song")
        assertThat(entries[1].song?.duration).isEqualTo(180_000L)
    }

    @Test
    fun `stopped status reports defaults`() {
        val status = MpdResponseParser.parseStatus(listOf("state: stop", "repeat: 0"))

        assertThat(status.isPlaying).isFalse()
        assertThat(status.songId).isEqualTo(-1)
        assertThat(status.elapsedSeconds).isEqualTo(-1f)
        assertThat(status.error).isNull()
    }
}
