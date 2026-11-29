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
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.swig.settings_pack
import java.io.File
import java.io.RandomAccessFile
import java.net.URLEncoder
import java.util.BitSet
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A libtorrent session set up from [config] (see [LibtorrentSettings]), on the POSIX disk backend.
 * [listen] overrides where it listens: a second session can't share the first one's port.
 */
internal fun sessionParams(config: TorrentEngineConfig, listen: String? = null): SessionParams {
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
    if (listen != null) pack.listenInterfaces(listen)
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

    // PROTOTYPE (#686): the leapfrog. Set once the file list arrives.
    @Volatile var windowed = false
    var fileIndex = 0
    var firstPiece = 0
    var numPieces = 0

    /** The second session, made once a torrent turns out to be windowed; the copies take turns. */
    @Volatile var sessionB: SessionManager? = null

    /** The copies alive now, oldest first: one, or two around a switch. */
    val legs = CopyOnWriteArrayList<Leg>()

    /** Set when the legs change, so the next read sends every copy its priorities again. */
    @Volatile var legsChanged = false

    /** The last piece a read asked for. */
    @Volatile var readPiece = -1

    @Volatile var leaps = 0

    // Only the reading thread touches these.
    private var file: RandomAccessFile? = null
    private var openPath: File? = null
    private var deadlinesFrom = -1
    private var windowFrom = -1

    fun pieceAt(position: Long): Int = ((fileOffset + position) / pieceLength).toInt()

    /** The copy that fetches [piece]: the one whose stretch holds it, or the oldest for a piece before them all. */
    fun legFor(piece: Int): Leg {
        val legs = legs.toList()
        return legs.firstOrNull { piece >= it.from && piece < it.until }
            ?: legs.firstOrNull()
            ?: throw TorrentReadException("Torrent stopped")
    }

    /** Reads from [path], up to the end of the piece holding [position]. */
    fun readFile(path: File, position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        val pieceEnd = (pieceAt(position) + 1L) * pieceLength - fileOffset
        val count = minOf(length.toLong(), pieceEnd - position, fileSize - position).toInt()
        if (path != openPath) {
            runCatching { file?.close() }
            file = null
            openPath = path
        }
        val file = file ?: RandomAccessFile(path, "r").also { file = it }
        file.seek(position)
        return file.read(buffer, offset, count)
    }

    /**
     * Deadlines on the pieces from [piece] on, nearest first, each on the copy that fetches it.
     * Moving on within the window only adds the newly reached pieces; a jump outside it (a seek)
     * clears the old deadlines first, or libtorrent would keep spending the connection on the place
     * the viewer left.
     */
    fun raise(piece: Int, config: TorrentEngineConfig) {
        val changed = legsChanged
        if (changed) {
            legsChanged = false
            windowFrom = -1
        }
        if (windowed) applyWindow(piece, config)
        val from = deadlinesFrom
        if (piece == from && !changed) return
        if (from < 0 || piece < from || piece > from + config.readAheadPieces) {
            legs.forEach { leg -> leg.handle?.takeIf { it.isValid }?.clearPieceDeadlines() }
        }
        val last = minOf(piece + config.readAheadPieces - 1, lastPiece)
        for (p in piece..last) {
            val leg = legFor(p)
            val handle = leg.handle?.takeIf { it.isValid } ?: continue
            if (!leg.has(p)) handle.setPieceDeadline(p, (p - piece + 1) * config.deadlineStepMillis)
        }
        deadlinesFrom = piece
    }

    /**
     * Each copy fetches only its part of the window from [piece] to
     * [TorrentEngineConfig.windowAheadBytes] after it, or sequential download would race to the
     * end and fill the disk. A copy whose stretch starts beyond the window still fetches its first
     * [WARM_PIECES], so it has peers and is moving by the time playback reaches it. Moved in
     * steps, not every piece: each call sends the whole list.
     */
    private fun applyWindow(piece: Int, config: TorrentEngineConfig) {
        val from = windowFrom
        if (from >= 0 && piece >= from && piece < from + WINDOW_STEP_PIECES) return
        legs.forEach { leg ->
            leg.handle?.takeIf { it.isValid }?.prioritizePieces(windowPriorities(leg, piece, config))
        }
        windowFrom = piece
    }

    fun windowPriorities(leg: Leg, piece: Int, config: TorrentEngineConfig): Array<Priority> {
        val priorities = Array(numPieces) { Priority.IGNORE }
        val windowEnd = minOf(piece + piecesIn(config.windowAheadBytes) - 1, lastPiece, leg.until - 1)
        for (p in maxOf(piece, leg.from, firstPiece)..windowEnd) priorities[p] = Priority.NORMAL
        if (leg.from > piece) {
            for (p in leg.from..minOf(leg.from + WARM_PIECES - 1, leg.until - 1, lastPiece)) {
                priorities[p] = Priority.NORMAL
            }
        }
        return priorities
    }

    fun piecesIn(bytes: Long): Int = ((bytes + pieceLength - 1) / pieceLength).toInt()

    /** Removes every copy with its files, shuts the sessions down and empties the folder. */
    fun tearDown() {
        runCatching { file?.close() }
        val sessions = listOfNotNull(session, sessionB)
        session = null
        sessionB = null
        legs.forEach { leg ->
            runCatching { leg.handle?.takeIf { it.isValid }?.let { leg.session.remove(it, SessionHandle.DELETE_FILES) } }
        }
        legs.clear()
        sessions.forEach { session ->
            runCatching { session.stop() }.onFailure { Log.w(TAG, "Torrent session didn't stop cleanly", it) }
        }
        folder.deleteRecursively()
    }

    private companion object {
        const val TAG = "TorrentEngine"
        const val WINDOW_STEP_PIECES = 8
        const val WARM_PIECES = 2
    }
}

/** PROTOTYPE (#686): one copy of the torrent, in one session, fetching one stretch of the file. */
internal class Leg(val number: Int, val session: SessionManager, val dir: File) {
    @Volatile var handle: TorrentHandle? = null

    @Volatile var path: File? = null

    /** The first piece this copy fetches; moved back if the viewer skips back before it. */
    @Volatile var from = 0

    /** The first piece it leaves to the next copy. */
    @Volatile var until = Int.MAX_VALUE

    /** Pieces in this copy's file. */
    val claimed = BitSet()

    @Volatile var addedAt = 0L

    @Volatile var firstPieceLogged = false

    /** Paused once it holds everything up to the switch, so its peers can move to the next copy. */
    @Volatile var paused = false

    fun has(piece: Int): Boolean = synchronized(claimed) { claimed.get(piece) }

    fun held(): Int = synchronized(claimed) { claimed.cardinality() }
}
