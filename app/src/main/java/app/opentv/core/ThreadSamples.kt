/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Samples of what Settee's database threads are doing while a journey waits (ADR 0010), so a slow one's
 * report says whether Room's pool was waiting for SQLite's writer (#761) or free while something else
 * used the processor. The journeys sampled are those with a [JourneyTimer.Journey.sampledAt], each at its
 * own times: a Back from a player waiting for its page (#799) and a cold start waiting for Home (#823).
 * [start] arranges one sample at each time, and the [Run] it gives back stops the rest when the journey
 * ends or is cancelled ([JourneyTimer.SampledJourney]). One that ends before its first time takes none.
 *
 * Only while [on], which is Crash Reports' own gate: checked when a journey starts and again as each
 * sample is due. Samples are taken on [scheduler]'s thread, never the main one, from [threads].
 *
 * A sample holds class, method and line names, thread names of fixed patterns, and for a pool thread
 * running SQL or waiting for a connection to, the fixed text of the statement it started (#820), from
 * [statements]: the SQL as Room wrote it, with `?` for each value, never the values bound to it. So no
 * address, login, MAC or title can be in one.
 */
class ThreadSamples(
    private val on: () -> Boolean,
    private val threads: () -> List<Stack> = ::allThreads,
    private val scheduler: Scheduler = Scheduler.background,
    private val statements: (threadName: String) -> String? = NO_STATEMENTS,
) {
    /** Where samples wait for their time: its own thread in the app, a fake clock in a test. */
    fun interface Scheduler {
        fun after(millis: Long, task: () -> Unit): Cancel

        companion object {
            /**
             * One daemon thread, made the first time a sample is due to be arranged, so a device with
             * Crash Reports off never makes it.
             */
            val background: Scheduler by lazy {
                val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
                    Thread(task, "thread-samples").apply { isDaemon = true }
                }
                // A stopped sample leaves the queue at once, rather than waiting there for its time.
                (executor as? ScheduledThreadPoolExecutor)?.removeOnCancelPolicy = true
                Scheduler { millis, task ->
                    val future = executor.schedule(task, millis, TimeUnit.MILLISECONDS)
                    Cancel { future.cancel(false) }
                }
            }
        }
    }

    /** Stops a task [Scheduler.after] arranged, if it hasn't run. */
    fun interface Cancel {
        fun cancel()
    }

    /** One thread as [threads] gives it: its [name], [state] and [frames], top first. */
    class Stack(val name: String, val state: Thread.State, val frames: Array<StackTraceElement>)

    /** What a kept thread was doing, from its stack ([classify]). */
    enum class Kind(val tag: String) {
        /** Blocked getting SQLite's writer, or in Room's lock for a transaction or invalidation sync. */
        WRITER("writer"),

        /** Blocked in SQLite's connection pool for a reader. */
        CONNECTION("connection"),

        /** Inside a native SQLite step or execute. */
        SQL("sql"),

        /** Parked waiting for work. */
        IDLE("idle"),

        OTHER("other"),
    }

    /**
     * One kept thread: [name] is `main`, Room's `arch_disk_io_<n>`, or [OTHER_THREAD] for any other,
     * and [frames] only those of [KEPT_PACKAGES] and the top coroutine frame, at most [MOST_FRAMES].
     * [statement] is the SQL of the last statement a pool thread in [Kind.SQL] or [Kind.CONNECTION]
     * started, without its values; null for any other. The last started, which is nearly always the one
     * it's in: a cursor's later reads after a nested statement on the same thread are put down to the
     * nested one.
     */
    class SampledThread(
        val name: String,
        val state: Thread.State,
        val kind: Kind,
        val frames: List<StackTraceElement>,
        val statement: String? = null,
    ) {
        /**
         * What it's called in a report, such as `db-3s arch_disk_io_0 writer`: when, which and what it
         * was doing, all fixed values, so the scrubber can let it through ([SAMPLED_THREAD_NAME]).
         */
        fun reportedName(sample: Sample) = "${sample.tag} $name ${kind.tag}"
    }

    /**
     * The threads kept [atSeconds] after the journey began, at most [MOST_THREADS] (Room's pool first), and
     * [summary], how many of Room's pool threads were in each [Kind], such as `writer:3,sql:1`.
     */
    class Sample(val atSeconds: Int, val threads: List<SampledThread>) {
        /** The tag [summary] is sent as, such as `db-3s` or `db-20s`. */
        val tag: String get() = tag(atSeconds)

        val summary: String = threads.filter { POOL.matches(it.name) }.groupingBy { it.kind }.eachCount()
            .let { counts -> Kind.entries.filter { it in counts }.joinToString(",") { "${it.tag}:${counts[it]}" } }
            .ifEmpty { NONE }

        /** Each kept thread's [SampledThread.statement] by its [SampledThread.reportedName], if any has one. */
        fun statements(): Map<String, String> =
            threads.mapNotNull { thread -> thread.statement?.let { thread.reportedName(this) to it } }.toMap()
    }

    /** One journey's samples, from [start] until [stop]. Safe from any thread. */
    inner class Run internal constructor() {
        private val lock = Any()
        private val taken = mutableListOf<Sample>()
        private val pending = mutableListOf<Cancel>()
        private var stopped = false

        internal fun arrange(atSeconds: List<Int>, elapsedMillis: Long) {
            for (seconds in atSeconds) {
                // One whose time passed before the journey was reached would say what came after it.
                val delay = seconds * MILLIS - elapsedMillis
                if (delay < 0) continue
                val cancel = scheduler.after(delay) { take(seconds) }
                synchronized(lock) { if (stopped) cancel.cancel() else pending += cancel }
            }
        }

        private fun take(seconds: Int) {
            if (synchronized(lock) { stopped } || !on()) return
            val sample = sample(seconds, threads(), statements)
            synchronized(lock) { if (!stopped) taken += sample }
        }

        /** Takes no more: the samples taken, in the order they were. One being taken now is left out. */
        fun stop(): List<Sample> = synchronized(lock) {
            stopped = true
            pending.forEach(Cancel::cancel)
            pending.clear()
            taken.toList()
        }
    }

    /**
     * A journey has started, [elapsedMillis] ago: its samples are arranged [atSeconds] after it began,
     * unless Crash Reports are off. Those already past are skipped. Each should be one of [ALL_SECONDS]:
     * the scrubber drops any other's tag and threads.
     */
    fun start(atSeconds: List<Int>, elapsedMillis: Long = 0): Run =
        Run().also { if (on()) it.arrange(atSeconds, elapsedMillis) }

    companion object {
        /** Every time any journey is sampled at, so every `db-<n>s` tag a report can carry. */
        val ALL_SECONDS = JourneyTimer.Journey.entries.flatMap { it.sampledAt }.distinct().sorted()

        const val MAIN = "main"

        /** Samples taken without the database's statements: no thread has one to tell. */
        val NO_STATEMENTS: (threadName: String) -> String? = { null }

        /** A thread kept that is neither `main` nor Room's: its real name could say what it's fetching. */
        const val OTHER_THREAD = "thread"

        /** Settee's own package. */
        const val SETTEE = "app.opentv."
        private const val ROOM = "androidx.room."
        private const val ANDROIDX_SQLITE = "androidx.sqlite."
        private const val SQLITE = "android.database.sqlite."

        /** Where frames are kept from: Settee, Room and SQLite. */
        val KEPT_PACKAGES = listOf(SETTEE, ROOM, ANDROIDX_SQLITE, SQLITE)

        private const val MILLIS = 1_000L
        private const val NONE = "none"
        private const val COROUTINES = "kotlinx.coroutines."
        private const val MOST_THREADS = 16
        private const val MOST_FRAMES = 24

        /** The kinds of pool thread whose statement a sample carries: the others aren't running one. */
        private val WITH_STATEMENT = setOf(Kind.SQL, Kind.CONNECTION)
        private val POOL = Regex("""arch_disk_io_\d+""")

        /** Every name [SampledThread.reportedName] can give. */
        val SAMPLED_THREAD_NAME = Regex(
            listOf(
                ALL_SECONDS.joinToString("|") { tag(it) },
                listOf(MAIN, POOL.pattern, OTHER_THREAD).joinToString("|"),
                Kind.entries.joinToString("|") { it.tag },
            ).joinToString(" ") { "($it)" },
        )

        fun tag(atSeconds: Int) = "db-${atSeconds}s"

        /** Every thread but the one asking, which is the sampler's own. */
        fun allThreads(): List<Stack> {
            val self = Thread.currentThread()
            return Thread.getAllStackTraces().filterKeys { it !== self }.map { (thread, frames) ->
                Stack(thread.name, thread.state, frames)
            }
        }

        /**
         * The threads of [stacks] worth keeping, [atSeconds] after the journey began, each with its [Kind], and a
         * pool thread running SQL or waiting for a connection with what [statements] says it started.
         */
        fun sample(
            atSeconds: Int,
            stacks: List<Stack>,
            statements: (threadName: String) -> String? = NO_STATEMENTS,
        ): Sample {
            val kept = stacks.mapNotNull { stack ->
                val pool = POOL.matches(stack.name)
                val name = when {
                    pool -> stack.name
                    stack.name == MAIN -> MAIN
                    stack.frames.any { it.isKept() } -> OTHER_THREAD
                    else -> return@mapNotNull null
                }
                val kind = classify(stack.state, stack.frames)
                val statement = if (pool && kind in WITH_STATEMENT) statements(stack.name) else null
                SampledThread(name, stack.state, kind, trimmed(stack.frames), statement)
            }
            val ordered = kept.filter { POOL.matches(it.name) }.sortedBy { it.name } +
                kept.filter { it.name == MAIN } +
                kept.filter { it.name == OTHER_THREAD }
            return Sample(atSeconds, ordered.take(MOST_THREADS))
        }

        /** [frames] cut to those of [KEPT_PACKAGES] and the top coroutine frame, in their order. */
        private fun trimmed(frames: Array<StackTraceElement>): List<StackTraceElement> {
            val topCoroutine = frames.firstOrNull { it.className.startsWith(COROUTINES) }
            return frames.filter { it.isKept() || it === topCoroutine }.take(MOST_FRAMES)
        }

        private fun StackTraceElement.isKept() = KEPT_PACKAGES.any { className.startsWith(it) }

        /**
         * What a thread in [state] with [frames], top first, is doing. By Android's own SQLite frames,
         * which R8 never renames, Room's, whose names the release build keeps, and otherwise by package,
         * which it keeps for the coroutine library and Kotlin's (proguard-rules.pro).
         */
        fun classify(state: Thread.State, frames: Array<StackTraceElement>): Kind {
            val top = frames.firstOrNull()
            return when {
                top != null && top.isNativeSql() -> Kind.SQL
                // The main thread waits for work in native code, so it reads as running.
                top != null && top.className == MESSAGE_QUEUE && top.methodName == POLL -> Kind.IDLE
                state == Thread.State.RUNNABLE || state == Thread.State.NEW -> Kind.OTHER
                else -> waitingFor(frames)
            }
        }

        /** What a thread that's blocked or parked, with [frames], is waiting for. */
        private fun waitingFor(frames: Array<StackTraceElement>): Kind {
            // The first frame that isn't the JVM's or the coroutine library's waiting is what asked to wait.
            val asking = frames.firstOrNull { !it.isWaitMachinery() }?.className.orEmpty()
            return when {
                frames.any { it.className == POOL_CLASS && it.methodName == WAIT_FOR_CONNECTION } ->
                    if (frames.any { it.isWrite() }) Kind.WRITER else Kind.CONNECTION
                ROOM_WRITER_WAITS.any { asking.startsWith(it) } -> Kind.WRITER
                asking.startsWith(SCHEDULER) -> Kind.IDLE
                frames.any { it.className == THREAD_POOL && it.methodName == GET_TASK } -> Kind.IDLE
                else -> Kind.OTHER
            }
        }

        private const val POOL_CLASS = "${SQLITE}SQLiteConnectionPool"
        private const val SESSION = "${SQLITE}SQLiteSession"
        private const val STATEMENT = "${SQLITE}SQLiteStatement"
        private const val WAIT_FOR_CONNECTION = "waitForConnection"
        private const val SCHEDULER = "kotlinx.coroutines.scheduling."
        private const val MESSAGE_QUEUE = "android.os.MessageQueue"
        private const val POLL = "nativePollOnce"
        private const val THREAD_POOL = "java.util.concurrent.ThreadPoolExecutor"
        private const val GET_TASK = "getTask"

        /**
         * Room's locks, and its syncing of invalidation, which waits for the writer: the only Room frames
         * that put a parked thread down as waiting for it. Any other, such as a transaction parked in
         * `runBlocking` on its own thread, already holds the writer, and is [Kind.OTHER]: that thread is
         * what the others wait on, not one waiting.
         */
        private val ROOM_WRITER_WAITS = listOf(
            "${ROOM}concurrent.",
            "${ROOM}InvalidationTracker",
            "${ROOM}TriggerBasedInvalidationTracker",
        )

        /** What the JVM and the coroutine library wait with, so the frame above is the one that asked. */
        private val WAIT_MACHINERY = listOf("java.", "javax.", "sun.", "jdk.", "dalvik.", "libcore.", "kotlin.")

        // Android's SQLite takes the writer, its primary connection, for a transaction and for a write
        // outside one; a read takes any other connection.
        private val WRITES = setOf(
            "executeForChangedRowCount",
            "executeForLastInsertedRowId",
            "execute",
        )

        private fun StackTraceElement.isWaitMachinery() = WAIT_MACHINERY.any { className.startsWith(it) } ||
            (className.startsWith(COROUTINES) && !className.startsWith(SCHEDULER))

        private fun StackTraceElement.isNativeSql() =
            (className.startsWith(SQLITE) || className.startsWith(ANDROIDX_SQLITE)) &&
                methodName.startsWith("native") &&
                ("Execute" in methodName || "Step" in methodName || "step" in methodName)

        private fun StackTraceElement.isWrite() = when {
            !className.startsWith(SQLITE) -> false
            methodName.startsWith("beginTransaction") -> true
            // Compiling a statement asks for the writer unless it's a SELECT, and Room's compatibility
            // driver compiles only its writes: its reads go through a cursor (SQLiteQuery).
            className == STATEMENT && methodName == "<init>" -> true
            else -> className == SESSION && methodName in WRITES
        }
    }
}
