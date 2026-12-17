/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.os.SystemClock
import java.io.IOException
import okhttp3.Call
import okhttp3.EventListener

/**
 * When a cold start's threads are sampled, in seconds after the process started: just past its 6 s
 * threshold, then twice later, as starts have taken up to 100 s (#823).
 */
private val COLD_START_SAMPLED_AT = listOf(6, 20, 60)

/** When a Back from a player's threads are sampled, in seconds after the press (#799). */
private val BACK_FROM_PLAYER_SAMPLED_AT = listOf(3, 10)

/**
 * Times the journeys that matter (ADR 0010, Slow Journeys): when each starts and ends, and how long the
 * network kept it waiting meanwhile, which the HTTP clients mark through [network] and [streaming], and
 * the torrent's data source through [streamWait]. Waiting that isn't a call, such as for another
 * download's turn, is marked through [waiting] and counts the same way (#718).
 * Settee's own time is the total less that wait, so a slow Provider or connection never makes a journey
 * count as slow. When Settee's own time passes the journey's threshold, [slow] hears of it, once per
 * journey per process.
 *
 * A journey's wait is only the calls that started while it ran: one already going when it started, such
 * as a guide download or a recording, isn't the journey's. And a stream, which the players and
 * recordings read through [streaming] or [streamWait] and which can stay open for hours, is only the
 * wait of the start of playback that asked for it: a Live Preview playing on Home never hides a slow Movies.
 *
 * A test build can give [finished], which hears of every journey that reaches its end, slow or not (#712).
 *
 * Starting, ending and the network marks are a clock read and a few array writes under a lock. Without
 * [finished], nothing is allocated until a journey has been slow, but for the one small listener per HTTP call that
 * remembers when the call started (OkHttp makes one per call however it's given), and one
 * object per open of a torrent. Knows nothing of Sentry: [CrashReports] decides what's sent.
 */
class JourneyTimer(
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val finished: ((FinishedJourney) -> Unit)? = null,
    private val slow: (SlowJourney) -> Unit,
) {
    /**
     * The journeys timed, by the [tag] events name them with, each with its threshold for Settee's own
     * time: about 2–3× the stick's median in docs/PERFORMANCE.md, measured by
     * `tools/perf/stick_baseline.py`. The one marked provisional is a cautious guess until the stick
     * measures it, when it becomes 2–3× that median. ADR 0010's table lists the same numbers, and
     * changes with them. [waitsOnStream]: whether a stream's calls and reads are this journey's wait.
     * [sampledAt]: when its threads are sampled while it waits, in seconds after it began, each sent as
     * the tag `db-<n>s` ([ThreadSamples], [SampledJourney]); none for a journey that isn't sampled. ADR
     * 0010 says why each journey's times are what they are, and what a sample was measured to cost.
     */
    enum class Journey(
        val tag: String,
        val thresholdMillis: Long,
        val waitsOnStream: Boolean = false,
        val sampledAt: List<Int> = emptyList(),
    ) {
        /** Process start to Home's first row drawn with its cards (stick median 2.2 s, measured). */
        COLD_START("cold-start", thresholdMillis = 6_000, sampledAt = COLD_START_SAMPLED_AT),

        /** Movies selected to its first row drawn (stick median 0.65 s on a big provider, #716). */
        OPEN_MOVIES("open-movies", thresholdMillis = 2_000),

        /** Shows selected to its first row drawn (stick median 0.58 s on a big provider, #716). */
        OPEN_SHOWS("open-shows", thresholdMillis = 1_800),

        /**
         * A refresh of every provider started to its catalogue written (stick median 36.5 s for
         * `big_provider.py`'s default size: 16,830 channels, 40,000 films, 10,000 shows, 7 days of guide
         * for 3,034 channels, #716). 3× rather than 2, as a refresh sharing the stick with playback or
         * browsing is slower. It grows with the catalogue, so a bigger provider can pass it without
         * anything wrong. The guide's parse runs inside its download, so it counts as waiting and
         * isn't in this time, though it is most of a big refresh (about 8 minutes on the stick).
         */
        CATALOGUE_REFRESH("catalogue-refresh", thresholdMillis = 110_000),

        /** Asked to play to the first frame drawn, which waits on the stream. Provisional: none measured. */
        PLAYBACK_START("playback-start", thresholdMillis = 4_000, waitsOnStream = true),

        /**
         * Back pressed in the film or episode player to the title page it returns to drawn with its buttons
         * ([BackFromPlayer], #765). Provisional: none measured.
         */
        BACK_FROM_PLAYER("back-from-player", thresholdMillis = 3_000, sampledAt = BACK_FROM_PLAYER_SAMPLED_AT),
    }

    /**
     * A journey that was too slow: Settee's own time [ownMillis] and [networkMillis] waiting, between
     * [startedAt] and [endedAt] on the timer's clock, for a Source of [source]'s kind, or null when it
     * isn't one Source's, and for [Journey.BACK_FROM_PLAYER] alone, its extra [backFromPlayer] tags.
     * [samples] are the thread samples taken while it waited, for the journeys sampled ([ThreadSamples]).
     * [refreshSize] is how big a [Journey.CATALOGUE_REFRESH] was (#848). Reported as it is, with no error at all.
     */
    @Suppress("LongParameterList") // What one report carries, each read by HandledEvents or CrashReports.
    class SlowJourney(
        val journey: Journey,
        val ownMillis: Long,
        val networkMillis: Long,
        val source: ReportedSource?,
        val startedAt: Long,
        val endedAt: Long,
        val backFromPlayer: BackFromPlayer.Tags? = null,
        val samples: List<ThreadSamples.Sample> = emptyList(),
        val refreshSize: RefreshSize? = null,
    ) : HandledReport

    /**
     * A journey that reached its end: how long it took in all, and how much of that was waiting for a
     * torrent, which is null when none was opened for it.
     */
    class FinishedJourney(val journey: Journey, val totalMillis: Long, val torrentMillis: Long?)

    /** Each journey's own waits in flight, since when, and how long they kept it waiting before that. */
    private class Waits(journeys: Int) {
        private val inFlight = IntArray(journeys)
        private val since = LongArray(journeys)
        private val waited = LongArray(journeys)

        fun reset(i: Int) {
            inFlight[i] = 0
            waited[i] = 0
        }

        fun begin(i: Int, at: Long) {
            if (inFlight[i]++ == 0) since[i] = at
        }

        fun end(i: Int, at: Long) {
            if (inFlight[i] > 0 && --inFlight[i] == 0) waited[i] += at - since[i]
        }

        fun total(i: Int, at: Long): Long = waited[i] + if (inFlight[i] > 0) at - since[i] else 0
    }

    private val lock = Any()
    private val journeys = Journey.entries
    private val startedAt = LongArray(journeys.size) { NOT_RUNNING }
    private val reported = BooleanArray(journeys.size)

    // Each start, call and open of a torrent gets the next number, so each can tell whether it
    // started after a journey did, even within one tick of the clock, and after the journey's latest start.
    private var counter = 0L
    private val startedAs = LongArray(journeys.size)

    /** Calls and torrents together, so overlapping ones count once. */
    private val waits = Waits(journeys.size)

    /** Torrents alone, for [finished]. */
    private val torrentWaits = Waits(journeys.size)
    private val torrentOpened = BooleanArray(journeys.size)

    /** Starts timing [journey], again if it's running, [at] a time on this timer's clock: now, unless earlier. */
    fun start(journey: Journey, at: Long = now()) = synchronized(lock) {
        val i = journey.ordinal
        startedAt[i] = at
        startedAs[i] = ++counter
        waits.reset(i)
        torrentWaits.reset(i)
        torrentOpened[i] = false
    }

    /** Stops timing [journey] without an end, as when the viewer leaves before it's done. */
    fun cancel(journey: Journey) = synchronized(lock) {
        startedAt[journey.ordinal] = NOT_RUNNING
    }

    /**
     * [journey], for one with a [Journey.sampledAt], with its thread samples taken by [samples] while it
     * waits (ADR 0010): timed through this rather than [start] and [end]. Each start arranges its samples
     * at [Journey.sampledAt] after it began, on this timer's clock, skipping any time already past, and
     * its end or cancel stops those not yet taken. Its end carries those taken. For one owner, which calls
     * it from one thread; made as `journeys.SampledJourney(journey, samples)`.
     */
    inner class SampledJourney(private val journey: Journey, private val samples: ThreadSamples) {
        private var sampling: ThreadSamples.Run? = null

        /** Starts timing and sampling it from [at], on this timer's clock: now, unless earlier. */
        fun start(at: Long = now()) {
            sampling?.stop()
            sampling = samples.start(journey.sampledAt, elapsedMillis = now() - at)
            this@JourneyTimer.start(journey, at)
        }

        /** It has reached its end, with [backFromPlayer]'s tags for that journey: as [JourneyTimer.end]. */
        fun end(backFromPlayer: BackFromPlayer.Tags? = null): TimeTaken? {
            val taken = sampling?.stop().orEmpty()
            sampling = null
            return this@JourneyTimer.end(journey, backFromPlayer = backFromPlayer, samples = taken)
        }

        /** Stops timing it without an end, and takes no more samples. */
        fun cancel() {
            sampling?.stop()
            sampling = null
            this@JourneyTimer.cancel(journey)
        }
    }

    /** Whether [journey] is being timed. */
    fun running(journey: Journey): Boolean = synchronized(lock) { startedAt[journey.ordinal] != NOT_RUNNING }

    /**
     * [journey] has reached its end, for a Source of [source]'s kind, with [backFromPlayer]'s tags for
     * [Journey.BACK_FROM_PLAYER], the thread [samples] taken while it waited, if it was sampled, and
     * [refreshSize] for [Journey.CATALOGUE_REFRESH].
     * Does nothing unless it's running.
     * Tells [slow] if Settee's own part of it passed the threshold, the first time this process.
     * Returns how long it took and waited, for a log to say; null when it wasn't running.
     */
    fun end(
        journey: Journey,
        source: ReportedSource? = null,
        backFromPlayer: BackFromPlayer.Tags? = null,
        samples: List<ThreadSamples.Sample> = emptyList(),
        refreshSize: RefreshSize? = null,
    ): TimeTaken? {
        var done: FinishedJourney? = null
        var took: TimeTaken? = null
        val slowOne = synchronized(lock) {
            val i = journey.ordinal
            val started = startedAt[i]
            if (started == NOT_RUNNING) return null
            startedAt[i] = NOT_RUNNING
            val ended = now()
            if (finished != null) {
                val torrent = if (torrentOpened[i]) torrentWaits.total(i, ended) else null
                done = FinishedJourney(journey, ended - started, torrent)
            }
            val network = waits.total(i, ended)
            took = TimeTaken(ended - started, network)
            val own = (ended - started - network).coerceAtLeast(0)
            if (own <= journey.thresholdMillis || reported[i]) {
                null
            } else {
                reported[i] = true
                SlowJourney(journey, own, network, source, started, ended, backFromPlayer, samples, refreshSize)
            }
        }
        done?.let { finished?.invoke(it) }
        slowOne?.let(slow)
        return took
    }

    /** Marks the network waits of every call but a stream's. Given to every HTTP client. */
    val network: EventListener.Factory = EventListener.Factory { CallWait(streaming = false) }

    /** Marks a stream's calls, the players' and recordings', which only a start of playback waits on. */
    val streaming: EventListener.Factory = EventListener.Factory { CallWait(streaming = true) }

    /** Marks a torrent's waits, which aren't an HTTP client's calls: one [StreamWait] for each open of it. */
    fun streamWait(): StreamWait = StreamWait(synchronized(lock) { ++counter })

    /**
     * Marks waiting that isn't a network call, such as for another download's turn or a guide pass
     * already running, which every journey running now waits on as it would a call. Only [waiting]
     * begins one, so each is ended exactly once; published for that inline function alone.
     */
    @PublishedApi
    internal fun waitBegins(): Wait = synchronized(lock) {
        val number = ++counter
        began(number, streaming = false)
        Wait(number)
    }

    /**
     * A part of [journey] starting now, such as one phase of a refresh, for a log to say how long each
     * part took: [Part.done] says. Not reported anywhere: a journey's own time is still the whole's,
     * which [end] returns.
     */
    fun part(journey: Journey): Part = synchronized(lock) {
        val i = journey.ordinal
        val at = now()
        val running = startedAt[i] != NOT_RUNNING
        Part(i, at, if (running) startedAs[i] else NOT_STARTED, if (running) waits.total(i, at) else 0)
    }

    /**
     * How long a journey, or a [part] of one, took, and how much of that the journey was waiting; null
     * when it wasn't running throughout, as for work after its end.
     */
    class TimeTaken(val totalMillis: Long, val waitedMillis: Long?)

    /** A [part] of the journey numbered [i], begun [at], in the run started as [run]. */
    inner class Part internal constructor(
        private val i: Int,
        private val at: Long,
        private val run: Long,
        private val waitedBefore: Long,
    ) {
        /** It's over: how long it took. */
        fun done(): TimeTaken = synchronized(lock) {
            val ended = now()
            val sameRun = run != NOT_STARTED && startedAt[i] != NOT_RUNNING && startedAs[i] == run
            TimeTaken(ended - at, if (sameRun) waits.total(i, ended) - waitedBefore else null)
        }
    }

    private fun waitsOn(i: Int, streaming: Boolean, number: Long) = startedAt[i] != NOT_RUNNING &&
        startedAs[i] < number &&
        (!streaming || journeys[i].waitsOnStream)

    /** Something numbered [number] is being waited on, by the journeys that were running at that number. */
    private fun began(number: Long, streaming: Boolean, torrent: Boolean = false) {
        val at = now()
        for (i in journeys.indices) {
            if (!waitsOn(i, streaming, number)) continue
            waits.begin(i, at)
            if (torrent) {
                torrentOpened[i] = true
                torrentWaits.begin(i, at)
            }
        }
    }

    /** What [began] with [number] is over, for the journeys still in the run it was counted for. */
    private fun ended(number: Long, streaming: Boolean, torrent: Boolean = false) {
        val at = now()
        for (i in journeys.indices) {
            if (!waitsOn(i, streaming, number)) continue
            waits.end(i, at)
            if (torrent) torrentWaits.end(i, at)
        }
    }

    /**
     * The waits on one open of a torrent, all of them only for the start of playback running when it was
     * made. Numbering the open rather than each wait keeps the last stream out: the player goes on
     * reading it while the next one is being resolved, which is Settee's own time.
     */
    inner class StreamWait internal constructor(private val number: Long) {
        /** Something is about to block on the stream. Every one is followed by its own [end]. */
        fun begin() = synchronized(lock) { began(number, streaming = true, torrent = true) }

        /** It no longer does, whether it got what it wanted, failed or was cancelled. */
        fun end() = synchronized(lock) { ended(number, streaming = true, torrent = true) }
    }

    /** One [waiting] wait: the journeys running when it began are waiting on it until it ends. */
    inner class Wait internal constructor(private val number: Long) {
        /** The wait is over. */
        @PublishedApi
        internal fun end() = synchronized(lock) { ended(number, streaming = false) }
    }

    /** One call: the journeys running when it started are waiting on it until it ends. */
    private inner class CallWait(private val streaming: Boolean) : EventListener() {
        private var number = NOT_STARTED

        override fun callStart(call: Call) = synchronized(lock) {
            number = ++counter
            began(number, streaming)
        }

        override fun callEnd(call: Call) = over()

        override fun callFailed(call: Call, ioe: IOException) = over()

        private fun over(): Unit = synchronized(lock) {
            if (number == NOT_STARTED) return
            ended(number, streaming)
            number = NOT_STARTED
        }
    }

    companion object {
        private const val NOT_RUNNING = Long.MIN_VALUE
        private const val NOT_STARTED = Long.MIN_VALUE
    }
}

/** Runs [block] as a [JourneyTimer.waitBegins] wait, ended however it ends. */
inline fun <T> JourneyTimer.waiting(block: () -> T): T {
    val wait = waitBegins()
    try {
        return block()
    } finally {
        wait.end()
    }
}
