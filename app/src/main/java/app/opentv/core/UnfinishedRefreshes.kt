/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

/**
 * Catalogue refreshes that never finished (#848, ADR 0010): while any refresh runs, a small marker in
 * [file] says which are running, how far each has got and how big it is, with the lowest free memory
 * and the memory warnings Android gave meanwhile. A refresh that ends, however it ends, takes itself
 * off, and the last one takes the marker away. So a marker found when the process starts is the
 * previous process dying mid-refresh, which on Android 9 (Fire OS 7) leaves no other trace: Android
 * 11's exit history isn't there to say why. [reportLeftover] turns it into one [RefreshUnfinished].
 *
 * Kept whether or not Crash Reports are on, since it never leaves the device by itself: only
 * [CrashReports.report] decides whether the leftover goes. Every write runs on [writes], one at a time
 * and in order, each saving the state as it is by then, so a caller never waits on storage.
 */
class UnfinishedRefreshes(private val file: File, private val probe: Probe, private val writes: Executor) {
    /**
     * What a marker reads from the device: free [memory], the [elapsed] and [wallClock] clocks, how many
     * times the device has started ([bootCount], null where it can't say) and how much Settee has
     * [downloaded] since the process started.
     */
    class Probe(
        val memory: () -> Memory? = { null },
        val elapsed: () -> Long = SystemClock::elapsedRealtime,
        val wallClock: () -> Long = System::currentTimeMillis,
        val bootCount: () -> Int? = { null },
        val downloaded: () -> Long = { 0L },
    ) {
        companion object {
            /** The device's own, with [downloaded] counting what Settee fetched. */
            fun of(context: Context, downloaded: () -> Long): Probe {
                val app = context.applicationContext
                return Probe(
                    memory = {
                        runCatching {
                            val info = ActivityManager.MemoryInfo()
                            app.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
                            Memory(info.availMem, info.lowMemory)
                        }.getOrNull()
                    },
                    bootCount = {
                        runCatching { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT) }
                            .getOrNull()
                    },
                    downloaded = downloaded,
                )
            }
        }
    }

    /** Free memory as Android tells it: [availableBytes], and whether it counts that as [low]. */
    class Memory(val availableBytes: Long, val low: Boolean)

    private val lock = Any()
    private val running = mutableListOf<Refresh>()
    private var lowestFree: Long? = null
    private var everLow = false
    private val trims = sortedMapOf<Int, Int>()
    private var lastWrite = Long.MIN_VALUE
    private val leftoverTaken = AtomicBoolean(false)

    // Read once: the device can't have started again while this process runs.
    private val bootCount by lazy { probe.bootCount() }

    /** A refresh started by [trigger], a fixed word such as `periodic`: [Refresh.end] it however it ends. */
    fun begin(trigger: String): Refresh {
        val refresh = Refresh(trigger, probe.elapsed(), probe.wallClock(), probe.downloaded())
        val memory = probe.memory()
        synchronized(lock) {
            if (running.isEmpty()) forgetCounters()
            running += refresh
            sampled(memory)
        }
        save()
        return refresh
    }

    /**
     * Android asked Settee to free memory, at [level]: counted while a refresh runs, since that's
     * what a marker is for, and saved at once, as a warning is often the last thing before the end.
     */
    fun trimmed(level: Int) {
        synchronized(lock) {
            if (running.isEmpty()) return
            trims[level] = (trims[level] ?: 0) + 1
        }
        save()
    }

    /**
     * Gives the marker the last process left, if it left one, to [report] as one [RefreshUnfinished],
     * then takes it away, whatever [report] did with it. Once per process: called as it starts, on
     * [writes] ahead of anything this process's refreshes save.
     */
    fun reportLeftover(report: (RefreshUnfinished) -> Unit) {
        if (!leftoverTaken.compareAndSet(false, true)) return
        writes.execute {
            if (!file.exists()) return@execute
            val leftover = runCatching { file.readText() }.getOrNull()
            file.delete()
            val unfinished = leftover?.let { runCatching { parse(it) }.getOrNull() } ?: return@execute
            runCatching { report(unfinished) }.onFailure { Log.w(TAG, "Couldn't report an unfinished refresh", it) }
        }
    }

    private fun parse(json: String): RefreshUnfinished? = JSONObject(json).let { marker ->
        val refreshes = marker.getJSONArray("refreshes").let { array ->
            (0 until array.length()).map { i ->
                val refresh = array.getJSONObject(i)
                RefreshUnfinished.Left(
                    trigger = refresh.getString("trigger"),
                    stage = refresh.getString("stage"),
                    runningMillis = refresh.getLong("runningMillis"),
                    startedAt = refresh.getLong("startedAt"),
                    size = RefreshSize.of(refresh.getJSONObject("size")),
                )
            }
        }
        if (refreshes.isEmpty()) return@let null
        val trims = marker.optJSONObject("trims")?.let { saved ->
            saved.keys().asSequence().associate { level -> level.toInt() to saved.getInt(level) }
        }.orEmpty()
        val savedBoots = if (marker.has("bootCount")) marker.getInt("bootCount") else null
        RefreshUnfinished(
            refreshes = refreshes,
            lowestFreeBytes = if (marker.has("lowestFree")) marker.getLong("lowestFree") else null,
            lowMemory = marker.optBoolean("lowMemory"),
            trims = trims,
            rebooted = RefreshUnfinished.Rebooted.of(savedBoots, bootCount),
            reportedAt = probe.wallClock(),
        )
    }

    private fun forgetCounters() {
        lowestFree = null
        everLow = false
        trims.clear()
    }

    private fun sampled(memory: Memory?) {
        if (memory == null) return
        lowestFree = minOf(lowestFree ?: memory.availableBytes, memory.availableBytes)
        everLow = everLow || memory.low
    }

    /** Saves the state as it is when the write's turn comes: the marker, or none once nothing runs. */
    private fun save() {
        synchronized(lock) { lastWrite = probe.elapsed() }
        writes.execute {
            val json = synchronized(lock) { if (running.isEmpty()) null else marker() }
            runCatching {
                if (json == null) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    // Written whole beside it and moved over it, so a death mid-write leaves the last one.
                    val writing = File(file.path + ".writing")
                    writing.writeText(json)
                    if (!writing.renameTo(file)) writing.delete()
                }
            }.onFailure { Log.w(TAG, "Couldn't save the refreshes running", it) }
        }
    }

    private fun marker(): String {
        val now = probe.elapsed()
        val downloaded = probe.downloaded()
        return JSONObject().apply {
            bootCount?.let { put("bootCount", it) }
            lowestFree?.let { put("lowestFree", it) }
            put("lowMemory", everLow)
            put("trims", JSONObject().apply { trims.forEach { (level, count) -> put(level.toString(), count) } })
            put(
                "refreshes",
                JSONArray().apply {
                    running.forEach { refresh ->
                        put(
                            JSONObject()
                                .put("trigger", refresh.trigger)
                                .put("stage", refresh.stage)
                                .put("startedAt", refresh.startedAt)
                                .put("runningMillis", now - refresh.startedElapsed)
                                .put("size", refresh.sizeAt(now, downloaded).toJson()),
                        )
                    }
                },
            )
        }.toString()
    }

    /**
     * One running refresh, started by [trigger] at [startedAt] on the wall clock: where it has got to
     * and how much it has written, saved as each stage starts.
     */
    inner class Refresh internal constructor(
        val trigger: String,
        internal val startedElapsed: Long,
        internal val startedAt: Long,
        private val downloadedBefore: Long,
    ) {
        internal var stage = STARTED
            private set
        private var channels = 0
        private var guideEntries = 0
        private var guideMillis = 0L
        private var guideSince: Long? = null

        /**
         * It has reached [stage], a fixed word such as `channels`, which is the [guide]'s, whose time its
         * size counts: free memory is sampled and the marker saved.
         */
        fun reached(stage: String, guide: Boolean = false) {
            val memory = probe.memory()
            val now = probe.elapsed()
            synchronized(lock) {
                guideSince?.let { guideMillis += now - it }
                guideSince = now.takeIf { guide }
                this.stage = stage
                sampled(memory)
            }
            save()
        }

        /** Written [count] more channels. */
        fun channels(count: Int) = synchronized(lock) { channels += count }

        /**
         * The guide pass has written [count] entries so far: saved now and then while it goes, as a
         * guide can take many minutes.
         */
        fun guideEntries(count: Int) {
            val due = synchronized(lock) {
                guideEntries = count
                probe.elapsed() - lastWrite >= SAVE_GUIDE_EVERY_MILLIS
            }
            if (due) save()
        }

        /** How big it has been so far. */
        fun size(): RefreshSize = synchronized(lock) { sizeAt(probe.elapsed(), probe.downloaded()) }

        internal fun sizeAt(now: Long, downloaded: Long) = RefreshSize(
            channels = channels,
            guideEntries = guideEntries,
            downloadedBytes = downloaded - downloadedBefore,
            guideMillis = guideMillis + (guideSince?.let { now - it } ?: 0L),
        )

        /** It's over, however it went: taken off the marker, and the marker away if it was the last. */
        fun end() {
            synchronized(lock) {
                if (!running.remove(this)) return
            }
            save()
        }
    }

    companion object {
        /** The stage a refresh is in before any of its parts start. */
        const val STARTED = "started"

        private const val TAG = "UnfinishedRefreshes"
        private const val SAVE_GUIDE_EVERY_MILLIS = 10_000L

        /** The trim levels Android has, by the word a report names each with. */
        val TRIM_LEVELS = mapOf(
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE to "running-moderate",
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW to "running-low",
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL to "running-critical",
            ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN to "ui-hidden",
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND to "background",
            ComponentCallbacks2.TRIM_MEMORY_MODERATE to "moderate",
            ComponentCallbacks2.TRIM_MEMORY_COMPLETE to "complete",
        )
    }
}

/**
 * How big a refresh was, or had got: [channels] and [guideEntries] written, what Settee [downloadedBytes]
 * meanwhile (every download but a stream's, whichever refresh or screen asked), and [guideMillis] spent
 * in the guide's stage. Sent rounded ([HandledEvents]).
 */
class RefreshSize(val channels: Int, val guideEntries: Int, val downloadedBytes: Long, val guideMillis: Long) {
    /** As a marker keeps it. */
    internal fun toJson(): JSONObject = JSONObject()
        .put("channels", channels)
        .put("guideEntries", guideEntries)
        .put("downloadedBytes", downloadedBytes)
        .put("guideMillis", guideMillis)

    companion object {
        /** One a marker kept, as [toJson] wrote it. */
        internal fun of(json: JSONObject) = RefreshSize(
            channels = json.getInt("channels"),
            guideEntries = json.getInt("guideEntries"),
            downloadedBytes = json.getLong("downloadedBytes"),
            guideMillis = json.getLong("guideMillis"),
        )

        /**
         * The largest of [sizes], each part on its own: refreshes running together share their downloads
         * and split the work, so no one of them, and no sum, says how big the whole was.
         */
        fun largest(sizes: List<RefreshSize>) = RefreshSize(
            channels = sizes.maxOf { it.channels },
            guideEntries = sizes.maxOf { it.guideEntries },
            downloadedBytes = sizes.maxOf { it.downloadedBytes },
            guideMillis = sizes.maxOf { it.guideMillis },
        )
    }
}

/**
 * A refresh the previous process never finished (#848, ADR 0010): each of the [refreshes] still running
 * as it died, the [lowestFreeBytes] and whether Android said memory was [lowMemory] meanwhile, the memory
 * warnings it gave by level ([trims]), and whether the device had [rebooted] since.
 */
class RefreshUnfinished(
    val refreshes: List<Left>,
    val lowestFreeBytes: Long?,
    val lowMemory: Boolean,
    val trims: Map<Int, Int>,
    val rebooted: Rebooted,
    /** When it was found, on the wall clock, to say how long ago the first refresh started. */
    val reportedAt: Long,
) : HandledReport {
    /** How big the refreshes got, the largest of each part (#848). */
    val size: RefreshSize get() = RefreshSize.largest(refreshes.map { it.size })

    /** One refresh left running: its [trigger], the [stage] it reached, and how big it got. */
    class Left(
        val trigger: String,
        val stage: String,
        val runningMillis: Long,
        val startedAt: Long,
        val size: RefreshSize,
    )

    /** Whether the whole device restarted since the refresh was last saved, rather than only Settee stopping. */
    enum class Rebooted(val tag: String) {
        YES("yes"),
        NO("no"),
        UNKNOWN("unknown"),
        ;

        companion object {
            /** From the boot count [saved] with the marker and the device's [current] one, either unreadable. */
            fun of(saved: Int?, current: Int?): Rebooted = when {
                saved == null || current == null -> UNKNOWN
                current > saved -> YES
                else -> NO
            }
        }
    }
}
