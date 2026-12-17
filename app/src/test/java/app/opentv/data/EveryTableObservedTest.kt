/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data

import android.app.Application
import app.opentv.PANEL_SOURCE
import app.opentv.TestCatalog
import app.opentv.TestGraph
import app.opentv.data.repo.CatalogueRefresh
import app.opentv.testing
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Room is kept observing every table it knows, whatever else the database holds, and no refresh writes
 * before it is, so a screen's first read never waits behind a long write (#844).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EveryTableObservedTest {

    @get:Rule
    val graph = TestGraph(name = "every-table-observed")

    private val catalogue = TestCatalog(graph.app, graph.database, dispatchers = graph.graph.dispatchers) { 0L }

    @After
    fun close() {
        catalogue.close()
    }

    @Test
    fun `a refresh starts nothing until every table is observed`() = testing {
        graph.database.sources().insert(PANEL_SOURCE)
        val observed = CompletableDeferred<Unit>()
        val refresh = catalogue.refresh(everyTableObserved = { observed.await() })

        val running = launch(graph.graph.dispatchers.default) { refresh.refresh(CatalogueRefresh.Trigger.Periodic) }
        withContext(Dispatchers.Default) { graph.awaitIdle() }
        assertThat(asked()).isEmpty()

        observed.complete(Unit)
        running.join()
        assertThat(asked()).isNotEmpty()
    }

    @Test
    fun `a table Room doesn't know, such as a migration's leftover, doesn't stop the rest being observed`() = testing {
        val db = graph.database
        db.openHelper.writableDatabase.execSQL("CREATE TABLE movies_new (id INTEGER PRIMARY KEY)")
        val observed = CompletableDeferred<Unit>()

        val observing = launch(Dispatchers.IO) { db.observeEveryTable { observed.complete(Unit) } }
        val done = withTimeoutOrNull(WAIT_MILLIS) { observed.await() }
        observing.cancel()

        assertThat(done).isNotNull()
    }

    /** A copy, read under its lock: the refresh's background lookups may still be adding to it. */
    private fun asked(): List<String> = catalogue.panel.asked.let { synchronized(it) { it.toList() } }

    private companion object {
        const val WAIT_MILLIS = 5_000L
    }
}
