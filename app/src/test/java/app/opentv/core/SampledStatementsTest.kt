/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import app.opentv.core.ThreadSamples.Stack
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.db.StatementRecorder
import app.opentv.data.model.ChannelHiddenChange
import com.google.common.truth.Truth.assertThat
import io.sentry.SentryEvent
import java.util.Collections
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A slow Back's samples name the statement each of Room's pool threads started (#820): its fixed SQL,
 * recorded as Room runs it on a real database, and never the values bound to it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SampledStatementsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val statements = StatementRecorder()
    private val pool = Executors.newSingleThreadExecutor { Thread(it, POOL_THREAD) }
    private val db = Room.inMemoryDatabaseBuilder(context, OpenTvDatabase::class.java)
        .openHelperFactory(statements.factory())
        .setQueryExecutor(pool)
        .setTransactionExecutor(pool)
        .build()

    @After
    fun close() {
        db.close()
        pool.shutdownNow()
    }

    private val inSql = frames(
        "android.database.sqlite.SQLiteConnection.nativeExecuteForCursorWindow",
        "android.database.sqlite.SQLiteConnection.executeForCursorWindow",
        "kotlinx.coroutines.DispatchedTask.run",
    )

    private val waitingForReader = frames(
        "jdk.internal.misc.Unsafe.park",
        "android.database.sqlite.SQLiteConnectionPool.waitForConnection",
        "android.database.sqlite.SQLiteSession.executeForCursorWindow",
    )

    private val parked = frames(
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.ThreadPoolExecutor.getTask",
    )

    private fun frames(vararg names: String) = names.mapIndexed { line, name ->
        StackTraceElement(name.substringBeforeLast('.'), name.substringAfterLast('.'), null, line + 1)
    }.toTypedArray()

    @Test
    fun `a pool thread in sql carries the statement it started, without its bound values`() {
        runBlocking { db.channels().hiddenChange(BOUND, "stream-77") }

        val sample = ThreadSamples.sample(
            3,
            listOf(Stack(POOL_THREAD, Thread.State.RUNNABLE, inSql)),
            statements::last,
        )

        val thread = sample.threads.single()
        assertThat(thread.kind).isEqualTo(ThreadSamples.Kind.SQL)
        assertThat(thread.statement)
            .isEqualTo("SELECT * FROM channel_hidden_changes WHERE source = ? AND streamId = ?")
        val everything = listOf(sample.tag, sample.summary, thread.name, thread.reportedName(sample)) +
            sample.statements().flatMap { (name, sql) -> listOf(name, sql) } +
            thread.frames.map { it.toString() }
        assertThat(everything.filter { BOUND in it }).isEmpty()
    }

    @Test
    fun `a pool thread waiting for a connection carries the statement it asked for`() {
        runBlocking { db.channels().hiddenChange(BOUND, "stream-77") }

        val sample = ThreadSamples.sample(
            3,
            listOf(Stack(POOL_THREAD, Thread.State.WAITING, waitingForReader)),
            statements::last,
        )

        assertThat(sample.threads.single().kind).isEqualTo(ThreadSamples.Kind.CONNECTION)
        assertThat(sample.threads.single().statement).startsWith("SELECT * FROM channel_hidden_changes")
    }

    @Test
    fun `other kinds of pool thread, and threads outside the pool, carry no statement`() {
        runBlocking { db.channels().hiddenChange(BOUND, "stream-77") }
        val always: (String) -> String? = { "SELECT 1" }

        val sample = ThreadSamples.sample(
            3,
            listOf(
                Stack(POOL_THREAD, Thread.State.WAITING, parked),
                Stack("main", Thread.State.RUNNABLE, inSql),
                Stack("DefaultDispatcher-worker-1", Thread.State.RUNNABLE, inSql),
            ),
            always,
        )

        assertThat(sample.threads.map { it.kind })
            .containsExactly(ThreadSamples.Kind.IDLE, ThreadSamples.Kind.SQL, ThreadSamples.Kind.SQL)
        assertThat(sample.threads.map { it.statement }).containsExactly(null, null, null)
    }

    @Test
    fun `a thread that has started no statement carries none`() {
        val sample = ThreadSamples.sample(
            3,
            listOf(Stack("arch_disk_io_9", Thread.State.RUNNABLE, inSql)),
            statements::last,
        )

        assertThat(sample.threads.single().statement).isNull()
    }

    @Test
    fun `every statement Room runs passes the scrubber as a statement`() {
        val heard = Collections.synchronizedSet(linkedSetOf<String>())
        val file = "sampled-statements-test.db"
        context.deleteDatabase(file)
        val onFile = Room.databaseBuilder(context, OpenTvDatabase::class.java, file)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .setQueryCallback({ sql, _ -> heard += sql }, Runnable::run)
            .build()
        try {
            runBlocking {
                val live = onFile.livePlayback()
                live.observeChannel(BOUND, "stream-77").first()
                onFile.channels().upsertHiddenChange(ChannelHiddenChange(BOUND, "stream-77", true, 1L))
                onFile.channels().hiddenChange(BOUND, "stream-77")
                onFile.channels().setHidden(1L, "stream-77", hidden = true)
                live.observeChannel(BOUND, "stream-77").first()
            }
        } finally {
            onFile.close()
            context.deleteDatabase(file)
        }

        // The query callback also names setTransactionSuccessful(), which isn't SQL and never reaches the recorder.
        val dropped = heard.filter { it != "TRANSACTION SUCCESSFUL" }.filter { sql ->
            val event = SentryEvent().apply {
                contexts[CrashScrubbing.STATEMENTS_CONTEXT] = mapOf("db-3s $POOL_THREAD sql" to sql)
            }
            val scrubbed = CrashScrubbing.event(event, installId = null, screen = null)
            scrubbed.contexts[CrashScrubbing.STATEMENTS_CONTEXT] == null
        }
        assertThat(heard.size).isAtLeast(MANY)
        assertThat(dropped).isEmpty()
    }

    private companion object {
        const val POOL_THREAD = "arch_disk_io_7"

        /** A value bound to the query, standing for a Source's name: it must never reach a sample. */
        const val BOUND = "Bound Source Name"

        /** Room's own statements as well as the workload's: creating, triggers, invalidation. */
        const val MANY = 20
    }
}
