/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import android.os.Build
import android.os.SystemClock
import android.util.Log
import app.opentv.torrentlib.Engine
import app.opentv.torrentlib.Status
import app.opentv.torrentlib.Torrentlib
import app.opentv.torrentlib.Window
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * [TorrentEngine] on anacrolix/torrent, through the library in `torrentlib/` (ADR 0014). A film that fits
 * is kept whole. Of a bigger one, only a window around the viewer is, and the rest is deleted.
 *
 * The Go side makes a client for each torrent and closes it with it. Calls that can block run on one
 * background thread, in order, so [start] and [stop] return at once and a start always follows the
 * previous stop's clean-up. [read] runs on the caller's thread, in short calls: a thread inside Go can't
 * be interrupted.
 */
@Suppress("TooManyFunctions") // Each is one step of a torrent's life, and all share the one lock.
class AnacrolixEngine(
    private val cache: TorrentCache,
    private val config: TorrentEngineConfig = TorrentEngineConfig(),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : TorrentEngine,
    MeasuredTorrentEngine {
    /** One torrent, from start to stop. */
    private class Run(val request: TorrentRequest) {
        val startedAt = SystemClock.elapsedRealtime()

        @Volatile var stopped = false

        @Volatile var peersSeen = 0

        /** Whether the whole film is kept; null until the file list is in and that's decided. Worker only. */
        var keptWhole: Boolean? = null

        /** Ready for reads; set under the lock. */
        var engine: Engine? = null
    }

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "TorrentEngine").apply { isDaemon = true }
    }

    private val _status = MutableStateFlow<TorrentStatus>(TorrentStatus.Idle)
    override val status: StateFlow<TorrentStatus> = _status

    // Guarded by [lock].
    private var current: Run? = null

    /** Made on first use, as loading the library can fail, and kept: it holds nothing between torrents. */
    private val engine by lazy { Engine() }

    override fun start(request: TorrentRequest) {
        stop()
        val run = Run(request)
        Log.i(TAG, "Torrent starting, file ${request.fileIndex ?: "largest"}")
        lock.withLock {
            current = run
            _status.value = TorrentStatus.Connecting()
        }
        if (sdkInt < MIN_SDK) {
            fail(run, TorrentFailure.UNSUPPORTED_DEVICE, "API $sdkInt")
        } else {
            worker.execute { guarded(run) { begin(run) } }
        }
    }

    private fun begin(run: Run) {
        val request = run.request
        engine.start(
            cache.folderFor(request.infoHash).absolutePath,
            request.infoHash,
            request.fileIndex?.toLong() ?: Torrentlib.LargestFile,
            request.trackers.joinToString("\n"),
            config.connectionsLimit.toLong(),
        )
        watchAgain(run)
    }

    /** Runs a step on the worker, unless the torrent has stopped, and fails the torrent if the step does. */
    private fun guarded(run: Run, step: () -> Unit) {
        if (run.stopped) return
        try {
            step()
        } catch (e: LinkageError) {
            // The native library didn't load: an ABI this APK leaves out, such as an x86 emulator's.
            fail(run, TorrentFailure.UNSUPPORTED_DEVICE, e.javaClass.simpleName)
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            // gomobile throws a plain Exception for a Go error.
            fail(run, TorrentFailure.ENGINE_ERROR, e.message)
        }
    }

    private fun watchAgain(run: Run) {
        worker.schedule({ guarded(run) { watch(run) } }, WATCH_MILLIS, TimeUnit.MILLISECONDS)
    }

    /** Follows the Go side's status, with the start-up time limit. */
    private fun watch(run: Run) {
        val now = engine.status()
        val peers = now.peers.toInt()
        run.peersSeen = maxOf(run.peersSeen, peers)
        when (now.state) {
            Torrentlib.StateConnecting -> connecting(run, peers)
            Torrentlib.StateFound -> found(run, now)
            Torrentlib.StatePlaying -> publish(
                run,
                TorrentStatus.Ready(
                    now.fileSize,
                    peers,
                    now.bytesPerSecond.takeIf { it >= 0 },
                    fetchingAgain = now.fetchingAgain,
                ),
            )
            Torrentlib.StateFailed ->
                if (now.failure == Torrentlib.FailureDiskFull) {
                    noRoom(run, now)
                } else {
                    fail(run, TorrentFailure.ENGINE_ERROR, now.detail)
                }
        }
        if (!run.stopped) watchAgain(run)
    }

    private fun connecting(run: Run, peers: Int) {
        if (SystemClock.elapsedRealtime() - run.startedAt > config.startTimeoutMillis) {
            val reason =
                if (run.peersSeen == 0) TorrentFailure.NOBODY_SHARING else TorrentFailure.START_TIMED_OUT
            fail(run, reason, "${run.peersSeen} peers")
        } else {
            publish(run, TorrentStatus.Connecting(peers))
        }
    }

    /** The file list is in. Whether it fits is decided here, once: the room shrinks as pieces arrive. */
    private fun found(run: Run, now: Status) {
        val space = cache.space()
        if (!space.plays(now.fileSize, now.pieceLength)) {
            noRoom(run, now)
            return
        }
        val whole = space.fits(now.fileSize)
        run.keptWhole = whole
        val window = config.window
        engine.play(
            Window().apply {
                keepWhole = whole
                aheadBytes = window.aheadBytes
                behindBytes = window.behindBytes
                urgentBytes = window.urgentBytes
                endBytes = window.endBytes(now.pieceLength)
                limitBytes = window.space(now.pieceLength)
                partialIdleMillis = window.partialIdleMillis
            },
        )
        lock.withLock { run.engine = engine }
        publish(run, TorrentStatus.Ready(now.fileSize, now.peers.toInt()))
    }

    /** There's too little space to start the film, or, once it's playing, the box has filled up. */
    private fun noRoom(run: Run, now: Status) {
        val space = cache.space()
        val needed = run.keptWhole
            ?.let { space.freeNeededToPlay(now.fileSize, now.pieceLength, it) }
            ?: space.freeNeeded(now.fileSize, now.pieceLength)
        fail(run, TorrentFailure.NOT_ENOUGH_SPACE, needsSpaceDetail(needed))
    }

    private fun publish(run: Run, next: TorrentStatus) = lock.withLock {
        if (current === run && _status.value !is TorrentStatus.Failed) {
            _status.value = next
            changed.signalAll()
        }
    }

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        val run = lock.withLock { current } ?: throw TorrentReadException("Torrent stopped")
        val (engine, size) = awaitReady(run)
        if (position >= size) return -1
        while (true) {
            val bytes = try {
                engine.read(position, length.toLong(), READ_MILLIS)
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // gomobile throws a plain Exception for a Go error, whose words are never a name or path.
                lock.withLock { checkStillRunning(run) }
                throw TorrentReadException("Torrent read failed: ${e.message}").apply { initCause(e) }
            }
            // The Go side reads whichever torrent is running, so one started meanwhile answers for its own.
            lock.withLock { checkStillRunning(run) }
            if (bytes != null && bytes.isNotEmpty()) {
                bytes.copyInto(buffer, offset)
                return bytes.size
            }
            if (Thread.interrupted()) throw InterruptedIOException("Interrupted waiting for the torrent")
        }
    }

    /** Blocks until reads can begin. */
    private fun awaitReady(run: Run): Pair<Engine, Long> = lock.withLock {
        var ready = readyOrNull(run)
        while (ready == null) {
            try {
                changed.await()
            } catch (e: InterruptedException) {
                throw InterruptedIOException("Interrupted waiting for the torrent").apply { initCause(e) }
            }
            ready = readyOrNull(run)
        }
        ready
    }

    private fun readyOrNull(run: Run): Pair<Engine, Long>? {
        checkStillRunning(run)
        val size = (_status.value as? TorrentStatus.Ready)?.fileSize
        return run.engine?.let { engine -> size?.let { engine to it } }
    }

    private fun checkStillRunning(run: Run) {
        val now = _status.value
        if (current !== run) throw TorrentReadException("Torrent stopped")
        if (now is TorrentStatus.Failed) throw TorrentReadException("Torrent failed: ${now.reason}")
    }

    override fun stop() {
        lock.withLock {
            val run = current ?: return
            Log.i(TAG, "Torrent stopping")
            current = null
            run.stopped = true
            _status.value = TorrentStatus.Idle
            changed.signalAll()
            tearDown(run)
        }
    }

    private fun fail(run: Run, reason: TorrentFailure, detail: String?) {
        lock.withLock {
            if (current !== run || _status.value is TorrentStatus.Failed) return
            run.stopped = true
            _status.value = TorrentStatus.Failed(reason, detail)
            changed.signalAll()
            tearDown(run)
        }
        Log.w(TAG, "Torrent failed: $reason")
    }

    /** Queued under the lock, so it's always ahead of the next torrent's start. */
    private fun tearDown(run: Run) {
        worker.execute {
            try {
                if (sdkInt >= MIN_SDK) engine.stop()
            } catch (e: LinkageError) {
                Log.w(TAG, "No torrent library to stop: ${e.javaClass.simpleName}")
            }
            cache.folderFor(run.request.infoHash).deleteRecursively()
        }
    }

    override fun readings(): String {
        lock.withLock { current?.engine } ?: return ""
        val now = engine.readings()
        return "held ${now.heldBytes / MIB} MiB, deleted ${now.deleted}, fetched again ${now.refetched}, " +
            "Go heap ${now.goHeapBytes / MIB} MiB"
    }

    companion object {
        /** As for the engine before it (ADR 0012). */
        const val MIN_SDK = 26
        private const val TAG = "TorrentEngine"
        private const val MIB = 1024L * 1024
        private const val WATCH_MILLIS = 500L
        private const val READ_MILLIS = 250L
    }
}
