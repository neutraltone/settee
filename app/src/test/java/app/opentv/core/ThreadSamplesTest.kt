/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import app.opentv.core.ThreadSamples.Kind
import app.opentv.core.ThreadSamples.Stack
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test

/**
 * The samples of Settee's threads a slow Back from a player takes (#799): what each thread is put down
 * as, from canned stacks as Android and Room 2.8 draw them, which threads and frames are kept, and when
 * samples are taken, on a fake scheduler.
 */
class ThreadSamplesTest {

    /** When a Back from a player is sampled: the times the run tests below arrange. */
    private val backTimes = JourneyTimer.Journey.BACK_FROM_PLAYER.sampledAt

    // Canned stacks, top first, as Thread.getAllStackTraces gives them.

    private val writerWait = frames(
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.locks.LockSupport.park",
        "android.database.sqlite.SQLiteConnectionPool.waitForConnection",
        "android.database.sqlite.SQLiteConnectionPool.acquireConnection",
        "android.database.sqlite.SQLiteSession.acquireConnection",
        "android.database.sqlite.SQLiteSession.beginTransactionUnchecked",
        "android.database.sqlite.SQLiteSession.beginTransaction",
        "android.database.sqlite.SQLiteDatabase.beginTransaction",
        "android.database.sqlite.SQLiteDatabase.beginTransactionNonExclusive",
        "androidx.sqlite.db.framework.FrameworkSQLiteDatabase.beginTransactionNonExclusive",
        "androidx.room.RoomDatabase.internalBeginTransaction",
        "app.opentv.data.repo.EpgRepository.writeBatch",
        "kotlinx.coroutines.DispatchedTask.run",
        "java.util.concurrent.ThreadPoolExecutor.runWorker",
        "java.lang.Thread.run",
    )

    private val roomLockWait = frames(
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.locks.LockSupport.parkNanos",
        "kotlinx.coroutines.BlockingCoroutine.joinBlocking",
        "kotlinx.coroutines.BuildersKt.runBlocking",
        "androidx.room.InvalidationTracker.syncBlocking",
        "androidx.room.RoomDatabase.internalBeginTransaction",
        "app.opentv.data.db.ChannelDao.replaceCatalogue",
        "java.lang.Thread.run",
    )

    private val readerWait = frames(
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.locks.LockSupport.park",
        "android.database.sqlite.SQLiteConnectionPool.waitForConnection",
        "android.database.sqlite.SQLiteConnectionPool.acquireConnection",
        "android.database.sqlite.SQLiteSession.acquireConnection",
        "android.database.sqlite.SQLiteSession.executeForCursorWindow",
        "android.database.sqlite.SQLiteQuery.fillWindow",
        "androidx.room.util.DBUtil.query",
        "app.opentv.data.db.MovieDao_Impl.byId",
        "java.lang.Thread.run",
    )

    private val compilingWrite = frames(
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.locks.LockSupport.park",
        "android.database.sqlite.SQLiteConnectionPool.waitForConnection",
        "android.database.sqlite.SQLiteConnectionPool.acquireConnection",
        "android.database.sqlite.SQLiteSession.acquireConnection",
        "android.database.sqlite.SQLiteSession.prepare",
        "android.database.sqlite.SQLiteProgram.<init>",
        "android.database.sqlite.SQLiteStatement.<init>",
        "android.database.sqlite.SQLiteDatabase.compileStatement",
        "androidx.sqlite.db.framework.FrameworkSQLiteDatabase.compileStatement",
        "app.opentv.data.db.ProgrammeDao_Impl.insertAll",
        "java.lang.Thread.run",
    )

    // A coroutine transaction holds the writer on a thread of its own, parked in runBlocking while its
    // block is suspended.
    private val holdingTransaction = frames(
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.locks.LockSupport.parkNanos",
        "kotlinx.coroutines.BlockingCoroutine.joinBlocking",
        "kotlinx.coroutines.BuildersKt__BuildersKt.runBlocking",
        "kotlinx.coroutines.BuildersKt.runBlocking",
        "androidx.room.RoomDatabaseKt__RoomDatabase_androidKt\$startTransactionCoroutine\$2\$1\$1.run",
        "java.util.concurrent.ThreadPoolExecutor.runWorker",
        "java.lang.Thread.run",
    )

    private val runningSql = frames(
        "android.database.sqlite.SQLiteConnection.nativeExecuteForChangedRowCount",
        "android.database.sqlite.SQLiteConnection.executeForChangedRowCount",
        "android.database.sqlite.SQLiteSession.executeForChangedRowCount",
        "androidx.room.EntityInsertAdapter.insert",
        "app.opentv.data.db.ProgrammeDao_Impl.insertAll",
        "java.lang.Thread.run",
    )

    private val idlePool = frames(
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.locks.LockSupport.park",
        "java.util.concurrent.LinkedBlockingQueue.take",
        "java.util.concurrent.ThreadPoolExecutor.getTask",
        "java.util.concurrent.ThreadPoolExecutor.runWorker",
        "java.lang.Thread.run",
    )

    private val idleWorker = frames(
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.locks.LockSupport.parkNanos",
        "kotlinx.coroutines.scheduling.CoroutineScheduler\$Worker.park",
        "kotlinx.coroutines.scheduling.CoroutineScheduler\$Worker.runWorker",
        "kotlinx.coroutines.scheduling.CoroutineScheduler\$Worker.run",
    )

    private val idleMain = frames(
        "android.os.MessageQueue.nativePollOnce",
        "android.os.MessageQueue.next",
        "android.os.Looper.loop",
        "android.app.ActivityThread.main",
    )

    private val parsingGuide = frames(
        "java.lang.String.indexOf",
        "app.opentv.data.remote.XmltvParser.parse",
        "kotlinx.coroutines.internal.ScopeCoroutine.afterResume",
        "kotlinx.coroutines.DispatchedTask.run",
        "kotlinx.coroutines.scheduling.CoroutineScheduler\$Worker.run",
    )

    private val playing = frames(
        "java.lang.Object.wait",
        "androidx.media3.exoplayer.ExoPlayerImplInternal.doSomeWork",
        "android.os.Handler.dispatchMessage",
        "android.os.Looper.loop",
        "android.os.HandlerThread.run",
    )

    @Test
    fun `a thread waiting for SQLite's writer is put down as waiting for the writer`() {
        assertThat(ThreadSamples.classify(Thread.State.WAITING, writerWait)).isEqualTo(Kind.WRITER)
    }

    @Test
    fun `a thread waiting in Room's lock to sync invalidation is put down as waiting for the writer`() {
        assertThat(ThreadSamples.classify(Thread.State.TIMED_WAITING, roomLockWait)).isEqualTo(Kind.WRITER)
    }

    @Test
    fun `a write outside a transaction waiting to compile its statement is waiting for the writer`() {
        assertThat(ThreadSamples.classify(Thread.State.WAITING, compilingWrite)).isEqualTo(Kind.WRITER)
    }

    @Test
    fun `a transaction parked on its own thread holds the writer rather than waiting for it`() {
        assertThat(ThreadSamples.classify(Thread.State.TIMED_WAITING, holdingTransaction)).isEqualTo(Kind.OTHER)
    }

    @Test
    fun `a reader waiting for a connection is put down as waiting for a connection`() {
        assertThat(ThreadSamples.classify(Thread.State.WAITING, readerWait)).isEqualTo(Kind.CONNECTION)
    }

    @Test
    fun `a thread inside a native SQLite execute is put down as running SQL`() {
        assertThat(ThreadSamples.classify(Thread.State.RUNNABLE, runningSql)).isEqualTo(Kind.SQL)
    }

    @Test
    fun `pool threads, coroutine workers and the main thread waiting for work are idle`() {
        assertThat(ThreadSamples.classify(Thread.State.WAITING, idlePool)).isEqualTo(Kind.IDLE)
        assertThat(ThreadSamples.classify(Thread.State.TIMED_WAITING, idleWorker)).isEqualTo(Kind.IDLE)
        assertThat(ThreadSamples.classify(Thread.State.RUNNABLE, idleMain)).isEqualTo(Kind.IDLE)
    }

    @Test
    fun `anything else is other`() {
        assertThat(ThreadSamples.classify(Thread.State.RUNNABLE, parsingGuide)).isEqualTo(Kind.OTHER)
        assertThat(ThreadSamples.classify(Thread.State.WAITING, playing)).isEqualTo(Kind.OTHER)
    }

    @Test
    fun `a sample keeps Room's pool, the main thread and threads in the database or Settee, and counts the pool`() {
        val sample = ThreadSamples.sample(
            atSeconds = 3,
            listOf(
                Stack("arch_disk_io_0", Thread.State.WAITING, writerWait),
                Stack("arch_disk_io_1", Thread.State.WAITING, writerWait),
                Stack("arch_disk_io_2", Thread.State.RUNNABLE, runningSql),
                Stack("arch_disk_io_3", Thread.State.WAITING, idlePool),
                Stack("main", Thread.State.RUNNABLE, idleMain),
                Stack("DefaultDispatcher-worker-4", Thread.State.RUNNABLE, parsingGuide),
                Stack("OkHttp https://user:pass@example.com/get.php", Thread.State.WAITING, playing),
                Stack("ExoPlayer:Playback", Thread.State.WAITING, playing),
            ),
        )

        assertThat(sample.tag).isEqualTo("db-3s")
        assertThat(sample.summary).isEqualTo("writer:2,sql:1,idle:1")
        assertThat(sample.threads.map { it.name to it.kind }).containsExactly(
            "arch_disk_io_0" to Kind.WRITER,
            "arch_disk_io_1" to Kind.WRITER,
            "arch_disk_io_2" to Kind.SQL,
            "arch_disk_io_3" to Kind.IDLE,
            "main" to Kind.IDLE,
            "thread" to Kind.OTHER,
        ).inOrder()
    }

    @Test
    fun `a pool with no threads yet says none`() {
        val sample = ThreadSamples.sample(10, listOf(Stack("main", Thread.State.RUNNABLE, idleMain)))

        assertThat(sample.tag).isEqualTo("db-10s")
        assertThat(sample.summary).isEqualTo("none")
    }

    @Test
    fun `a kept stack holds only frames of Settee, Room and SQLite, and the top coroutine frame`() {
        val sample = ThreadSamples.sample(3, listOf(Stack("arch_disk_io_0", Thread.State.WAITING, writerWait)))

        assertThat(sample.threads.single().frames.map { "${it.className}.${it.methodName}" }).containsExactly(
            "android.database.sqlite.SQLiteConnectionPool.waitForConnection",
            "android.database.sqlite.SQLiteConnectionPool.acquireConnection",
            "android.database.sqlite.SQLiteSession.acquireConnection",
            "android.database.sqlite.SQLiteSession.beginTransactionUnchecked",
            "android.database.sqlite.SQLiteSession.beginTransaction",
            "android.database.sqlite.SQLiteDatabase.beginTransaction",
            "android.database.sqlite.SQLiteDatabase.beginTransactionNonExclusive",
            "androidx.sqlite.db.framework.FrameworkSQLiteDatabase.beginTransactionNonExclusive",
            "androidx.room.RoomDatabase.internalBeginTransaction",
            "app.opentv.data.repo.EpgRepository.writeBatch",
            "kotlinx.coroutines.DispatchedTask.run",
        ).inOrder()
        val coroutines = ThreadSamples.sample(3, listOf(Stack("main", Thread.State.RUNNABLE, parsingGuide)))
        assertThat(coroutines.threads.single().frames.map { it.methodName })
            .containsExactly("parse", "afterResume").inOrder()
    }

    @Test
    fun `a Back still waiting at 3 s takes one sample, and at 10 s a second`() {
        val scheduler = FakeScheduler()
        var sampled = 0
        val samples = ThreadSamples(on = { true }, threads = {
            sampled++
            listOf(pool())
        }, scheduler = scheduler)

        val run = samples.start(backTimes)
        scheduler.advance(2_999)
        assertThat(sampled).isEqualTo(0)
        scheduler.advance(1)
        assertThat(sampled).isEqualTo(1)
        scheduler.advance(7_000)

        assertThat(run.stop().map { it.tag }).containsExactly("db-3s", "db-10s").inOrder()
    }

    @Test
    fun `a Back that draws before 3 s takes none`() {
        val scheduler = FakeScheduler()
        var sampled = 0
        val samples = ThreadSamples(on = { true }, threads = {
            sampled++
            listOf(pool())
        }, scheduler = scheduler)

        val run = samples.start(backTimes)
        scheduler.advance(2_000)
        assertThat(run.stop()).isEmpty()
        scheduler.advance(20_000)

        assertThat(sampled).isEqualTo(0)
        assertThat(scheduler.pending).isEqualTo(0)
    }

    @Test
    fun `a return stopped between samples takes no more`() {
        val scheduler = FakeScheduler()
        var sampled = 0
        val samples = ThreadSamples(on = { true }, threads = {
            sampled++
            listOf(pool())
        }, scheduler = scheduler)

        val run = samples.start(backTimes)
        scheduler.advance(5_000)
        assertThat(run.stop().map { it.tag }).containsExactly("db-3s")
        scheduler.advance(20_000)

        assertThat(sampled).isEqualTo(1)
        assertThat(run.stop().map { it.tag }).containsExactly("db-3s")
    }

    @Test
    fun `with crash reports off, no thread is sampled`() {
        val scheduler = FakeScheduler()
        var on = false
        var sampled = 0
        val samples = ThreadSamples(on = { on }, threads = {
            sampled++
            listOf(pool())
        }, scheduler = scheduler)

        val off = samples.start(backTimes)
        scheduler.advance(20_000)
        assertThat(off.stop()).isEmpty()

        // Turned off while a return waits: what's left isn't taken either.
        on = true
        val turnedOff = samples.start(backTimes)
        on = false
        scheduler.advance(20_000)

        assertThat(turnedOff.stop()).isEmpty()
        assertThat(sampled).isEqualTo(0)
    }

    @Test
    fun `sampling runs on its own thread, never the one that asked`() {
        val asked = Thread.currentThread()
        val ranOn = arrayOfNulls<Thread>(1)
        val done = CountDownLatch(1)

        ThreadSamples.Scheduler.background.after(0) {
            ranOn[0] = Thread.currentThread()
            done.countDown()
        }

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(ranOn[0]).isNotSameInstanceAs(asked)
        assertThat(ranOn[0]!!.isDaemon).isTrue()
    }

    @Test
    fun `the real thread source leaves out the thread taking the sample and keeps its names`() {
        val stacks = ThreadSamples.allThreads()

        assertThat(stacks.map { it.name }).doesNotContain(Thread.currentThread().name)
    }

    private fun pool() = Stack("arch_disk_io_0", Thread.State.WAITING, writerWait)

    /** A scheduler on a fake clock: tasks run on the test's thread as [advance] passes them. */
    private class FakeScheduler : ThreadSamples.Scheduler {
        private var now = 0L
        private val tasks = mutableListOf<Pair<Long, () -> Unit>>()
        val pending get() = tasks.size

        override fun after(millis: Long, task: () -> Unit): ThreadSamples.Cancel {
            val entry = (now + millis) to task
            tasks += entry
            return ThreadSamples.Cancel { tasks.remove(entry) }
        }

        fun advance(millis: Long) {
            now += millis
            while (true) {
                val due = tasks.filter { it.first <= now }.minByOrNull { it.first } ?: return
                tasks.remove(due)
                due.second()
            }
        }
    }

    private companion object {
        fun frames(vararg names: String): Array<StackTraceElement> = names.mapIndexed { i, name ->
            StackTraceElement(name.substringBeforeLast('.'), name.substringAfterLast('.'), null, 100 + i)
        }.toTypedArray()
    }
}
