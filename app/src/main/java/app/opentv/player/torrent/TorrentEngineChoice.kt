/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Log
import app.opentv.BuildConfig
import app.opentv.core.JourneyTimer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The app's engine. A test build (`.pr`) can run the old one instead, to compare them (#712):
 * `adb shell setprop debug.settee.torrent libtorrent`, then force-stop Settee. It logs the same readings
 * from either. A release or debug build has no switch: [switchable] is false there.
 */
fun torrentEngineFor(cache: TorrentCache, switchable: Boolean = BuildConfig.TORRENT_ENGINE_SWITCH): TorrentEngine {
    if (!switchable) return AnacrolixEngine(cache)
    val old = systemProperty("debug.settee.torrent") == "libtorrent"
    Log.i(TAG, "Torrent engine: ${if (old) "libtorrent" else "anacrolix"}")
    return TorrentReadingsLog(if (old) LibtorrentEngine(cache) else AnacrolixEngine(cache))
}

/**
 * In a test build, logs how long each torrent took from being asked for to its first picture, and how much
 * of that was waiting for the torrent (#712), whichever engine plays it. Null in any other build.
 */
fun torrentStartLog(
    switchable: Boolean = BuildConfig.TORRENT_ENGINE_SWITCH,
): ((JourneyTimer.FinishedJourney) -> Unit)? = if (switchable) ::logStart else null

private fun logStart(start: JourneyTimer.FinishedJourney) {
    val waited = start.torrentMillis ?: return
    Log.i(TAG, "First picture after ${start.totalMillis} ms, $waited ms of it waiting for the torrent")
}

// Only android.os.SystemProperties reads one, and it isn't public. The shell can set debug.* without root.
@SuppressLint("PrivateApi")
private fun systemProperty(name: String): String? = runCatching {
    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as String
}.getOrNull()

/**
 * Logs what #712 compares, the same way for any [engine]: each read that waited half a second or more, and
 * every 10 seconds the total waited, peers, speed and the engine's own readings. Never a name or a hash.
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
