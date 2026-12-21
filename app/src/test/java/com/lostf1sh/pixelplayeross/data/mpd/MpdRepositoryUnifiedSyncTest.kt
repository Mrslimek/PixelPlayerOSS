package com.lostf1sh.pixelplayeross.data.mpd

import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.database.MpdDao
import com.lostf1sh.pixelplayeross.data.database.MpdSongEntity
import com.lostf1sh.pixelplayeross.data.database.MusicDao
import com.lostf1sh.pixelplayeross.data.database.SongEntity
import com.lostf1sh.pixelplayeross.data.database.SourceType
import com.lostf1sh.pixelplayeross.data.preferences.UserPreferencesRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class MpdRepositoryUnifiedSyncTest {

    private val mpdDao: MpdDao = mockk()
    private val musicDao: MusicDao = mockk()
    private val userPreferencesRepository: UserPreferencesRepository = mockk(relaxed = true)
    private val syncedSongs = slot<List<SongEntity>>()

    private fun repository(): MpdRepository {
        every { userPreferencesRepository.groupByAlbumArtistFlow } returns flowOf(true)
        coEvery { musicDao.getAllMpdSongIds() } returns emptyList()
        coEvery {
            musicDao.incrementalSyncMusicData(capture(syncedSongs), any(), any(), any(), any())
        } just Runs
        return MpdRepository(
            api = mockk(relaxed = true),
            dao = mpdDao,
            musicDao = musicDao,
            playlistPreferencesRepository = mockk(relaxed = true),
            userPreferencesRepository = userPreferencesRepository,
            context = mockk(relaxed = true)
        )
    }

    private fun cachedSong(path: String, title: String, track: Int, disc: Int) =
        MpdSongEntity(
            id = "${MpdRepository.LIBRARY_PLAYLIST_ID}_$path",
            mpdId = path,
            playlistId = MpdRepository.LIBRARY_PLAYLIST_ID,
            title = title,
            artist = "Artist",
            albumArtist = "Artist",
            album = "Double Album",
            coverArtId = path,
            duration = 180_000L,
            trackNumber = track,
            discNumber = disc,
            year = 2016,
            genre = "House",
            bitRate = null,
            mimeType = "audio/flac",
            suffix = "flac",
            path = path,
            dateAdded = 1_700_000_000_000L
        )

    @Test
    fun `unified library sync keeps disc numbers of multi disc albums`() = runTest {
        coEvery { mpdDao.getAllMpdSongsList() } returns listOf(
            cachedSong("Artist/Double Album/d1t1.flac", "Disc 1 Track 1", track = 1, disc = 1),
            cachedSong("Artist/Double Album/d2t1.flac", "Disc 2 Track 1", track = 1, disc = 2),
            cachedSong("Artist/Double Album/d1t2.flac", "Disc 1 Track 2", track = 2, disc = 1),
            cachedSong("Artist/Double Album/d2t2.flac", "Disc 2 Track 2", track = 2, disc = 2)
        )

        repository().syncUnifiedLibrarySongsFromMpd()

        val discAndTrackByTitle = syncedSongs.captured.associate {
            it.title to (it.discNumber to it.trackNumber)
        }
        assertThat(discAndTrackByTitle).containsExactly(
            "Disc 1 Track 1", 1 to 1,
            "Disc 2 Track 1", 2 to 1,
            "Disc 1 Track 2", 1 to 2,
            "Disc 2 Track 2", 2 to 2
        )
        assertThat(syncedSongs.captured.map { it.sourceType }.distinct())
            .containsExactly(SourceType.MPD)
    }

    @Test
    fun `unified sync writes mpd uris that parse back to the server path`() = runTest {
        val path = "Popular music/Stevie Wonder - Higher Ground.flac"
        coEvery { mpdDao.getAllMpdSongsList() } returns listOf(
            cachedSong(path, "Higher Ground", track = 1, disc = 0)
        )

        repository().syncUnifiedLibrarySongsFromMpd()

        val song = syncedSongs.captured.single()
        assertThat(song.discNumber).isNull()
        assertThat(song.contentUriString).startsWith("mpd://")
        assertThat(MpdSongUri.parsePath(song.contentUriString)).isEqualTo(path)
        assertThat(song.albumArtUriString).startsWith("mpd_cover://")
    }
}
