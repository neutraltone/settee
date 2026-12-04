/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import android.os.SystemClock
import android.util.Log
import app.opentv.BuildConfig
import app.opentv.core.JourneyTimer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The app's engine. In a test build (`.pr`) it logs its readings too, for tuning the provisional limits on the
 * Stick (docs/PERFORMANCE.md, "Torrent engine"); [logged] is false in a release or debug build.
 */
fun torrentEngineFor(cache: TorrentCache, logged: Boolean = BuildConfig.TORRENT_READINGS): TorrentEngine =
    if (logged) TorrentReadingsLog(AnacrolixEngine(cache)) else AnacrolixEngine(cache)

/**
 * In a test build, logs how long each torrent took from being asked for to its first picture, and how much
 * of that was waiting for the torrent (#712). Null in any other build.
 */
fun torrentStartLog(logged: Boolean = BuildConfig.TORRENT_READINGS): ((JourneyTimer.FinishedJourney) -> Unit)? =
    if (logged) ::logStart else null

private fun logStart(start: JourneyTimer.FinishedJourney) {
    val waited = start.torrentMillis ?: return
    Log.i(TAG, "First picture after ${start.totalMillis} ms, $waited ms of it waiting for the torrent")
}

/**
 * Logs each read of [engine] that waited half a second or more, and every 10 seconds the total waited, peers,
 * speed and the engine's own readings. Never a name or a hash.
 */
private class TorrentReadingsLog(private val engine: TorrentEngine) : TorrentEngine by engine {
    private val waited = AtomicLong()
    private val waits = AtomicLong()
    private val worker = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "TorrentReadings").apply { isDaemon = true }
    }
    private var ticking: ScheduledFuture<*>? = null

    @Synchronized
    override fun start(request: TorrentRequest) {
        waited.set(0)
        waits.set(0)
        engine.start(request)
        ticking?.cancel(false)
        ticking = worker.scheduleWithFixedDelay(::log, EVERY_SECONDS, EVERY_SECONDS, TimeUnit.SECONDS)
    }

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        val from = SystemClock.elapsedRealtime()
        try {
            return engine.read(position, buffer, offset, length)
        } finally {
            val took = SystemClock.elapsedRealtime() - from
            if (took >= WORTH_LOGGING_MILLIS) {
                waits.incrementAndGet()
                waited.addAndGet(took)
                Log.i(TAG, "Read waited $took ms at ${position shr MIB_BITS} MiB")
            }
        }
    }

    @Synchronized
    override fun stop() {
        if (ticking != null) log()
        ticking?.cancel(false)
        ticking = null
        engine.stop()
    }

    private fun log() {
        val now = engine.status.value as? TorrentStatus.Ready ?: return
        // A throw here would silently end the timer.
        val own = runCatching { (engine as? MeasuredTorrentEngine)?.readings().orEmpty() }.getOrDefault("")
        Log.i(
            TAG,
            "Peers ${now.peers}, ${now.bytesPerSecond?.shr(KIB_BITS)} KiB/s, " +
                "waited ${waited.get()} ms in ${waits.get()} reads. $own",
        )
    }

    private companion object {
        const val EVERY_SECONDS = 10L
        const val WORTH_LOGGING_MILLIS = 500L
        const val MIB_BITS = 20
        const val KIB_BITS = 10
    }
}

private const val TAG = "TorrentReadings"
