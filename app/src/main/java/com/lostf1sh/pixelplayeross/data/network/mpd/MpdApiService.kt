package com.lostf1sh.pixelplayeross.data.network.mpd

import com.lostf1sh.pixelplayeross.data.mpd.model.MpdCredentials
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdQueueEntry
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlaylist
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdSong
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** MPD protocol error (`ACK [code@position] {command} message`). */
class MpdApiException(val errorCode: Int, message: String) : Exception(message)

/**
 * Raw MPD protocol client over a single persistent TCP connection.
 *
 * MPD uses a line-based UTF-8 text protocol: the server greeting is
 * `OK MPD <version>`, each command is answered with `NAME: VALUE` lines
 * terminated by `OK` (or an `ACK` error line). Binary responses
 * (`albumart`/`readpicture`) are `binary: <n>` followed by n raw bytes, a
 * newline, and the terminating `OK`; large objects are fetched in chunks by
 * repeating the command with increasing offsets.
 *
 * All operations are serialized on one connection behind a [Mutex]; a broken
 * connection is dropped and re-established on the next call.
 */
@Singleton
class MpdApiService @Inject constructor() {

    private companion object {
        const val TAG = "MpdApiService"
        const val CONNECT_TIMEOUT_MS = 6_000
        const val READ_TIMEOUT_MS = 15_000
        const val ERROR_NO_EXIST = 50
        const val MAX_FOLLOWING_QUEUE_CONTEXT = 50
    }

    @Volatile
    private var credentials: MpdCredentials? = null

    private val connectionLock = Mutex()

    /** Paths already known to have no artwork; avoids repeating two doomed round-trips per bind. */
    private val noArtPaths = ConcurrentHashMap.newKeySet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val playGeneration = AtomicInteger(0)
    private var socket: Socket? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null

    fun setCredentials(credentials: MpdCredentials) {
        this.credentials = credentials
        closeConnection()
    }

    fun clearCredentials() {
        credentials = null
        closeConnection()
    }

    fun hasCredentials(): Boolean = credentials?.isValid == true

    fun getCredentials(): MpdCredentials? = credentials

    fun getStreamUrl(): String? = credentials?.takeIf { it.isValid }?.streamUrl

    // ------------------------------------------------------------- commands

    suspend fun ping(): Result<Unit> = runCommand {
        execute("status")
        Unit
    }

    suspend fun getStatus(): Result<MpdStatus> = runCommand {
        MpdResponseParser.parseStatus(execute("status"))
    }

    suspend fun getCurrentSong(): Result<MpdSong?> = runCommand {
        val lines = execute("currentsong")
        MpdResponseParser.parseSongs(lines).firstOrNull()
    }

    suspend fun listAllInfo(): Result<List<MpdSong>> = runCommand {
        MpdResponseParser.parseSongs(execute("listallinfo"))
    }

    suspend fun listPlaylists(): Result<List<MpdPlaylist>> = runCommand {
        MpdResponseParser.parsePlaylists(execute("listplaylists"))
    }

    suspend fun listPlaylistInfo(name: String): Result<List<MpdSong>> = runCommand {
        MpdResponseParser.parseSongs(execute("listplaylistinfo ${quote(name)}"))
    }

    /**
     * Fetches cover art for [path] on a short-lived dedicated connection:
     * embedded pictures (`readpicture`) first, then directory covers
     * (`albumart`). Using a separate connection keeps large/slow transfers
     * from blocking the main command connection (status polling, transport).
     * Returns null when the server has no art for the song; known art-less
     * paths are remembered for the rest of the process lifetime.
     */
    suspend fun getAlbumArt(path: String): Result<ByteArray?> {
        val creds = credentials
            ?: return Result.failure(IllegalStateException("No MPD credentials configured"))
        if (!creds.isValid) {
            return Result.failure(
                IllegalArgumentException(creds.connectionValidationError() ?: "Invalid MPD settings")
            )
        }
        if (path in noArtPaths) return Result.success(null)
        return try {
            withContext(Dispatchers.IO) {
                val bytes = fetchAlbumArtOnNewConnection(creds, path)
                if (bytes == null) noArtPaths.add(path)
                Result.success(bytes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchAlbumArtOnNewConnection(creds: MpdCredentials, path: String): ByteArray? {
        var socket: Socket? = null
        try {
            val newSocket = Socket()
            newSocket.connect(InetSocketAddress(creds.normalizedHost, creds.port), CONNECT_TIMEOUT_MS)
            newSocket.tcpNoDelay = true
            newSocket.soTimeout = READ_TIMEOUT_MS
            socket = newSocket
            val input = BufferedInputStream(newSocket.getInputStream())
            val output = BufferedOutputStream(newSocket.getOutputStream())

            val greeting = readLineFrom(input)
            if (!greeting.startsWith("OK MPD")) {
                throw IOException("Unexpected MPD greeting: $greeting")
            }
            if (creds.password.isNotBlank()) {
                output.write(("password ${quote(creds.password)}\n").toByteArray(Charsets.UTF_8))
                output.flush()
                val reply = readLineFrom(input)
                if (reply.startsWith("ACK")) throw parseAck(reply)
            }
            return readBinaryFrom(input, output, "readpicture ${quote(path)}")
                ?: readBinaryFrom(input, output, "albumart ${quote(path)}")
        } finally {
            runCatching { socket?.close() }
        }
    }

    /**
     * Replaces the server queue with [paths] and starts playing at
     * [startIndex]. The httpd streaming output is (re-)enabled first when the
     * server knows one, so playback never fails with "all outputs disabled"
     * just because every output happened to be toggled off.
     */
    suspend fun playQueue(
        paths: List<String>,
        startIndex: Int,
        destination: com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination =
            com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination.PHONE
    ): Result<Unit> {
        val generation = playGeneration.incrementAndGet()
        val started = runCommand {
            require(paths.isNotEmpty()) { "Cannot play an empty queue on the MPD server" }
            applyPlayDestinationLocked(destination)
            execute("clear")

            // Start playback immediately with the tapped song (or the first
            // addable song after it): adding a whole-library context first
            // would delay audible playback by seconds of round-trips.
            val start = startIndex.coerceIn(paths.indices)
            val order = (start until paths.size) + (0 until start)
            var startedIndex = -1
            for (index in order) {
                try {
                    execute("add ${quote(paths[index])}")
                    startedIndex = index
                    break
                } catch (e: MpdApiException) {
                    Timber.w(e, "$TAG: Skipping unaddable server song: ${paths[index]}")
                }
            }
            require(startedIndex >= 0) { "No songs could be added to the MPD queue" }
            execute("play 0")
            startedIndex
        }
        return started.map { startedIndex ->
            // Append the following context in the background (bounded), so a
            // tap from the middle of a huge list stays responsive. A newer
            // tap supersedes these appends via the generation counter.
            scope.launch { appendFollowing(paths, startedIndex + 1, generation) }
            Unit
        }
    }

    private suspend fun appendFollowing(paths: List<String>, fromIndex: Int, generation: Int) {
        var remaining = MAX_FOLLOWING_QUEUE_CONTEXT
        var index = fromIndex
        while (index < paths.size && remaining > 0) {
            if (playGeneration.get() != generation) return
            val path = paths[index]
            val result = runCommand { execute("add ${quote(path)}") }
            if (result.isSuccess) {
                remaining--
            } else {
                Timber.w(result.exceptionOrNull(), "$TAG: Skipping unaddable server song: $path")
            }
            index++
        }
    }

    suspend fun seekCur(positionSeconds: Float): Result<Unit> = runCommand {
        execute("seekcur $positionSeconds")
        Unit
    }

    /** Applies a playback destination to the server outputs right now. */
    suspend fun applyPlayDestination(destination: MpdPlayDestination): Result<Unit> = runCommand {
        applyPlayDestinationLocked(destination)
        Unit
    }

    suspend fun queueInfo(): Result<List<MpdQueueEntry>> = runCommand {
        MpdResponseParser.parseQueueEntries(execute("playlistinfo"))
    }

    suspend fun playAtPosition(position: Int): Result<Unit> = runCommand {
        execute("play $position")
        Unit
    }

    suspend fun deleteQueueItem(id: Int): Result<Unit> = runCommand {
        execute("deleteid $id")
        Unit
    }

    suspend fun moveQueueItem(fromPosition: Int, toPosition: Int): Result<Unit> = runCommand {
        execute("move $fromPosition $toPosition")
        Unit
    }

    suspend fun setPaused(paused: Boolean): Result<Unit> = runCommand {
        execute("pause ${if (paused) 1 else 0}")
        Unit
    }

    suspend fun next(): Result<Unit> = runCommand {
        execute("next")
        Unit
    }

    suspend fun previous(): Result<Unit> = runCommand {
        execute("previous")
        Unit
    }

    suspend fun stop(): Result<Unit> = runCommand {
        execute("stop")
        Unit
    }

    suspend fun setRepeat(repeat: Boolean, single: Boolean): Result<Unit> = runCommand {
        execute("repeat ${if (repeat) 1 else 0}")
        execute("single ${if (single) 1 else 0}")
        Unit
    }

    suspend fun setRandom(random: Boolean): Result<Unit> = runCommand {
        execute("random ${if (random) 1 else 0}")
        Unit
    }

    // ------------------------------------------------------------ internals

    private suspend fun <T> runCommand(block: suspend () -> T): Result<T> {
        val creds = credentials
            ?: return Result.failure(IllegalStateException("No MPD credentials configured"))
        if (!creds.isValid) {
            return Result.failure(IllegalArgumentException(creds.connectionValidationError() ?: "Invalid MPD settings"))
        }
        return try {
            withContext(Dispatchers.IO) {
                connectionLock.withLock {
                    try {
                        ensureConnectedLocked(creds)
                        Result.success(block())
                    } catch (e: MpdApiException) {
                        Result.failure(e)
                    } catch (e: IOException) {
                        Timber.w(e, "$TAG: Connection to MPD failed, will reconnect next call")
                        closeConnectionLocked()
                        Result.failure(e)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun ensureConnectedLocked(creds: MpdCredentials) {
        val existing = socket
        if (existing != null && existing.isConnected && !existing.isClosed) return

        closeConnectionLocked()
        val newSocket = Socket()
        newSocket.connect(InetSocketAddress(creds.normalizedHost, creds.port), CONNECT_TIMEOUT_MS)
        newSocket.tcpNoDelay = true
        newSocket.soTimeout = READ_TIMEOUT_MS
        socket = newSocket
        input = BufferedInputStream(newSocket.getInputStream())
        output = BufferedOutputStream(newSocket.getOutputStream())

        val greeting = readLineLocked()
        if (!greeting.startsWith("OK MPD")) {
            closeConnectionLocked()
            throw IOException("Unexpected MPD greeting: $greeting")
        }
        if (creds.password.isNotBlank()) {
            executeLocked("password ${quote(creds.password)}")
        }
    }

    /** Sends one command and returns its response lines (without the OK/ACK terminator). */
    private fun executeLocked(command: String): List<String> {
        val out = output ?: throw IOException("Not connected to MPD")
        out.write((command + "\n").toByteArray(Charsets.UTF_8))
        out.flush()

        val lines = mutableListOf<String>()
        while (true) {
            val line = readLineLocked()
            when {
                line == "OK" || line.startsWith("list_OK") -> return lines
                line.startsWith("ACK") -> throw parseAck(line)
                else -> lines.add(line)
            }
        }
    }

    private suspend fun execute(command: String): List<String> = executeLocked(command)

    /**
     * Runs a binary command (`albumart`/`readpicture`) chunk by chunk on the
     * given streams. Returns null when the server has no such object
     * (ACK 50) or the object is empty (successful response without a
     * `binary:` chunk).
     */
    private fun readBinaryFrom(
        input: BufferedInputStream,
        output: BufferedOutputStream,
        commandPrefix: String
    ): ByteArray? {
        val buffer = ByteArrayOutputStream()
        var offset = 0
        var totalSize = -1

        while (true) {
            output.write(("$commandPrefix $offset\n").toByteArray(Charsets.UTF_8))
            output.flush()

            var chunkLength = -1
            var sawBinary = false
            while (true) {
                val line = readLineFrom(input)
                when {
                    line.startsWith("size:") -> totalSize = line.substringAfter(":").trim().toIntOrNull() ?: -1
                    line.startsWith("binary:") -> {
                        chunkLength = line.substringAfter(":").trim().toIntOrNull() ?: -1
                        sawBinary = true
                        break
                    }
                    line == "OK" -> return buffer.toByteArray().takeIf { it.isNotEmpty() }
                    line.startsWith("ACK") -> {
                        val ack = parseAck(line)
                        if (ack.errorCode == ERROR_NO_EXIST) return null
                        throw ack
                    }
                    // Other header lines (type:, file:) are ignored.
                }
            }
            if (!sawBinary || chunkLength < 0) return buffer.toByteArray().takeIf { it.isNotEmpty() }

            val chunk = ByteArray(chunkLength)
            readFullyFrom(input, chunk)
            buffer.write(chunk)
            offset += chunkLength

            // One trailing newline follows the binary payload, then the OK terminator.
            readByteFrom(input)
            val terminator = readLineFrom(input)
            if (terminator.startsWith("ACK")) {
                throw parseAck(terminator)
            }
            if (chunkLength == 0 || (totalSize >= 0 && offset >= totalSize)) {
                return buffer.toByteArray().takeIf { it.isNotEmpty() }
            }
        }
    }

    private fun readLineFrom(stream: BufferedInputStream): String {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val byte = stream.read()
            if (byte == -1) throw IOException("MPD connection closed")
            if (byte == '\n'.code) break
            bytes.write(byte)
        }
        return bytes.toString(Charsets.UTF_8.name()).trimEnd('\r')
    }

    private fun readByteFrom(stream: BufferedInputStream): Int {
        val byte = stream.read()
        if (byte == -1) throw IOException("MPD connection closed")
        return byte
    }

    private fun readFullyFrom(stream: BufferedInputStream, target: ByteArray) {
        var read = 0
        while (read < target.size) {
            val count = stream.read(target, read, target.size - read)
            if (count == -1) throw IOException("MPD connection closed during binary read")
            read += count
        }
    }

    private fun applyPlayDestinationLocked(
        destination: com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination
    ) {
        val lines = try {
            executeLocked("outputs")
        } catch (e: Exception) {
            Timber.w(e, "$TAG: Could not read outputs before play; continuing")
            return
        }

        data class Output(val id: String, val plugin: String, val enabled: Boolean)

        val outputs = mutableListOf<Output>()
        var outputId: String? = null
        var plugin: String? = null
        var enabled: String? = null

        fun flushOutput() {
            val id = outputId
            val pluginName = plugin
            if (id != null && pluginName != null) {
                outputs.add(Output(id, pluginName, enabled == "1"))
            }
            outputId = null
            plugin = null
            enabled = null
        }

        for (line in lines) {
            val separator = line.indexOf(": ")
            if (separator < 0) continue
            when (line.substring(0, separator)) {
                "outputid" -> {
                    flushOutput()
                    outputId = line.substring(separator + 2)
                }
                "plugin" -> plugin = line.substring(separator + 2)
                "outputenabled" -> enabled = line.substring(separator + 2)
            }
        }
        flushOutput()

        // Enable wanted outputs first, then disable unwanted ones: disabling
        // the only enabled output mid-playback makes MPD pause playback.
        for (pass in 0..1) {
            for (output in outputs) {
                val wantEnabled = when (destination) {
                    com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination.PHONE ->
                        output.plugin == "httpd"
                    com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination.SERVER ->
                        output.plugin == "pulse"
                    com.lostf1sh.pixelplayeross.data.mpd.model.MpdPlayDestination.BOTH ->
                        output.plugin == "httpd" || output.plugin == "pulse"
                }
                if (wantEnabled != (pass == 0) || wantEnabled == output.enabled) continue
                try {
                    executeLocked("${if (wantEnabled) "enableoutput" else "disableoutput"} ${output.id}")
                    Timber.d("$TAG: ${if (wantEnabled) "Enabled" else "Disabled"} ${output.plugin} output ${output.id}")
                } catch (e: Exception) {
                    Timber.w(e, "$TAG: Failed to set ${output.plugin} output ${output.id} enabled=$wantEnabled")
                }
            }
        }
    }

    private fun parseAck(line: String): MpdApiException {
        // ACK [error@command_listNum] {current_command} message_text
        val code = Regex("""ACK \[(\d+)@""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        val message = line.substringAfter("}").trim().ifBlank { line }
        return MpdApiException(code, message)
    }

    private fun readLineLocked(): String {
        val stream = input ?: throw IOException("Not connected to MPD")
        val bytes = ByteArrayOutputStream()
        while (true) {
            val byte = stream.read()
            if (byte == -1) throw IOException("MPD connection closed")
            if (byte == '\n'.code) break
            bytes.write(byte)
        }
        return bytes.toString(Charsets.UTF_8.name()).trimEnd('\r')
    }

    private fun readByteLocked(): Int {
        val stream = input ?: throw IOException("Not connected to MPD")
        val byte = stream.read()
        if (byte == -1) throw IOException("MPD connection closed")
        return byte
    }

    private fun readFullyLocked(target: ByteArray) {
        val stream = input ?: throw IOException("Not connected to MPD")
        var read = 0
        while (read < target.size) {
            val count = stream.read(target, read, target.size - read)
            if (count == -1) throw IOException("MPD connection closed during binary read")
            read += count
        }
    }

    private fun closeConnectionLocked() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    @Synchronized
    private fun closeConnection() {
        runCatching { socket?.close() }
        socket = null
        input = null
        output = null
    }

    private fun quote(argument: String): String =
        "\"" + argument.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
