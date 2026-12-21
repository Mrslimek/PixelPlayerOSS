package com.lostf1sh.pixelplayeross.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for MPD cached data.
 */
@Dao
interface MpdDao {

    @Query("SELECT * FROM mpd_songs ORDER BY date_added DESC")
    fun getAllMpdSongs(): Flow<List<MpdSongEntity>>

    @Query("SELECT * FROM mpd_songs ORDER BY date_added DESC")
    suspend fun getAllMpdSongsList(): List<MpdSongEntity>

    @Query("SELECT * FROM mpd_songs WHERE playlist_id = :playlistId ORDER BY date_added DESC")
    fun getSongsByPlaylist(playlistId: String): Flow<List<MpdSongEntity>>

    @Query("SELECT COUNT(*) FROM mpd_songs WHERE playlist_id = '__library__'")
    fun getLibrarySongCount(): Flow<Int>

    @Query("SELECT * FROM mpd_songs WHERE title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%'")
    fun searchSongs(query: String): Flow<List<MpdSongEntity>>

    @Query("SELECT * FROM mpd_songs WHERE id IN (:ids)")
    fun getSongsByIds(ids: List<String>): Flow<List<MpdSongEntity>>

    @Query("SELECT * FROM mpd_songs WHERE mpd_id = :mpdId LIMIT 1")
    suspend fun getSongByMpdId(mpdId: String): MpdSongEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSongs(songs: List<MpdSongEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSong(song: MpdSongEntity)

    @Query("DELETE FROM mpd_songs WHERE id = :songId")
    suspend fun deleteSong(songId: String)

    @Query("DELETE FROM mpd_songs WHERE playlist_id = :playlistId")
    suspend fun deleteSongsByPlaylist(playlistId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: MpdPlaylistEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylists(playlists: List<MpdPlaylistEntity>)

    @Query("SELECT * FROM mpd_playlists ORDER BY name ASC")
    fun getAllPlaylists(): Flow<List<MpdPlaylistEntity>>

    @Query("SELECT * FROM mpd_playlists")
    suspend fun getAllPlaylistsList(): List<MpdPlaylistEntity>

    @Query("SELECT * FROM mpd_playlists WHERE id = :playlistId LIMIT 1")
    suspend fun getPlaylistById(playlistId: String): MpdPlaylistEntity?

    @Query("DELETE FROM mpd_playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: String)

    @Query("SELECT COUNT(*) FROM mpd_playlists")
    suspend fun getPlaylistCount(): Int

    @Query("SELECT DISTINCT mpd_id FROM mpd_songs")
    suspend fun getAllDistinctMpdIds(): List<String>

    @Query("DELETE FROM mpd_songs WHERE playlist_id = '__library__'")
    suspend fun clearLibrarySongs()

    /**
     * Atomically replaces the cached library songs — clear+insert as two separate calls
     * leaves the cache empty if the process dies in between.
     */
    @Transaction
    suspend fun replaceLibrarySongs(songs: List<MpdSongEntity>) {
        clearLibrarySongs()
        insertSongs(songs)
    }

    @Query("DELETE FROM mpd_songs")
    suspend fun clearAllSongs()

    @Query("DELETE FROM mpd_playlists")
    suspend fun clearAllPlaylists()
}
