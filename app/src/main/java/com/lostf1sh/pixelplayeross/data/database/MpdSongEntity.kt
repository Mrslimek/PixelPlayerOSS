package com.lostf1sh.pixelplayeross.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.mpd.MpdSongUri
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdSong
import com.lostf1sh.pixelplayeross.data.stream.CloudMusicUtils

/**
 * Represents a song cached from an MPD server.
 *
 * @property id The composite ID (playlistId_path)
 * @property mpdId The unique song identifier on the server: its path in the music directory
 * @property playlistId The ID of the playlist this song belongs to (`__library__` for the library)
 * @property coverArtId The song path used for album-art lookup (`albumart`/`readpicture`)
 * @property duration The duration in milliseconds
 * @property dateAdded When the song was added to the server database (epoch millis), falling
 * back to the time it was cached when the server does not report it
 */
@Entity(
    tableName = "mpd_songs",
    indices = [
        Index(value = ["mpd_id"]),
        Index(value = ["playlist_id"]),
        Index(value = ["playlist_id", "date_added"])
    ]
)
data class MpdSongEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "mpd_id") val mpdId: String,
    @ColumnInfo(name = "playlist_id") val playlistId: String,
    val title: String,
    val artist: String,
    @ColumnInfo(name = "album_artist") val albumArtist: String? = null,
    val album: String,
    @ColumnInfo(name = "cover_art_id") val coverArtId: String?,
    val duration: Long,
    @ColumnInfo(name = "track_number") val trackNumber: Int,
    @ColumnInfo(name = "disc_number") val discNumber: Int,
    val year: Int,
    val genre: String?,
    val bitRate: Int?,
    @ColumnInfo(name = "mime_type") val mimeType: String?,
    val suffix: String?,
    val path: String,
    @ColumnInfo(name = "date_added") val dateAdded: Long
)

/**
 * Convert an [MpdSongEntity] to the app's [Song] data model.
 */
fun MpdSongEntity.toSong(): Song {
    return Song(
        id = "mpd_$id",
        title = title,
        artist = artist,
        artistId = -1L,
        album = album,
        albumId = -1L,
        albumArtist = albumArtist,
        path = path,
        contentUriString = MpdSongUri.build(mpdId),
        albumArtUriString = coverArtId?.let { "mpd_cover://" + MpdSongUri.encodePath(it) },
        duration = duration,
        genre = genre,
        mimeType = mimeType,
        bitrate = bitRate?.let { it * 1000 },
        sampleRate = null,
        year = year,
        trackNumber = trackNumber,
        discNumber = CloudMusicUtils.normalizeDiscNumber(discNumber),
        dateAdded = dateAdded,
        isFavorite = false,
        mpdPath = mpdId
    )
}

/**
 * Convert an [MpdSong] to an [MpdSongEntity] for database storage.
 */
fun MpdSong.toEntity(
    playlistId: String,
    nowMs: Long = System.currentTimeMillis()
): MpdSongEntity {
    return MpdSongEntity(
        id = "${playlistId}_$path",
        mpdId = path,
        playlistId = playlistId,
        title = title,
        artist = artist,
        albumArtist = albumArtist,
        album = album,
        coverArtId = path,
        duration = duration,
        trackNumber = trackNumber,
        discNumber = discNumber,
        year = year,
        genre = genre,
        bitRate = bitRate,
        mimeType = resolvedMimeType,
        suffix = suffix,
        path = path,
        dateAdded = dateAddedOr(nowMs)
    )
}
