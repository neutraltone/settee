/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import android.os.SystemClock
import android.util.Log
import com.frostwire.jlibtorrent.Priority
import com.frostwire.jlibtorrent.SessionHandle
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.SessionParams
import com.frostwire.jlibtorrent.SettingsPack
import com.frostwire.jlibtorrent.TcpEndpoint
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.TorrentInfo
import com.frostwire.jlibtorrent.swig.settings_pack
import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.BitSet

/** A libtorrent session set up from [config] (see [LibtorrentSettings]), on the POSIX disk backend. */
internal fun sessionParams(config: TorrentEngineConfig): SessionParams {
    val wanted = LibtorrentSettings.from(config)
    val pack = SettingsPack()
        .uploadRateLimit(wanted.uploadRateLimit)
        .connectionsLimit(wanted.connectionsLimit)
        .activeSeeds(wanted.activeSeeds)
        .setInteger(settings_pack.int_types.max_queued_disk_bytes.swigValue(), wanted.maxQueuedDiskBytes)
        .setInteger(settings_pack.int_types.send_buffer_watermark.swigValue(), wanted.sendBufferWatermark)
        .setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), wanted.enableUpnp)
        .setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), wanted.enableNatPmp)
        .setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), wanted.enableLsd)
        .setBoolean(settings_pack.bool_types.enable_dht.swigValue(), wanted.enableDht)
    return SessionParams(pack).apply { setPosixDiskIO() }
}

/** The magnet link for [request]: its info hash and the add-on's trackers. */
internal fun magnetFor(request: TorrentRequest): String = buildString {
    append("magnet:?xt=urn:btih:").append(request.infoHash)
    request.trackers.forEach { append("&tr=").append(URLEncoder.encode(it, "UTF-8")) }
}

/** One torrent in [LibtorrentEngine], from start to stop, with the session made for it. */
internal class RunningTorrent(val request: TorrentRequest, val folder: File) {
    val startedAt = SystemClock.elapsedRealtime()

    // Touched by the caller's, the worker's and the alert thread.
    @Volatile var session: SessionManager? = null

    @Volatile var handle: TorrentHandle? = null

    @Volatile var peersSeen = 0

    @Volatile var stopped = false

    // Set under the engine's lock once the file list arrives, read after waiting on it.
    var pieceLength = 0
    var fileOffset = 0L
    var fileSize = 0L
    var lastPiece = 0

    @Volatile var path: File? = null

    // PROTOTYPE (#686, ADR 0013): the window. Set once the file list arrives.
    @Volatile var windowed = false
    var fileIndex = 0
    var firstPiece = 0
    var numPieces = 0
    var roomAtStart = 0L

    /** Pieces in the file on disk now; libtorrent's own view is wrong for a moment at each re-add. */
    val claimed = BitSet()

    /** Off from the swap to the re-added torrent: the old one's alerts aren't about the new file. */
    @Volatile var acceptPieceAlerts = true

    @Volatile var readding = false

    /** The last piece a read asked for. */
    @Volatile var readPiece = -1

    /** Pieces before this were freed at the last re-add: reading one is a skip back. */
    @Volatile var freedBefore = -1

    @Volatile var generation = 0

    @Volatile var saveDir: File = folder

    @Volatile var pendingAdd: PendingAdd? = null

    @Volatile var resetDeadlines = false

    @Volatile var readdStartedAt = 0L

    @Volatile var readdedAt = 0L

    @Volatile var awaitingFirstPiece = false
    var readds = 0

    // Only the reading thread touches these.
    private var file: RandomAccessFile? = null
    private var openPath: File? = null
    private var deadlinesFrom = -1
    private var windowFrom = -1

    fun hasClaimed(piece: Int): Boolean = synchronized(claimed) { claimed.get(piece) }

    fun pieceAt(position: Long): Int = ((fileOffset + position) / pieceLength).toInt()

    /** Reads from the file on disk, up to the end of the piece holding [position]. */
    fun readFile(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        val pieceEnd = (pieceAt(position) + 1L) * pieceLength - fileOffset
        val count = minOf(length.toLong(), pieceEnd - position, fileSize - position).toInt()
        val now = path
        if (now != openPath) {
            runCatching { file?.close() }
            file = null
            openPath = now
        }
        val file = file ?: RandomAccessFile(now, "r").also { file = it }
        file.seek(position)
        return file.read(buffer, offset, count)
    }

    /**
     * Deadlines on the pieces from [piece] on, nearest first. Moving on within the window only
     * adds the newly reached pieces; a jump outside it (a seek) clears the old deadlines first, or
     * libtorrent would keep spending the connection on the place the viewer left.
     */
    fun raise(handle: TorrentHandle, piece: Int, config: TorrentEngineConfig) {
        if (resetDeadlines) {
            resetDeadlines = false
            deadlinesFrom = -1
            windowFrom = -1
        }
        if (windowed) applyWindow(handle, piece, config)
        val from = deadlinesFrom
        if (piece == from) return
        if (from < 0 || piece < from || piece > from + config.readAheadPieces) handle.clearPieceDeadlines()
        val last = minOf(piece + config.readAheadPieces - 1, lastPiece)
        for (p in piece..last) {
            if (!handle.havePiece(p)) handle.setPieceDeadline(p, (p - piece + 1) * config.deadlineStepMillis)
        }
        deadlinesFrom = piece
    }

    /**
     * Only the pieces from [piece] to [TorrentEngineConfig.windowAheadBytes] after it are fetched;
     * everything else is skipped, or sequential download would race to the end and fill the disk
     * with pieces nothing can drop. Moved in steps, not every piece: each call sends the whole list.
     */
    private fun applyWindow(handle: TorrentHandle, piece: Int, config: TorrentEngineConfig) {
        val from = windowFrom
        if (from >= 0 && piece >= from && piece < from + WINDOW_STEP_PIECES) return
        handle.prioritizePieces(windowPriorities(piece, config))
        windowFrom = piece
    }

    fun windowPriorities(piece: Int, config: TorrentEngineConfig): Array<Priority> {
        val ahead = piecesIn(config.windowAheadBytes)
        val priorities = Array(numPieces) { Priority.IGNORE }
        for (p in maxOf(piece, firstPiece)..minOf(piece + ahead - 1, lastPiece)) priorities[p] = Priority.NORMAL
        return priorities
    }

    fun piecesIn(bytes: Long): Int = ((bytes + pieceLength - 1) / pieceLength).toInt()

    /** Whether all of [piece] lies in the chosen file, so a copy of the file holds the whole piece. */
    fun wholeInFile(piece: Int, torrentSize: Long): Boolean {
        val start = piece.toLong() * pieceLength
        val end = minOf(start + pieceLength, torrentSize)
        return start >= fileOffset && end <= fileOffset + fileSize
    }

    /** Copies [pieces] from the file at [path] into [to], at the same offsets. Returns bytes copied. */
    fun copyPieces(pieces: BitSet, to: File): Long {
        to.parentFile?.mkdirs()
        val buffer = ByteArray(COPY_BUFFER)
        var copied = 0L
        RandomAccessFile(path, "r").use { from ->
            RandomAccessFile(to, "rw").use { out ->
                var p = pieces.nextSetBit(0)
                while (p >= 0) {
                    var pos = maxOf(0L, p.toLong() * pieceLength - fileOffset)
                    val end = minOf(fileSize, (p + 1L) * pieceLength - fileOffset)
                    while (pos < end) {
                        val n = minOf(buffer.size.toLong(), end - pos).toInt()
                        from.seek(pos)
                        from.readFully(buffer, 0, n)
                        out.seek(pos)
                        out.write(buffer, 0, n)
                        pos += n
                        copied += n
                    }
                    p = pieces.nextSetBit(p + 1)
                }
            }
        }
        return copied
    }

    /** Removes the torrent with its files, shuts the session down and empties its folder. */
    fun tearDown() {
        runCatching { file?.close() }
        val session = session
        this.session = null
        if (session != null) {
            runCatching {
                handle?.takeIf { it.isValid }?.let { session.remove(it, SessionHandle.DELETE_FILES) }
                session.stop()
            }.onFailure { Log.w(TAG, "Torrent session didn't stop cleanly", it) }
        }
        folder.deleteRecursively()
    }

    private companion object {
        const val TAG = "TorrentEngine"
        const val WINDOW_STEP_PIECES = 8
        const val COPY_BUFFER = 1024 * 1024
    }
}

/** PROTOTYPE (#686): what the torrent is added back with, once the old one has gone. */
internal class PendingAdd(
    val info: TorrentInfo,
    val dir: File,
    val oldDir: File,
    val have: BitSet,
    val peers: List<TcpEndpoint>,
)
