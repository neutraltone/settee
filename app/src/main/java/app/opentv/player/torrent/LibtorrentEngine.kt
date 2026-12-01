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
import com.frostwire.jlibtorrent.AddTorrentParams
import com.frostwire.jlibtorrent.AlertListener
import com.frostwire.jlibtorrent.ErrorCode
import com.frostwire.jlibtorrent.Priority
import com.frostwire.jlibtorrent.SessionHandle
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.TcpEndpoint
import com.frostwire.jlibtorrent.TorrentFlags
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.TorrentInfo
import com.frostwire.jlibtorrent.alerts.Alert
import com.frostwire.jlibtorrent.alerts.AlertType
import com.frostwire.jlibtorrent.alerts.PieceFinishedAlert
import com.frostwire.jlibtorrent.alerts.TorrentAlert
import com.frostwire.jlibtorrent.alerts.TorrentErrorAlert
import com.frostwire.jlibtorrent.swig.error_code
import com.frostwire.jlibtorrent.swig.string_vector
import com.frostwire.jlibtorrent.swig.torrent_info
import java.io.File
import java.io.InterruptedIOException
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
            val session = SessionManager(false)
            run.session = session
            val leg = Leg(0, session, File(run.folder, "g0").apply { mkdirs() })
            run.legs.add(leg)
            session.addListener(listenerFor(run, session))
            session.start(sessionParams(config))
            session.download(magnetFor(run.request), leg.dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            worker.schedule({ watch(run) }, WATCH_MILLIS, TimeUnit.MILLISECONDS)
        } catch (e: LinkageError) {
            // The native library didn't load: an ABI this APK leaves out (x86 emulators) or a device
            // missing something it links against.
            fail(run, TorrentFailure.UNSUPPORTED_DEVICE, e.javaClass.simpleName)
        } catch (e: IllegalArgumentException) {
            fail(run, TorrentFailure.ENGINE_ERROR, e.message)
        }
    }

    private fun listenerFor(run: RunningTorrent, session: SessionManager) = object : AlertListener {
        override fun types() = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.PIECE_FINISHED.swig(),
            AlertType.TORRENT_ERROR.swig(),
            AlertType.FILE_ERROR.swig(),
        )

        override fun alert(alert: Alert<*>) {
            if (run.stopped) return
            // Both copies have the same info hash; which one an alert is about is told by its session.
            val leg = run.legs.lastOrNull { it.session === session }
            when (alert.type()) {
                AlertType.ADD_TORRENT -> {
                    // Later copies are added by startLeg, which keeps the handle it's given.
                    if (leg == null || leg.number > 0) return
                    val handle = ownedHandle(session, alert as TorrentAlert<*>) ?: return
                    run.handle = handle
                    leg.handle = handle
                    // A torrent libtorrent already had the file list for sends no METADATA_RECEIVED.
                    if (handle.isValid) onFileList(run, handle)
                }
                AlertType.METADATA_RECEIVED ->
                    if (leg?.number == 0) ownedHandle(session, alert as TorrentAlert<*>)?.let { onFileList(run, it) }
                AlertType.PIECE_FINISHED -> if (leg != null) onPiece(run, leg, alert as PieceFinishedAlert)
                AlertType.FILE_ERROR -> Log.w(WINDOW_TAG, "FILE_ERROR (leg ${leg?.number}): ${alert.message()}")
                AlertType.TORRENT_ERROR -> {
                    alert as TorrentErrorAlert
                    Log.w(WINDOW_TAG, "TORRENT_ERROR (leg ${leg?.number}): ${alert.message()} file=${alert.filename()}")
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
                        run.windowed = windowed
                        run.fileIndex = index
                        run.firstPiece = run.pieceAt(0)
                        run.numPieces = info.numPieces()
                        val leg = run.legs.first()
                        leg.path = File(files.filePath(index, leg.dir.absolutePath))
                        leg.from = run.firstPiece
                        leg.until = run.lastPiece + 1
                        leg.addedAt = run.startedAt
                        leg.firstPieceLogged = true
                        if (windowed) {
                            // Made now, so its DHT has warmed up by the first switch.
                            worker.execute { startSessionB(run) }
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
        val statuses = run.legs.mapNotNull { it.handle?.takeIf { h -> h.isValid }?.status() }
        val reading = run.legs.takeIf { it.isNotEmpty() && run.readPiece >= 0 }?.let { run.legFor(run.readPiece) }
        val peers = (reading?.handle?.takeIf { it.isValid }?.status() ?: statuses.firstOrNull())?.numPeers() ?: 0
        // libtorrent's own average over the last few seconds, of the file's bytes only, both copies.
        val rate = statuses.takeIf { it.isNotEmpty() }?.sumOf { it.downloadPayloadRate().toLong() }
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
        val piece = run.pieceAt(position)
        var leg = run.legFor(piece)
        if (run.windowed && piece < leg.from && run.readPiece != piece) {
            // A skip back before every copy alive: the oldest fetches it again.
            Log.i(WINDOW_TAG, "Skip back before the copies: piece $piece, leg ${leg.number} from ${leg.from}")
            leg.from = piece
            run.legsChanged = true
        }
        if (run.readPiece >= 0 && run.legFor(run.readPiece) !== leg && piece == leg.from) {
            Log.i(WINDOW_TAG, "Leap ${leg.number}: reading from it at piece $piece, had it: ${leg.has(piece)}")
        }
        if (leg.paused && !leg.has(piece)) resumeLeg(run, leg, piece)
        run.readPiece = piece
        if (!run.stopped) run.raise(piece, config)
        val waitFrom = SystemClock.elapsedRealtime()
        awaitUntil(run) {
            leg = run.legFor(piece)
            leg.has(piece) || (!run.windowed && leg.handle?.havePiece(piece) == true)
        }
        val waited = SystemClock.elapsedRealtime() - waitFrom
        // Logged windowed or not, so a film that fits is measured the same way (#701).
        if (waited >= WAIT_WORTH_LOGGING_MILLIS) {
            Log.i(WINDOW_TAG, "Read waited $waited ms for piece $piece (leg ${leg.number})")
        }
        val path = leg.path ?: throw TorrentReadException("Torrent stopped")
        return run.readFile(path, position, buffer, offset, length)
    }

    private fun onPiece(run: RunningTorrent, leg: Leg, alert: PieceFinishedAlert) {
        val piece = alert.pieceIndex()
        synchronized(leg.claimed) { leg.claimed.set(piece) }
        if (!leg.firstPieceLogged) {
            leg.firstPieceLogged = true
            val ahead = leg.from - run.readPiece
            Log.i(
                WINDOW_TAG,
                "Leap ${leg.number}: first piece ($piece) ${SystemClock.elapsedRealtime() - leg.addedAt} ms " +
                    "after adding, read piece ${run.readPiece}, $ahead pieces before the switch",
            )
        }
    }

    // PROTOTYPE (#686) ----------------------------------------------------------------------------

    private fun startSessionB(run: RunningTorrent) {
        if (run.stopped || run.sessionB != null) return
        val session = SessionManager(false)
        session.addListener(listenerFor(run, session))
        session.start(sessionParams(config, listen = "0.0.0.0:0,[::]:0"))
        run.sessionB = session
        Log.i(WINDOW_TAG, "Second session started")
    }

    /** Once a second, on the worker: deletes copies playback has left, and starts the next one. */
    private fun checkWindow(run: RunningTorrent) {
        if (!run.windowed) return
        val pos = run.readPiece
        if (pos < 0 || run.legs.isEmpty()) return
        val current = run.legFor(pos)
        val back = run.piecesIn(config.windowBackBytes)
        run.legs.filter { it !== current && it.until <= pos - back }.forEach { removeLeg(run, it) }
        run.legs.filter { it !== run.legs.last() && !it.paused && holdsTheRest(it, pos) }.forEach {
            handOver(run, it, run.legs.last())
        }
        if (SystemClock.elapsedRealtime() / 1000 % LOG_EVERY_SECONDS == 0L) logDisk(run)
        val stepped = (pos - current.from).toLong() * run.pieceLength >= LEAP_STEP_BYTES
        if (current === run.legs.last() && current.until > run.lastPiece && stepped) {
            val other = if (current.session === run.session) run.sessionB else run.session
            if (other != null && run.legs.none { it.session === other }) {
                startLeg(run, current, other, pos + run.piecesIn(config.windowAheadBytes))
            }
        }
    }

    private fun logDisk(run: RunningTorrent) {
        val legs = run.legs.joinToString { leg ->
            val onDisk = leg.path?.let { runCatching { Os.stat(it.absolutePath).st_blocks * BLOCK }.getOrNull() }
            val peers = leg.handle?.takeIf { it.isValid }?.status()?.numPeers()
            "leg ${leg.number} [${leg.from}..${leg.until}) held ${mib(leg.held().toLong() * run.pieceLength)} MiB " +
                "on disk ${onDisk?.let(::mib)} MiB peers $peers"
        }
        Log.i(WINDOW_TAG, "Disk: $legs; free ${mib(cache.dir.usableSpace)} MiB, read piece ${run.readPiece}")
    }

    /**
     * Starts the next copy in [session], fetching from [switchAt] on, while [current] keeps playing
     * and fetches only up to it. Nothing is copied: the new copy starts empty, with [current]'s peers.
     */
    private fun startLeg(run: RunningTorrent, current: Leg, session: SessionManager, switchAt: Int) {
        if (switchAt > run.lastPiece) return
        val handle = current.handle?.takeIf { it.isValid } ?: return
        // torrentFile() points at the torrent's own copy; keep one of ours.
        val info = handle.torrentFile()?.let { TorrentInfo(torrent_info(it.swig())) } ?: return
        val peers = handle.peerInfo().mapNotNull { endpointOf(it.ip()) }
        val leg = Leg(current.number + 1, session, File(run.folder, "g${current.number + 1}"))
        leg.from = switchAt
        leg.until = run.lastPiece + 1
        leg.path = File(info.files().filePath(run.fileIndex, leg.dir.absolutePath))
        leg.addedAt = SystemClock.elapsedRealtime()
        val params = AddTorrentParams()
        params.torrentInfo(info)
        params.savePath(leg.dir.absolutePath)
        params.flags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        params.peers(peers)
        params.filePriorities(
            Array(info.files().numFiles()) { if (it == run.fileIndex) Priority.NORMAL else Priority.IGNORE },
        )
        params.piecePriorities(run.windowPriorities(leg, run.readPiece, config))
        if (run.request.trackers.isNotEmpty()) {
            params.swig().set_trackers(string_vector().apply { run.request.trackers.forEach { add(it) } })
        }
        if (lock.withLock { this.current !== run } || run.stopped) return
        run.leaps++
        // The new copy is in the list before it's added, so its first alerts find it.
        current.until = switchAt
        run.legs.add(leg)
        val error = ErrorCode(error_code())
        val added = SessionHandle(session.swig()).addTorrent(params, error)
        if (error.isError || !added.isValid) {
            fail(run, TorrentFailure.ENGINE_ERROR, "Leap: ${error.message()}")
            return
        }
        leg.handle = session.find(added.infoHash()) ?: added
        run.legsChanged = true
        Log.i(
            WINDOW_TAG,
            "Leap ${leg.number}: switch at piece $switchAt, read piece ${run.readPiece}, " +
                "${peers.size} peers handed over, added in ${SystemClock.elapsedRealtime() - leg.addedAt} ms",
        )
        worker.schedule({
            val now = leg.handle?.takeIf { it.isValid }?.status()?.numPeers()
            Log.i(WINDOW_TAG, "Leap ${leg.number}: $now peers 5 s after adding")
        }, PEERS_AFTER_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** Whether [leg] has every piece of its stretch from the play position to the switch. */
    private fun holdsTheRest(leg: Leg, pos: Int): Boolean {
        val from = maxOf(pos, leg.from)
        if (from >= leg.until) return true
        return synchronized(leg.claimed) { leg.claimed.get(from, leg.until).cardinality() == leg.until - from }
    }

    /**
     * Pauses [old], which has all it needs (reads come straight from its file), and gives its
     * peers to [next]. Left running, it kept them, and peers that refuse a second connection from
     * the same address left [next] with a handful; once [old] was deleted, [next] took minutes to
     * find them again, because libtorrent waits longer before each retry and the trackers aren't
     * asked again for half an hour.
     */
    private fun handOver(run: RunningTorrent, old: Leg, next: Leg) {
        val oldHandle = old.handle?.takeIf { it.isValid } ?: return
        val nextHandle = next.handle?.takeIf { it.isValid } ?: return
        val peers = oldHandle.peerInfo().mapNotNull { endpointOf(it.ip()) }
        oldHandle.unsetFlags(TorrentFlags.AUTO_MANAGED)
        oldHandle.pause()
        old.paused = true
        peers.forEach { runCatching { nextHandle.swig().connect_peer(it.swig()) } }
        nextHandle.forceReannounce()
        nextHandle.forceDHTAnnounce()
        val before = nextHandle.status().numPeers()
        Log.i(
            WINDOW_TAG,
            "Leg ${old.number} paused at read piece ${run.readPiece}, ${peers.size} peers handed to leg " +
                "${next.number} (had $before)",
        )
        worker.schedule({
            val now = next.handle?.takeIf { it.isValid }?.status()?.numPeers()
            Log.i(WINDOW_TAG, "Leg ${next.number}: $now peers 10 s after the handover")
        }, HANDOVER_CHECK_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** A skip back to a piece a paused copy doesn't have: it fetches again. */
    private fun resumeLeg(run: RunningTorrent, leg: Leg, piece: Int) {
        val handle = leg.handle?.takeIf { it.isValid } ?: return
        leg.paused = false
        handle.resume()
        run.legsChanged = true
        Log.i(WINDOW_TAG, "Leg ${leg.number} resumed for piece $piece")
    }

    private fun removeLeg(run: RunningTorrent, leg: Leg) {
        run.legs.remove(leg)
        runCatching { leg.handle?.takeIf { it.isValid }?.let { leg.session.remove(it, SessionHandle.DELETE_FILES) } }
        leg.handle = null
        worker.schedule({ leg.dir.deleteRecursively() }, PEERS_AFTER_MILLIS, TimeUnit.MILLISECONDS)
        Log.i(WINDOW_TAG, "Leg ${leg.number} removed, read piece ${run.readPiece}")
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
        private const val WAIT_WORTH_LOGGING_MILLIS = 500L
        private const val HANDOVER_CHECK_MILLIS = 10_000L

        /** How far playback goes into a copy before the next one starts. */
        private const val LEAP_STEP_BYTES = 320L * 1024 * 1024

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
private fun ownedHandle(session: SessionManager, alert: TorrentAlert<*>): TorrentHandle? =
    session.find(alert.handle().infoHash())?.takeIf { it.isValid }
