/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.content.Context
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.protocol.Device
import io.sentry.protocol.Message
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import io.sentry.protocol.SentryThread

/**
 * What each [HandledReport] is sent as, for [CrashReports]: the one place a kind becomes an event, so
 * each kind's shape is decided once, by its type. The scrubber ([CrashScrubbing]) still sees every one.
 */
internal object HandledEvents {

    /** The titles of the kinds that aren't an exception's: Sentry groups each by its title. */
    const val SLOW_JOURNEY = "SLOW_JOURNEY"
    const val ERROR_REPORT = "ERROR_REPORT"
    const val REFRESH_UNFINISHED = "REFRESH_UNFINISHED"

    fun of(report: HandledReport): SentryEvent = when (report) {
        is CaughtError -> SentryEvent(HandledError.of(report.kind, report.error))
        is ServiceFailure -> serviceFailure(report)
        is JourneyTimer.SlowJourney -> slowJourney(report)
        is ErrorReport -> errorReport(report)
        is RefreshUnfinished -> refreshUnfinished(report)
    }

    /**
     * One of Settee's own services (ADR 0010): `SERVICE operation status`, the three as tags, and the
     * stack that shows which client asked. The request and the reply were never in it.
     */
    private fun serviceFailure(failure: ServiceFailure) =
        SentryEvent(HandledError(failure.message.orEmpty(), null).apply { stackTrace = failure.stackTrace }).apply {
            setTag(CrashScrubbing.SERVICE_TAG, failure.service.tag)
            setTag(CrashScrubbing.OPERATION_TAG, failure.operation.tag)
            setTag(CrashScrubbing.STATUS_TAG, failure.status)
        }

    /**
     * A Slow Journey (ADR 0010): a message event of tags, with no stack. The journey alone titles it,
     * so Sentry groups each journey's reports as one issue. A slow journey that was sampled, a Back
     * from a player (#799) or a cold start (#823), adds its thread samples: each one's summary as its
     * `db-<n>s` tag, and the kept threads as the event's threads, which Sentry turns back into real
     * names with the release's R8 mapping, as it does a crash's. A text extra would stay in R8's names.
     * A pool thread's statement (#820) goes in the [CrashScrubbing.STATEMENTS_CONTEXT] context under
     * the thread's name: a thread has no field of its own for text, and its name must stay one of the
     * fixed ones.
     */
    private fun slowJourney(slow: JourneyTimer.SlowJourney) = SentryEvent().apply {
        val journey = slow.journey.tag
        message = Message().apply { formatted = "$SLOW_JOURNEY: $journey" }
        level = SentryLevel.WARNING
        setTag(CrashScrubbing.JOURNEY_TAG, journey)
        setTag(CrashScrubbing.OWN_TIME_TAG, nearest(slow.ownMillis, HUNDRED))
        setTag(CrashScrubbing.NETWORK_WAIT_TAG, nearest(slow.networkMillis, HUNDRED))
        slow.source?.let { setTag(CrashScrubbing.SOURCE_KIND_TAG, it.tag) }
        slow.refreshSize?.let { size(it) }
        slow.backFromPlayer?.let {
            setTag(CrashScrubbing.PAGE_TAG, it.page.tag)
            setTag(CrashScrubbing.BUSY_TAG, it.busy)
            setTag(CrashScrubbing.SINCE_START_TAG, it.sinceStart.seconds.toString())
        }
        val samples = slow.samples
        samples.forEach { sample -> setTag(sample.tag, sample.summary) }
        threads = samples.flatMap { sample -> sample.threads.map { thread -> sample to thread } }
            .mapIndexed { i, (sample, thread) -> sampled(i.toLong(), sample, thread) }
            .takeIf { threads -> threads.isNotEmpty() }
        samples.flatMap { sample -> sample.statements().entries }.associate { (thread, sql) -> thread to sql }
            .takeIf { statements -> statements.isNotEmpty() }
            ?.let { statements -> contexts[CrashScrubbing.STATEMENTS_CONTEXT] = statements }
    }

    /**
     * One thread of a sample, under its [ThreadSamples.SampledThread.reportedName]. Frames caller first,
     * as Sentry has them, with class, method and line only.
     */
    private fun sampled(id: Long, sample: ThreadSamples.Sample, thread: ThreadSamples.SampledThread) =
        SentryThread().apply {
            this.id = id
            name = thread.reportedName(sample)
            state = thread.state.name
            isMain = thread.name == ThreadSamples.MAIN
            stacktrace = SentryStackTrace(
                thread.frames.asReversed().map { from ->
                    SentryStackFrame().apply {
                        module = from.className
                        function = from.methodName
                        lineno = from.lineNumber.takeIf { it >= 0 }
                        isInApp = from.className.startsWith(ThreadSamples.SETTEE)
                    }
                },
            )
        }

    /**
     * An Error Report: a message naming its kind, with the kind, the detail line and who sent it as
     * tags the scrubber lets through (scrubbing the detail).
     */
    private fun errorReport(report: ErrorReport) = SentryEvent().apply {
        message = Message().apply { formatted = "$ERROR_REPORT: ${report.kind}" }
        level = SentryLevel.ERROR
        setTag(CrashScrubbing.ERROR_KIND_TAG, report.kind)
        setTag(CrashScrubbing.ERROR_DETAIL_TAG, report.detail)
        setTag(CrashScrubbing.SENT_BY_TAG, report.sentBy.tag)
        report.source?.let { setTag(CrashScrubbing.SOURCE_KIND_TAG, it.tag) }
    }

    /**
     * A refresh that never finished (#848): one message for every one, so Sentry groups them as one
     * issue and counts the installs, with tags only. Each running refresh's trigger and stage, in the
     * order they started; the size the largest any of them reached, each part on its own; how long the
     * first had run, and how long before this was found it started.
     */
    private fun refreshUnfinished(unfinished: RefreshUnfinished) = SentryEvent().apply {
        message = Message().apply { formatted = REFRESH_UNFINISHED }
        level = SentryLevel.WARNING
        val refreshes = unfinished.refreshes
        setTag(CrashScrubbing.TRIGGER_TAG, refreshes.joinToString(",") { it.trigger })
        setTag(CrashScrubbing.STAGE_TAG, refreshes.joinToString(",") { it.stage })
        val first = refreshes.first()
        setTag(CrashScrubbing.RUNNING_TAG, nearest(first.runningMillis / MILLIS_A_SECOND, TEN))
        setTag(
            CrashScrubbing.STARTED_AGO_TAG,
            nearest((unfinished.reportedAt - first.startedAt) / MILLIS_A_MINUTE, TEN),
        )
        unfinished.lowestFreeBytes?.let { setTag(CrashScrubbing.LEAST_FREE_MEMORY_TAG, megabytes(it, TEN)) }
        setTag(CrashScrubbing.LOW_MEMORY_TAG, if (unfinished.lowMemory) "yes" else "no")
        setTag(CrashScrubbing.REBOOTED_TAG, unfinished.rebooted.tag)
        for ((level, count) in unfinished.trims) {
            CrashScrubbing.TRIM_TAGS[level]?.let { setTag(it, count.toString()) }
        }
        size(unfinished.size)
    }

    /** What every event says about the [device] (#848), each size to the nearest 100 MB. */
    fun withDevice(event: SentryEvent, device: DeviceState) {
        event.setTag(CrashScrubbing.VPN_TAG, device.vpn)
        device.freeStorageBytes?.let { event.setTag(CrashScrubbing.FREE_STORAGE_TAG, megabytes(it, HUNDRED)) }
        device.databaseBytes?.let { event.setTag(CrashScrubbing.DATABASE_TAG, megabytes(it, HUNDRED)) }
    }

    /** A refresh's [size], rounded (#848). */
    private fun SentryEvent.size(size: RefreshSize) {
        setTag(CrashScrubbing.CHANNELS_TAG, nearest(size.channels.toLong(), THOUSAND))
        setTag(CrashScrubbing.GUIDE_ENTRIES_TAG, nearest(size.guideEntries.toLong(), TEN_THOUSAND))
        setTag(CrashScrubbing.DOWNLOADED_TAG, megabytes(size.downloadedBytes, TEN))
        setTag(CrashScrubbing.GUIDE_TIME_TAG, nearest(size.guideMillis / MILLIS_A_SECOND, TEN))
    }

    private const val TEN = 10
    private const val HUNDRED = 100
    private const val THOUSAND = 1_000
    private const val TEN_THOUSAND = 10_000
    private const val MILLIS_A_SECOND = 1_000L
    private const val MILLIS_A_MINUTE = 60_000L

    /**
     * A Slow Journey's free memory, read as it's sent: Sentry only reads it itself for a crash, since
     * collecting the rest of what comes with it is off.
     */
    fun withFreeMemory(event: SentryEvent, context: Context?) {
        if (context == null || event.getTag(CrashScrubbing.JOURNEY_TAG) == null) return
        val device = event.contexts.device ?: Device().also(event.contexts::setDevice)
        device.freeMemory = HeldCrash.At.now(context, screen = null).freeMemory
    }
}

/** [value] to the nearest [step], halves up; never below 0. Every number a handled event sends is rounded by it. */
private fun nearest(value: Long, step: Int) = ((value.coerceAtLeast(0) + step / 2) / step * step).toString()

/** [bytes] in MB, to the nearest [step] MB. */
private fun megabytes(bytes: Long, step: Int) = nearest((bytes + BYTES_A_MB / 2) / BYTES_A_MB, step)

private const val BYTES_A_MB = 1024L * 1024

/** What a handled error is sent as: Settee's own type, so none of the original's fields ride along. */
internal class HandledError(message: String, cause: Throwable?) : Exception(message, cause) {
    companion object {
        /** Causes copied: enough for any real chain, and an end to a looping one. */
        private const val MAX_CAUSES = 8

        /**
         * [error] as a [HandledError] named after [kind] and each class in its chain, with the same
         * stack traces, and the original messages only where [CaughtError.Kind.keepsMessages] says they're safe.
         */
        fun of(kind: CaughtError.Kind, error: Throwable): HandledError {
            fun copy(from: Throwable, depth: Int): HandledError {
                val type = from.javaClass.name
                val message = if (kind.keepsMessages) "$type: ${from.message}" else type
                val cause = from.cause?.takeIf { it !== from && depth < MAX_CAUSES }?.let { copy(it, depth + 1) }
                return HandledError(message, cause).apply { stackTrace = from.stackTrace }
            }
            val copied = copy(error, 0)
            return HandledError("${kind.name}: ${copied.message}", copied.cause).apply { stackTrace = error.stackTrace }
        }
    }
}
