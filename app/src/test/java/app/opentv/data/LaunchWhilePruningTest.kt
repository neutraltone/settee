/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data

import android.app.Application
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteStatement
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import app.opentv.TestGraph
import app.opentv.data.model.Profile
import app.opentv.data.model.Programme
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.testing
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The launch's guide pass prunes old programmes while the first screen waits for the Profiles and the
 * sources (MainActivity draws only the background until both are read). On the Fire TV Stick that
 * prune took a minute (#844): the first screen mustn't wait for it. Through the app's own graph, so
 * it's the graph's wiring that keeps every table observed, not a copy of it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LaunchWhilePruningTest {

    private val pruning = CountDownLatch(1)

    // Held, not a plain latch: the prune waits on one of the graph's threads (ADR 0008).
    private val finishPrune = TestGraph.Held()

    @get:Rule
    val graph =
        TestGraph(name = "launch-while-pruning", openHelperFactory = HoldingPrune(FrameworkSQLiteOpenHelperFactory()))

    @After
    fun release() {
        finishPrune.release()
    }

    @Test
    fun `the first screen's Profiles and sources are read while old programmes are pruned`() = testing {
        val db = graph.database
        db.profiles().insert(Profile(name = "Me"))
        db.sources().insert(Source(name = "Provider", kind = SourceKind.M3U, url = "https://example.com/list.m3u"))
        db.programmes().insertOrReplace(
            listOf(
                Programme(
                    feedId = 1,
                    epgChannelId = "channel.uk",
                    startUtcMillis = 0L,
                    endUtcMillis = HOUR,
                    title = "Long gone",
                ),
            ),
        )
        graph.awaitIdle()

        val prune = async(Dispatchers.IO) { db.guideRefresh().deleteEndedBefore(DAY) }
        assertThat(pruning.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue()

        val firstScreen = withTimeoutOrNull(WAIT_SECONDS * 1_000) {
            db.profiles().observeAll().first() to db.sources().observeAll().first()
        }
        finishPrune.release()
        prune.await()

        assertThat(firstScreen).isNotNull()
    }

    /** Holds the launch's prune part-way, as a minute of the Stick's storage did, until [finishPrune]. */
    private inner class HoldingPrune(private val delegate: SupportSQLiteOpenHelper.Factory) :
        SupportSQLiteOpenHelper.Factory {
        override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
            val helper = delegate.create(configuration)
            return object : SupportSQLiteOpenHelper by helper {
                override val writableDatabase: SupportSQLiteDatabase get() = holding(helper.writableDatabase)
                override val readableDatabase: SupportSQLiteDatabase get() = holding(helper.readableDatabase)
            }
        }

        private fun holding(db: SupportSQLiteDatabase): SupportSQLiteDatabase = object : SupportSQLiteDatabase by db {
            override fun compileStatement(sql: String): SupportSQLiteStatement {
                val statement = db.compileStatement(sql)
                if (!sql.trimStart().startsWith(PRUNE)) return statement
                return object : SupportSQLiteStatement by statement {
                    override fun execute() {
                        hold()
                        statement.execute()
                    }

                    override fun executeUpdateDelete(): Int {
                        hold()
                        return statement.executeUpdateDelete()
                    }
                }
            }
        }

        private fun hold() {
            pruning.countDown()
            finishPrune.await(HOLD_SECONDS)
        }
    }

    private companion object {
        // Whether it's pruned in one statement or in batches.
        const val PRUNE = "DELETE FROM programmes WHERE"
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        const val WAIT_SECONDS = 2L
        const val HOLD_SECONDS = 30L
    }
}
