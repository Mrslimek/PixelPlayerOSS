package com.lostf1sh.pixelplayeross.data.network.mpd

import com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlaylist
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdQueueEntry
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdSong
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdStatus
import com.lostf1sh.pixelplayeross.utils.GenreParser
import java.time.Instant

/**
 * Parses MPD protocol responses (`NAME: VALUE` lines) into models.
 *
 * Song blocks start with a `file:` line and run until the next `file:` or the
 * end of the response (the format used by `listallinfo`, `playlistinfo`,
 * `listplaylistinfo` and `currentsong`).
 */
object MpdResponseParser {

    fun parseSongs(lines: List<String>): List<MpdSong> {
        val songs = mutableListOf<MpdSong>()
        var block: MutableMap<String, MutableList<String>>? = null

        fun flush() {
            block?.let { songs.add(it.toMpdSong()) }
            block = null
        }

        for (line in lines) {
            val separator = line.indexOf(": ")
            if (separator < 0) continue
            val key = line.substring(0, separator)
            val value = line.substring(separator + 2)
            if (key == "file") {
                flush()
                block = mutableMapOf()
            }
            block?.getOrPut(key) { mutableListOf() }?.add(value)
        }
        flush()
        return songs
    }

    /**
     * Parses a `playlistinfo` response: song blocks like [parseSongs] plus the
     * trailing `Pos:`/`Id:` queue coordinates of each entry.
     */
    fun parseQueueEntries(lines: List<String>): List<MpdQueueEntry> {
        val entries = mutableListOf<MpdQueueEntry>()
        var block: MutableMap<String, MutableList<String>>? = null
        var position = -1
        var id = -1

        fun flush() {
            val currentBlock = block
            if (currentBlock != null && position >= 0 && id >= 0) {
                val song = currentBlock.toMpdSong()
                entries.add(
                    MpdQueueEntry(position = position, id = id, path = song.path, song = song)
                )
            }
            block = null
            position = -1
            id = -1
        }

        for (line in lines) {
            val separator = line.indexOf(": ")
            if (separator < 0) continue
            val key = line.substring(0, separator)
            val value = line.substring(separator + 2)
            when (key) {
                "file" -> {
                    flush()
                    block = mutableMapOf()
                }
                "Pos" -> position = value.toIntOrNull() ?: -1
                "Id" -> id = value.toIntOrNull() ?: -1
            }
            block?.getOrPut(key) { mutableListOf() }?.add(value)
        }
        flush()
        return entries
    }

    fun parsePlaylists(lines: List<String>): List<MpdPlaylist> {
        val playlists = mutableListOf<MpdPlaylist>()
        var name: String? = null
        var lastModified = 0L

        fun flush() {
            name?.let { playlists.add(MpdPlaylist(id = it, name = it, lastModified = lastModified)) }
            name = null
            lastModified = 0L
        }

        for (line in lines) {
            val separator = line.indexOf(": ")
            if (separator < 0) continue
            when (line.substring(0, separator)) {
                "playlist" -> {
                    flush()
                    name = line.substring(separator + 2)
                }
                "Last-Modified" -> lastModified = parseIso8601ToEpochMs(line.substring(separator + 2))
            }
        }
        flush()
        return playlists
    }

    fun parseStatus(lines: List<String>): MpdStatus {
        val values = lines.mapNotNull { line ->
            val separator = line.indexOf(": ")
            if (separator < 0) null else line.substring(0, separator) to line.substring(separator + 2)
        }.toMap()

        fun bool(key: String): Boolean = values[key] == "1"
        fun int(key: String): Int = values[key]?.toIntOrNull() ?: 0
        fun float(key: String): Float = values[key]?.toFloatOrNull() ?: -1f

        val audioSampleRate = values["audio"]
            ?.split(":")
            ?.firstOrNull()
            ?.toIntOrNull()
            ?: 0

        return MpdStatus(
            state = values["state"] ?: "stop",
            songId = values["songid"]?.toIntOrNull() ?: -1,
            elapsedSeconds = float("elapsed").takeIf { values.containsKey("elapsed") } ?: -1f,
            durationSeconds = float("duration").takeIf { values.containsKey("duration") } ?: -1f,
            bitrateKbps = int("bitrate"),
            audioSampleRate = audioSampleRate,
            repeat = bool("repeat"),
            random = bool("random"),
            single = values["single"] == "1" || values["single"] == "oneshot",
            consume = values["consume"] == "1" || values["consume"] == "oneshot",
            error = values["error"],
            songPos = values["song"]?.toIntOrNull() ?: -1,
            playlistVersion = int("playlist"),
            playlistLength = int("playlistlength"),
            volume = values["volume"]?.toIntOrNull() ?: -1,
            audioFormat = values["audio"]
        )
    }

    private fun Map<String, MutableList<String>>.toMpdSong(): MpdSong {
        fun first(key: String): String? = this[key]?.firstOrNull()?.takeIf { it.isNotBlank() }
        fun firstInt(key: String): Int? = first(key)?.let { parseLeadingInt(it) }

        val path = first("file").orEmpty()
        val suffix = path.substringAfterLast('.', "").lowercase()
            .takeIf { it.isNotBlank() && !it.contains('/') }

        val durationMs = first("duration")?.toFloatOrNull()?.let { (it * 1000).toLong() }
            ?: first("Time")?.toLongOrNull()?.let { it * 1000L }
            ?: 0L

        val formatSampleRate = first("Format")?.substringBefore(":")?.toIntOrNull()

        return MpdSong(
            path = path,
            title = first("Title") ?: titleFallback(path),
            artist = first("Artist") ?: "Unknown Artist",
            albumArtist = first("AlbumArtist"),
            album = first("Album") ?: "Unknown Album",
            duration = durationMs,
            trackNumber = firstInt("Track") ?: 0,
            discNumber = firstInt("Disc") ?: 0,
            year = first("Date")?.let { parseYear(it) } ?: 0,
            genre = GenreParser.joinValues(this["Genre"] ?: emptyList()),
            bitRate = null,
            sampleRate = formatSampleRate,
            contentType = null,
            suffix = suffix,
            created = parseIso8601ToEpochMs(first("Added"))
        )
    }

    /** `1/12` -> 1 (MPD reports Track/Disc as `current/total` when both are known). */
    private fun parseLeadingInt(value: String): Int =
        value.substringBefore("/").trim().toIntOrNull() ?: 0

    private fun parseYear(date: String): Int =
        Regex("""^(\d{4})""").find(date.trim())?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun titleFallback(path: String): String {
        val baseName = path.substringAfterLast('/')
        val withoutExtension = baseName.substringBeforeLast('.', baseName)
        return withoutExtension.ifBlank { baseName }.ifBlank { "Unknown Title" }
    }

    internal fun parseIso8601ToEpochMs(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        return runCatching { Instant.parse(value.trim()).toEpochMilli() }.getOrDefault(0L)
    }
}
