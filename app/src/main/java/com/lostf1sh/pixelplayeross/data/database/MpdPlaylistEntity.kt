package com.lostf1sh.pixelplayeross.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Represents a stored playlist cached from an MPD server.
 *
 * MPD playlist names are their identity, so [id] and [name] are the same value.
 */
@Entity(tableName = "mpd_playlists")
data class MpdPlaylistEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "song_count") val songCount: Int,
    @ColumnInfo(name = "last_sync_time") val lastSyncTime: Long
)
