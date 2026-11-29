/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import android.os.Build
import android.os.SystemClock
import android.system.Os
import android.util.Log
import com.frostwire.jlibtorrent.TorrentInfo
import com.frostwire.jlibtorrent.AddTorrentParams
import com.frostwire.jlibtorrent.AlertListener
import com.frostwire.jlibtorrent.ErrorCode
import com.frostwire.jlibtorrent.Priority
import com.frostwire.jlibtorrent.SessionHandle
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.TcpEndpoint
import com.frostwire.jlibtorrent.TorrentFlags
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.alerts.Alert
import com.frostwire.jlibtorrent.alerts.AlertType
import com.frostwire.jlibtorrent.alerts.PieceFinishedAlert
import com.frostwire.jlibtorrent.alerts.TorrentAlert
import com.frostwire.jlibtorrent.alerts.TorrentErrorAlert
import com.frostwire.jlibtorrent.swig.torrent_info
import com.frostwire.jlibtorrent.swig.bitfield
import com.frostwire.jlibtorrent.swig.error_code
import com.frostwire.jlibtorrent.swig.string_vector
import java.io.File
import java.io.InterruptedIOException
import java.util.BitSet
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [TorrentEngine] on libtorrent, through FrostWire's jlibtorrent bindings (ADR 0012).
 *
 * A libtorrent session is made for each torrent and shut down with it, so nothing of the library
 * runs, listens or holds memory between plays. Library calls that can block (starting and stopping
 * the session, removing the torrent, the start-up watchdog) run on one background thread, in
 * order, so [start] and [stop] return at once and a start always follows the previous stop's
 * clean-up. [read] runs on the caller's thread, Media3's loader thread in #670.
 *
 * Streaming follows libtorrent's own documentation: the torrent is added from a magnet link with
 * sequential download on, every file but the chosen one is set to be skipped, and each read sets
 * piece deadlines over a window from the read position, cleared and set again after a seek. Pieces
 * are written with the POSIX disk backend: no memory-mapped files (a 32-bit Stick has little address
 * space to map a multi-gigabyte file into) and no write cache of its own, so a piece libtorrent has
 * verified is already in the file [read] opens.
 */
class LibtorrentEngine(
    private val cache: TorrentCache,
    private val config: TorrentEngineConfig = TorrentEngineConfig(),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : TorrentEngine {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "TorrentEngine").apply { isDaemon = true }
    }

    private val _status = MutableStateFlow<TorrentStatus>(TorrentStatus.Idle)
    override val status: StateFlow<TorrentStatus> = _status

    // Guarded by [lock].
    private var current: RunningTorrent? = null

    override fun start(request: TorrentRequest) {
        stop()
        val run = RunningTorrent(request, cache.folderFor(request.infoHash))
        // Starting afresh deletes what the last one fetched, so each start is worth a line.
        Log.i(TAG, "Torrent starting, file ${request.fileIndex ?: "largest"}")
        lock.withLock {
            current = run
            _status.value = TorrentStatus.Connecting()
        }
        if (sdkInt < MIN_SDK) {
            fail(run, TorrentFailure.UNSUPPORTED_DEVICE, "API $sdkInt")
        } else {
            worker.execute { begin(run) }
        }
    }

    private fun begin(run: RunningTorrent) {
        if (run.stopped) return
        try {
            run.saveDir = File(run.folder, "g0").apply { mkdirs() }
            val session = SessionManager(false)
            run.session = session
            session.addListener(listenerFor(run))
            session.start(sessionParams(config))
            session.download(magnetFor(run.request), run.saveDir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            worker.schedule({ watch(run) }, WATCH_MILLIS, TimeUnit.MILLISECONDS)
        } catch (e: LinkageError) {
            // The native library didn't load: an ABI this APK leaves out (x86 emulators) or a device
            // missing something it links against.
            fail(run, TorrentFailure.UNSUPPORTED_DEVICE, e.javaClass.simpleName)
        } catch (e: IllegalArgumentException) {
            fail(run, TorrentFailure.ENGINE_ERROR, e.message)
        }
    }

    private fun listenerFor(run: RunningTorrent) = object : AlertListener {
        override fun types() = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.PIECE_FINISHED.swig(),
            AlertType.TORRENT_ERROR.swig(),
            AlertType.TORRENT_REMOVED.swig(),
            AlertType.FASTRESUME_REJECTED.swig(),
            AlertType.FILE_ERROR.swig(),
        )

        override fun alert(alert: Alert<*>) {
            if (run.stopped) return
            when (alert.type()) {
                AlertType.ADD_TORRENT -> {
                    // A re-added torrent is taken up by addBack, from the handle it's given.
                    if (run.readding) return
                    val handle = ownedHandle(run, alert as TorrentAlert<*>) ?: return
                    run.handle = handle
                    // A torrent libtorrent already had the file list for sends no METADATA_RECEIVED.
                    if (handle.isValid) onFileList(run, handle)
                }
                AlertType.METADATA_RECEIVED ->
                    ownedHandle(run, alert as TorrentAlert<*>)?.let { onFileList(run, it) }
                AlertType.PIECE_FINISHED -> if (run.acceptPieceAlerts) onPiece(run, alert as PieceFinishedAlert)
                AlertType.TORRENT_REMOVED -> if (run.pendingAdd != null) worker.execute { addBack(run) }
                AlertType.FASTRESUME_REJECTED, AlertType.FILE_ERROR ->
                    Log.w(WINDOW_TAG, "${alert.type()}: ${alert.message()}")
                AlertType.TORRENT_ERROR -> {
                    alert as TorrentErrorAlert
                    Log.w(WINDOW_TAG, "TORRENT_ERROR (readding=${run.readding}): ${alert.message()} file=${alert.filename()}")
                    fail(run, TorrentFailure.ENGINE_ERROR, alert.error().message())
                }
                else -> Unit
            }
            lock.withLock { changed.signalAll() }
        }
    }

    private fun onFileList(run: RunningTorrent, handle: TorrentHandle) {
        val info = handle.torrentFile()
        if (info == null || _status.value is TorrentStatus.Ready) return
        val files = info.files()
        // Stremio's rule for a stream that names no file: the largest one.
        val index = run.request.fileIndex ?: (0 until files.numFiles()).maxByOrNull { files.fileSize(it) } ?: 0
        val size = if (index < files.numFiles()) files.fileSize(index) else -1L
        val room = cache.room()
        val windowed = size > room && cache.roomForWindow()
        when {
            size < 0 -> fail(run, TorrentFailure.ENGINE_ERROR, "No file $index of ${files.numFiles()}")
            !cache.roomFor(size) && !windowed -> fail(run, TorrentFailure.NOT_ENOUGH_SPACE, "$size bytes")
            else -> {
                val priorities = Array(files.numFiles()) { Priority.IGNORE }
                priorities[index] = Priority.NORMAL
                handle.prioritizeFiles(priorities)
                lock.withLock {
                    if (current === run) {
                        run.pieceLength = info.pieceLength()
                        run.fileOffset = files.fileOffset(index)
                        run.fileSize = size
                        run.lastPiece = run.pieceAt(size - 1)
                        run.path = File(files.filePath(index, run.saveDir.absolutePath))
                        run.windowed = windowed
                        run.fileIndex = index
                        run.firstPiece = run.pieceAt(0)
                        run.numPieces = info.numPieces()
                        // PROTOTYPE (#686): pretend the room is only what a window needs, so the
                        // first re-add comes a few minutes in rather than twenty.
                        run.roomAtStart = minOf(room, config.windowNeedBytes)
                        if (windowed) {
                            Log.i(
                                WINDOW_TAG,
                                "Windowed: file ${mib(size)} MiB, room ${mib(room)} MiB, " +
                                    "pieces of ${info.pieceLength() / KIB} KiB, need ${mib(
                                        config.windowNeedBytes,
                                    )} MiB",
                            )
                        }
                        _status.value = TorrentStatus.Ready(size, peers = run.peersSeen)
                        changed.signalAll()
                    }
                }
            }
        }
    }

    /** Once a second: the peer count for the player, and the start-up time limit. */
    private fun watch(run: RunningTorrent) {
        if (run.stopped) return
        val torrent = run.handle?.takeIf { it.isValid }?.status()
        val peers = torrent?.numPeers() ?: 0
        // libtorrent's own average over the last few seconds, of the file's bytes only.
        val rate = torrent?.downloadPayloadRate()?.toLong()
        run.peersSeen = maxOf(run.peersSeen, peers)
        val keepWatching = when (val now = _status.value) {
            is TorrentStatus.Connecting ->
                if (SystemClock.elapsedRealtime() - run.startedAt > config.startTimeoutMillis) {
                    val reason =
                        if (run.peersSeen == 0) TorrentFailure.NOBODY_SHARING else TorrentFailure.START_TIMED_OUT
                    fail(run, reason, "${run.peersSeen} peers")
                    false
                } else {
                    if (now.peers != peers) _status.value = TorrentStatus.Connecting(peers)
                    true
                }
            is TorrentStatus.Ready -> {
                val next = now.copy(peers = peers, bytesPerSecond = rate)
                if (next != now) _status.value = next
                checkWindow(run)
                true
            }
            else -> false
        }
        if (keepWatching) worker.schedule({ watch(run) }, WATCH_MILLIS, TimeUnit.MILLISECONDS)
    }

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        val run = lock.withLock { current } ?: throw TorrentReadException("Torrent stopped")
        awaitUntil(run) { _status.value is TorrentStatus.Ready }
        if (position >= run.fileSize) return -1
        val handle = run.handle ?: throw TorrentReadException("Torrent stopped")
        val piece = run.pieceAt(position)
        if (run.windowed && piece < run.freedBefore && !run.hasClaimed(piece) && run.readPiece != piece) {
            Log.i(WINDOW_TAG, "Skip back into a freed part: piece $piece, freed before ${run.freedBefore}")
        }
        run.readPiece = piece
        raiseIfRunning(run, piece)
        awaitUntil(run) {
            // While the torrent is re-added, its handle answers for the old file; trust our own list.
            run.hasClaimed(piece) || (!run.windowed && handle.havePiece(piece))
        }
        return run.readFile(position, buffer, offset, length)
    }

    private fun raiseIfRunning(run: RunningTorrent, piece: Int) {
        if (run.readding) return
        val handle = run.handle?.takeIf { it.isValid } ?: return
        run.raise(handle, piece, config)
    }

    private fun onPiece(run: RunningTorrent, alert: PieceFinishedAlert) {
        val piece = alert.pieceIndex()
        synchronized(run.claimed) { run.claimed.set(piece) }
        if (run.awaitingFirstPiece) {
            run.awaitingFirstPiece = false
            val since = SystemClock.elapsedRealtime() - run.readdedAt
            Log.i(
                WINDOW_TAG,
                "Re-add ${run.readds}: first piece ($piece) $since ms after adding back, " +
                    "${since + run.readdedAt - run.readdStartedAt} ms after starting",
            )
        }
    }

    // PROTOTYPE (#686, ADR 0013) ------------------------------------------------------------------

    /** Once a second, on the worker: re-adds a windowed torrent whose file has outgrown the window. */
    private fun checkWindow(run: RunningTorrent) {
        if (!run.windowed || run.readding) return
        val pos = run.readPiece
        if (pos < 0) return
        val keepFrom = maxOf(run.firstPiece, pos - run.piecesIn(config.windowBackBytes))
        val (held, freeable) = synchronized(run.claimed) {
            run.claimed.cardinality() to run.claimed.get(0, keepFrom).cardinality()
        }
        val heldBytes = held.toLong() * run.pieceLength
        val freeableBytes = freeable.toLong() * run.pieceLength
        val threshold = run.roomAtStart - (config.windowAheadBytes + config.windowBackBytes) - config.windowSlackBytes
        if (SystemClock.elapsedRealtime() / 1000 % LOG_EVERY_SECONDS == 0L) logDisk(run, heldBytes, freeableBytes)
        if (heldBytes >= threshold && freeableBytes >= (config.windowAheadBytes + config.windowBackBytes) / 4) {
            readd(run, keepFrom)
        }
    }

    private fun logDisk(run: RunningTorrent, heldBytes: Long, freeableBytes: Long) {
        val onDisk = run.path?.let { runCatching { Os.stat(it.absolutePath).st_blocks * BLOCK }.getOrNull() }
        Log.i(
            WINDOW_TAG,
            "Disk: held ${mib(heldBytes)} MiB (freeable ${mib(freeableBytes)}), file on disk " +
                "${onDisk?.let(::mib)} MiB, free ${mib(cache.dir.usableSpace)} MiB, read piece ${run.readPiece}",
        )
    }

    /**
     * Copies the window into a fresh folder, swaps reads over to it, and removes the torrent. The
     * torrent is added back by [addBack] once libtorrent says it has gone: adding the same info
     * hash before then is refused as a duplicate.
     */
    private fun readd(run: RunningTorrent, keepFrom: Int) {
        val handle = run.handle?.takeIf { it.isValid } ?: return
        // torrentFile() points at the torrent's own copy, which goes when the torrent is removed;
        // adding back from it fails with "torrent has no metadata". Keep a copy of our own.
        val info = handle.torrentFile()?.let { TorrentInfo(torrent_info(it.swig())) } ?: return
        run.readdStartedAt = SystemClock.elapsedRealtime()
        run.readds++
        val total = info.totalSize()
        val keep = synchronized(run.claimed) { run.claimed.get(keepFrom, run.lastPiece + 1) }.let { tail ->
            BitSet().apply {
                var p = tail.nextSetBit(0)
                while (p >= 0) {
                    if (run.wholeInFile(keepFrom + p, total)) set(keepFrom + p)
                    p = tail.nextSetBit(p + 1)
                }
            }
        }
        val peers = handle.peerInfo().mapNotNull { endpointOf(it.ip()) }
        val oldDir = run.saveDir
        val dir = File(run.folder, "g${run.generation + 1}")
        val newPath = File(info.files().filePath(run.fileIndex, dir.absolutePath))
        val copied = try {
            run.copyPieces(keep, newPath)
        } catch (e: java.io.IOException) {
            Log.w(WINDOW_TAG, "Re-add ${run.readds}: copy failed", e)
            dir.deleteRecursively()
            return
        }
        val copiedAt = SystemClock.elapsedRealtime()
        lock.withLock {
            if (current !== run) return
            run.acceptPieceAlerts = false
            run.readding = true
            synchronized(run.claimed) {
                run.claimed.clear()
                run.claimed.or(keep)
            }
            run.path = newPath
            run.saveDir = dir
            run.generation++
            run.freedBefore = keepFrom
            run.resetDeadlines = true
            run.pendingAdd = PendingAdd(info, dir, oldDir, keep, peers)
        }
        Log.i(
            WINDOW_TAG,
            "Re-add ${run.readds}: kept pieces $keepFrom.. (${keep.cardinality()}), copied " +
                "${mib(copied)} MiB in ${copiedAt - run.readdStartedAt} ms, ${peers.size} peers saved",
        )
        run.session?.remove(handle)
    }

    private fun addBack(run: RunningTorrent) {
        try {
            addBackOrThrow(run)
        } catch (e: RuntimeException) {
            Log.w(WINDOW_TAG, "Re-add ${run.readds}: adding back threw", e)
            fail(run, TorrentFailure.ENGINE_ERROR, "Re-add threw: ${e.message}")
        }
    }

    private fun addBackOrThrow(run: RunningTorrent) {
        Log.i(WINDOW_TAG, "Re-add ${run.readds}: removed, adding back")
        val pending = run.pendingAdd ?: return
        run.pendingAdd = null
        if (run.stopped) return
        val removedAt = SystemClock.elapsedRealtime()
        pending.oldDir.deleteRecursively()
        val session = run.session ?: return
        val params = AddTorrentParams()
        params.torrentInfo(pending.info)
        params.savePath(pending.dir.absolutePath)
        params.flags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        params.peers(pending.peers)
        val have = bitfield(run.numPieces)
        var p = pending.have.nextSetBit(0)
        while (p >= 0) {
            have.set_bit(p)
            p = pending.have.nextSetBit(p + 1)
        }
        params.swig().set_have_pieces(have)
        if (run.request.trackers.isNotEmpty()) {
            params.swig().set_trackers(string_vector().apply { run.request.trackers.forEach { add(it) } })
        }
        val error = ErrorCode(error_code())
        val added = SessionHandle(session.swig()).addTorrent(params, error)
        if (error.isError || !added.isValid) {
            fail(run, TorrentFailure.ENGINE_ERROR, "Re-add: ${error.message()}")
            return
        }
        val handle = session.find(added.infoHash()) ?: added
        handle.prioritizeFiles(
            Array(pending.info.files().numFiles()) { if (it == run.fileIndex) Priority.NORMAL else Priority.IGNORE },
        )
        handle.prioritizePieces(run.windowPriorities(maxOf(run.readPiece, run.firstPiece), config))
        run.handle = handle
        run.readdedAt = SystemClock.elapsedRealtime()
        run.awaitingFirstPiece = true
        run.acceptPieceAlerts = true
        run.readding = false
        lock.withLock { changed.signalAll() }
        Log.i(
            WINDOW_TAG,
            "Re-add ${run.readds}: removed after ${removedAt - run.readdStartedAt} ms, added back " +
                "after ${run.readdedAt - run.readdStartedAt} ms",
        )
        worker.schedule({
            val peers = run.handle?.takeIf { it.isValid }?.status()?.numPeers()
            Log.i(WINDOW_TAG, "Re-add ${run.readds}: $peers peers 5 s after adding back")
        }, PEERS_AFTER_MILLIS, TimeUnit.MILLISECONDS)
    }

    /**
     * Blocks until [done], failing if the torrent fails or stops meanwhile. [done] is asked outside
     * the lock, so the alert thread is never held up behind a call into the library; the timed wait
     * covers a change that lands between the two.
     */
    private fun awaitUntil(run: RunningTorrent, done: () -> Boolean) {
        while (!done()) {
            lock.withLock {
                checkStillRunning(run)
                try {
                    changed.await(POLL_MILLIS, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    throw InterruptedIOException("Interrupted waiting for the torrent").apply { initCause(e) }
                }
            }
        }
        lock.withLock { checkStillRunning(run) }
    }

    private fun checkStillRunning(run: RunningTorrent) {
        val now = _status.value
        if (now is TorrentStatus.Failed) throw TorrentReadException("Torrent failed: ${now.reason}")
        if (current !== run || run.stopped) throw TorrentReadException("Torrent stopped")
    }

    override fun stop() {
        val run = lock.withLock {
            val run = current ?: return
            Log.i(TAG, "Torrent stopping")
            current = null
            run.stopped = true
            _status.value = TorrentStatus.Idle
            changed.signalAll()
            run
        }
        worker.execute { run.tearDown() }
    }

    private fun fail(run: RunningTorrent, reason: TorrentFailure, detail: String?) {
        lock.withLock {
            if (current !== run || _status.value is TorrentStatus.Failed) return
            _status.value = TorrentStatus.Failed(reason, detail)
            changed.signalAll()
        }
        Log.w(TAG, "Torrent failed: $reason ($detail)")
        run.stopped = true
        worker.execute { run.tearDown() }
    }

    companion object {
        /** jlibtorrent's native library is built for Android 8.0 (API 26) and up (ADR 0012). */
        const val MIN_SDK = 26
        private const val TAG = "TorrentEngine"
        private const val WINDOW_TAG = "TorrentWindow"
        private const val KIB = 1024
        private const val BLOCK = 512L
        private const val LOG_EVERY_SECONDS = 10L
        private const val PEERS_AFTER_MILLIS = 5_000L

        private fun mib(bytes: Long) = bytes / (1024 * 1024)

        /** A peer's "address:port", with IPv6 in brackets, as an endpoint to hand back to libtorrent. */
        private fun endpointOf(text: String): TcpEndpoint? {
            val colon = text.lastIndexOf(':')
            if (colon <= 0) return null
            val port = text.substring(colon + 1).toIntOrNull() ?: return null
            return runCatching { TcpEndpoint(text.substring(0, colon).trim('[', ']'), port) }.getOrNull()
        }
        private const val WATCH_MILLIS = 1_000L
        private const val POLL_MILLIS = 250L
    }
}

/**
 * The torrent an alert is about, as a handle that outlives the alert. An alert's own `handle()`
 * points into the alert, which libtorrent frees once it has been handled, so keeping it crashed the
 * Stick in native code a second later, when the per-second watch asked whether it was still valid. The session's
 * `find` returns a copy that stays valid until the torrent is removed.
 */
private fun ownedHandle(run: RunningTorrent, alert: TorrentAlert<*>): TorrentHandle? =
    run.session?.find(alert.handle().infoHash())?.takeIf { it.isValid }
