/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import android.os.Build
import android.os.SystemClock
import android.util.Log
import app.opentv.spike.Config
import app.opentv.spike.Engine
import app.opentv.spike.Spike
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * PROTOTYPE (#701), never merged: [TorrentEngine] on anacrolix/torrent, through the gomobile library
 * built from tools/anacrolix-spike. It holds a window of the file and deletes the pieces already
 * played, so a file bigger than the room plays without a second copy.
 *
 * The Go side does the work and logs to logcat as `GoLog` ("TorrentSpike: …": evictions, refetches
 * and a Disk line every 10 s). This side polls its status into [status] and logs each read that
 * waited, in the #686 engine's words, so one script reads both runs.
 */
class AnacrolixEngine(
    private val cache: TorrentCache,
    private val config: TorrentEngineConfig = TorrentEngineConfig(),
    private val readaheadOnly: Boolean = false,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) : TorrentEngine {
    private val worker: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "AnacrolixEngine").apply { isDaemon = true }
    }

    private val _status = MutableStateFlow<TorrentStatus>(TorrentStatus.Idle)
    override val status: StateFlow<TorrentStatus> = _status

    // Each start gets a number; polls and reads from an older one stop when it changes.
    private val generation = AtomicInteger()

    // Made on first use, on the worker: loading libgojni.so can fail on an ABI the APK leaves out.
    private var engine: Engine? = null

    override fun start(request: TorrentRequest) {
        stop()
        val gen = generation.incrementAndGet()
        Log.i(
            TAG,
            "Torrent starting (anacrolix${if (readaheadOnly) ", readahead only" else ""}), file ${request.fileIndex ?: "largest"}",
        )
        _status.value = TorrentStatus.Connecting()
        if (sdkInt < MIN_SDK) {
            fail(gen, TorrentFailure.UNSUPPORTED_DEVICE, "API $sdkInt")
            return
        }
        worker.execute {
            if (generation.get() != gen) return@execute
            try {
                val e = engine ?: newEngine().also { engine = it }
                e.start(
                    request.infoHash,
                    (request.fileIndex ?: LARGEST_FILE).toLong(),
                    request.trackers.joinToString("\n"),
                    cache.room(),
                )
                worker.schedule({ poll(gen) }, POLL_MILLIS, TimeUnit.MILLISECONDS)
            } catch (e: LinkageError) {
                Log.w(TAG, "Loading the Go library failed", e)
                fail(gen, TorrentFailure.UNSUPPORTED_DEVICE, e.javaClass.simpleName)
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // gomobile throws a plain Exception for a Go error.
                fail(gen, TorrentFailure.ENGINE_ERROR, e.message)
            }
        }
    }

    private fun newEngine(): Engine = Spike.newEngine(
        Config().apply {
            dir = cache.dir.absolutePath
            aheadBytes = config.windowAheadBytes
            behindBytes = config.windowBackBytes
            urgentBytes = URGENT_BYTES
            maxConns = config.connectionsLimit.toLong()
            readaheadOnly = this@AnacrolixEngine.readaheadOnly
        },
    )

    /** Every 500 ms on the worker, until the torrent stops or fails. */
    private fun poll(gen: Int) {
        if (generation.get() != gen) return
        val s = engine?.status() ?: return
        val next = when (s.state) {
            Spike.StateConnecting -> TorrentStatus.Connecting(s.peers.toInt())
            Spike.StateReady -> TorrentStatus.Ready(s.fileSize, s.peers.toInt(), s.bytesPerSecond.takeIf { it >= 0 })
            Spike.StateFailed -> {
                val reason = TorrentFailure.entries.firstOrNull { it.name == s.failure } ?: TorrentFailure.ENGINE_ERROR
                TorrentStatus.Failed(reason, s.detail.ifEmpty { null })
            }
            else -> return // Idle: stopped meanwhile.
        }
        if (generation.get() != gen) return
        if (_status.value != next) _status.value = next
        if (next is TorrentStatus.Failed) {
            Log.w(TAG, "Torrent failed: ${next.reason} (${next.detail})")
        } else {
            worker.schedule({ poll(gen) }, POLL_MILLIS, TimeUnit.MILLISECONDS)
        }
    }

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        val gen = generation.get()
        val ready = awaitReady(gen)
        if (position >= ready.fileSize) return -1
        val e = engine ?: throw TorrentReadException("Torrent stopped")
        val waitFrom = SystemClock.elapsedRealtime()
        while (true) {
            val bytes = try {
                e.read(position, length.toLong(), READ_TIMEOUT_MILLIS)
            } catch (@Suppress("TooGenericExceptionCaught") ex: Exception) {
                checkStillRunning(gen)
                throw TorrentReadException("Torrent read failed: ${ex.message}")
            }
            if (bytes != null && bytes.isNotEmpty()) {
                val waited = SystemClock.elapsedRealtime() - waitFrom
                if (waited >= WAIT_WORTH_LOGGING_MILLIS) {
                    Log.i(TAG, "Read waited $waited ms at ${position / MIB} MiB")
                }
                bytes.copyInto(buffer, offset)
                return bytes.size
            }
            // Nothing in time: let an interrupt or a stop through, then ask again.
            if (Thread.interrupted()) throw InterruptedIOException("Interrupted waiting for the torrent")
            checkStillRunning(gen)
        }
    }

    private fun awaitReady(gen: Int): TorrentStatus.Ready {
        while (true) {
            checkStillRunning(gen)
            (_status.value as? TorrentStatus.Ready)?.let { return it }
            try {
                Thread.sleep(POLL_MILLIS)
            } catch (e: InterruptedException) {
                throw InterruptedIOException("Interrupted waiting for the torrent").apply { initCause(e) }
            }
        }
    }

    private fun checkStillRunning(gen: Int) {
        val now = _status.value
        if (now is TorrentStatus.Failed) throw TorrentReadException("Torrent failed: ${now.reason}")
        if (generation.get() != gen || now is TorrentStatus.Idle) throw TorrentReadException("Torrent stopped")
    }

    override fun stop() {
        if (_status.value is TorrentStatus.Idle) return
        Log.i(TAG, "Torrent stopping")
        generation.incrementAndGet()
        _status.value = TorrentStatus.Idle
        worker.execute {
            engine?.stop()
            cache.clearLeftovers()
        }
    }

    private fun fail(gen: Int, reason: TorrentFailure, detail: String?) {
        if (generation.get() != gen) return
        _status.value = TorrentStatus.Failed(reason, detail)
        Log.w(TAG, "Torrent failed: $reason ($detail)")
        worker.execute { engine?.stop() }
    }

    companion object {
        /** For parity with [LibtorrentEngine]; gomobile itself could go lower. */
        const val MIN_SDK = 26
        private const val TAG = "TorrentSpike"
        private const val MIB = 1024L * 1024
        private const val LARGEST_FILE = -1
        private const val POLL_MILLIS = 500L
        private const val READ_TIMEOUT_MILLIS = 250L
        private const val WAIT_WORTH_LOGGING_MILLIS = 500L

        /** The reader's own readahead, fetched before the rest of the window. */
        private const val URGENT_BYTES = 16L * MIB
    }
}
