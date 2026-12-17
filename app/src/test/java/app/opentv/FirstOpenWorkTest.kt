/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.core.StatusBus
import app.opentv.sync.NasSync
import com.google.common.truth.Truth.assertThat
import java.net.ConnectException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Test

class FirstOpenWorkTest {

    private val ran = mutableListOf<String>()

    private fun work(
        nasAutoSync: Boolean,
        syncNas: suspend () -> Unit = { ran += "nas" },
        catchUpNormaliser: suspend () -> Unit = { ran += "normaliser" },
    ) = FirstOpenWork(
        nasAutoSync = nasAutoSync,
        syncNas = {
            syncNas()
            SYNCED
        },
        catchUpNormaliser = catchUpNormaliser,
        launchRefresh = { ran += "refresh" },
        syncingNas = SYNCING,
    )

    @After
    fun clearStatus() = StatusBus.set(null)

    @Test
    fun `the launch's NAS sync, catch-up and refresh wait until every table is observed`() = runTest {
        val observed = CompletableDeferred<Unit>()
        val running = launch { work(nasAutoSync = true).run(everyTableObserved = { observed.await() }) }
        runCurrent()
        assertThat(ran).isEmpty()

        observed.complete(Unit)
        running.join()
        assertThat(ran).containsExactly("nas", "normaliser", "refresh")
    }

    @Test
    fun `the NAS sync says so in the corner while it runs, and takes it down after, even when it fails`() = runTest {
        var shownWhileSyncing: String? = null
        work(nasAutoSync = true, syncNas = { shownWhileSyncing = StatusBus.message.value }).run()

        assertThat(shownWhileSyncing).isEqualTo(SYNCING)
        assertThat(StatusBus.message.value).isNull()

        work(nasAutoSync = true, syncNas = { error("The share went away") }).run()

        assertThat(StatusBus.message.value).isNull()
    }

    @Test
    fun `a refresh that finishes during the NAS sync leaves the sync's line up`() = runTest {
        val refreshed = CompletableDeferred<Unit>()
        var shownAfterRefresh: String? = null
        FirstOpenWork(
            nasAutoSync = true,
            syncNas = {
                refreshed.await()
                shownAfterRefresh = StatusBus.message.value
                SYNCED
            },
            catchUpNormaliser = {},
            launchRefresh = {
                StatusBus.during("Refreshing your channels") { yield() }
                refreshed.complete(Unit)
            },
            syncingNas = SYNCING,
        ).run()

        assertThat(shownAfterRefresh).isEqualTo(SYNCING)
    }

    @Test
    fun `with NAS auto-sync off, opening the app leaves the NAS alone`() = runTest {
        work(nasAutoSync = false).run()

        assertThat(ran).containsExactly("normaliser", "refresh")
    }

    @Test
    fun `with NAS auto-sync on, opening the app syncs the NAS too`() = runTest {
        work(nasAutoSync = true).run()

        assertThat(ran).containsExactly("nas", "normaliser", "refresh")
    }

    @Test
    fun `what waits for the launch work starts once all of it is done, even a part that failed`() = runTest {
        work(
            nasAutoSync = true,
            syncNas = {
                delay(1_000)
                ran += "nas"
            },
            catchUpNormaliser = { error("The normaliser broke") },
        ).run(afterwards = { ran += "afterwards" })

        assertThat(ran).containsExactly("refresh", "nas", "afterwards").inOrder()
    }

    @Test
    fun `a NAS sync that fails at launch is logged rather than dropped`() = runTest {
        val logged = mutableListOf<String>()
        FirstOpenWork(
            nasAutoSync = true,
            syncNas = { NasSync.Result.Failed(ConnectException()) },
            catchUpNormaliser = {},
            launchRefresh = {},
            failed = { step, _ -> logged += step },
            syncingNas = SYNCING,
        ).run()

        assertThat(logged).containsExactly("NAS sync")
    }

    @Test
    fun `the launch refresh starts only once the normaliser has caught up`() = runTest {
        work(
            nasAutoSync = false,
            catchUpNormaliser = {
                yield()
                ran += "normaliser"
            },
        ).run()

        assertThat(ran).containsExactly("normaliser", "refresh").inOrder()
    }

    @Test
    fun `a catalogue that fails to catch up doesn't stop the NAS sync`() = runTest {
        val failing = work(
            nasAutoSync = true,
            syncNas = {
                yield()
                ran += "nas"
            },
            catchUpNormaliser = { error("database unavailable") },
        )

        failing.run()

        assertThat(ran).contains("nas")
    }

    @Test
    fun `a catalogue that fails to catch up still gets its launch refresh, and nothing reaches the app`() = runTest {
        val escaped = mutableListOf<Throwable>()
        val failing = work(nasAutoSync = false, catchUpNormaliser = { error("database full") })

        withContext(CoroutineExceptionHandler { _, t -> escaped += t }) { failing.run() }

        assertThat(ran).containsExactly("refresh")
        assertThat(escaped).isEmpty()
    }

    @Test
    fun `a launch refresh that fails doesn't reach the app`() = runTest {
        val escaped = mutableListOf<Throwable>()
        val failing = FirstOpenWork(
            nasAutoSync = false,
            syncNas = { SYNCED },
            catchUpNormaliser = { ran += "normaliser" },
            launchRefresh = { error("database full") },
            syncingNas = SYNCING,
        )

        withContext(CoroutineExceptionHandler { _, t -> escaped += t }) { failing.run() }

        assertThat(ran).containsExactly("normaliser")
        assertThat(escaped).isEmpty()
    }

    private companion object {
        const val SYNCING = "Syncing with your other devices"
        val SYNCED = NasSync.Result.Success(merged = 0, peers = 0)
    }
}
