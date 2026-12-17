/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.ComponentCallbacks2
import app.opentv.core.AppSettings
import app.opentv.core.CrashReports
import app.opentv.core.DailyCap
import app.opentv.core.DeviceState
import app.opentv.core.JourneyTimer
import app.opentv.core.UnfinishedRefreshes
import app.opentv.data.repo.CatalogueRefresh
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A Catalogue Refresh the process dies in is reported once, at the next start, as REFRESH_UNFINISHED
 * (#848, ADR 0010): with the stage it reached, the memory and memory warnings meanwhile, whether the
 * device restarted, and the VPN and storage tags every event carries. A refresh that ends, however it
 * ends, leaves nothing to report. The process dying is the refresh held where it is while the next
 * start, a second marker over the same file, looks; caught by a fake outbox, as [CrashReportsTest] does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UnfinishedRefreshReportsTest {

    @get:Rule
    val testGraph = TestGraph(name = "unfinished-refresh-reports-test")

    private val test = TestCatalog(testGraph.app, testGraph.database, dispatchers = testGraph.graph.dispatchers) {
        1_000_000_000L
    }
    private val db = test.db
    private val panel = test.panel
    private val marker = File(testGraph.app.noBackupFilesDir, "refreshes/unfinished.json")

    private val settings = AppSettings.separate(testGraph.app, "unfinished-refresh-reports-test")
    private val sent = mutableListOf<String>()
    private val reports = CrashReports(
        settings,
        CrashReports.Destination(
            "https://k@sentry.example.org/1",
            CrashReports.Outbox { envelope -> synchronized(sent) { sent += envelope } },
            cap = DailyCap(most = 20),
        ),
        release = "1.12.1",
        environment = "test",
        CrashReports.Freezes(notResponding = { false }),
        background = Runnable::run,
        device = { DeviceState(vpn = "yes", freeStorageBytes = 1_840 * MB, databaseBytes = 260 * MB) },
    ).also { it.start(testGraph.app) }

    private var elapsed = 5_000_000L
    private var wallClock = 1_795_435_200_000L

    /** Free memory, one reading for each time the marker asks, the last kept once they run out. */
    private val memory = ArrayDeque<UnfinishedRefreshes.Memory>()

    init {
        panel.replies[""] = """{"user_info": {"status": "Active"}}"""
        panel.replies["get_live_streams"] = """[{"stream_id": 1, "name": "BBC One"}]"""
        panel.replies["xmltv.php"] = """<?xml version="1.0"?><tv><programme start="20260101100000 +0000" """ +
            """stop="20260101110000 +0000" channel="bbc1"><title>News</title></programme></tv>"""
    }

    @After
    fun close() {
        reports.setOn(false)
        reports.close()
        test.settings.forgetDatabaseRows()
        test.close()
    }

    /**
     * One process's marker, on a device that has started [boots] times. Its writes run as they're asked
     * for, one at a time, so the file is as the refreshes left it once each call returns.
     */
    private fun process(boots: Int? = 13): UnfinishedRefreshes {
        val oneAtATime = Any()
        return UnfinishedRefreshes(
            marker,
            UnfinishedRefreshes.Probe(
                memory = {
                    synchronized(memory) {
                        if (memory.size >
                            1
                        ) {
                            memory.removeFirst()
                        } else {
                            memory.firstOrNull()
                        }
                    }
                },
                elapsed = { elapsed },
                wallClock = { wallClock },
                bootCount = { boots },
            ),
            Executor { synchronized(oneAtATime) { it.run() } },
        )
    }

    private fun sentEvents() = synchronized(sent) { sent.toList() }

    private val catalogueThreads get() = testGraph.graph.dispatchers.default

    @Test
    fun `a refresh the process dies in during the guide is reported once at the next start`() = runBlocking<Unit> {
        reports.setOn(true)
        db.sources().insert(PANEL_SOURCE)
        memory += listOf(free(600), free(150, low = true), free(400))
        val guide = panel.hold("xmltv.php")
        val dying = process(boots = 13)
        val refresh = test.refresh(unfinished = dying)

        withContext(catalogueThreads) {
            val periodic = async { refresh.refresh(CatalogueRefresh.Trigger.Periodic) }
            during(guide) {
                elapsed += 124_000
                dying.trimmed(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                dying.trimmed(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                dying.trimmed(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
                // The process dies here; the device starts again, and Settee 35 minutes later.
                wallClock += 35 * MINUTE
                process(boots = 14).reportLeftover(reports::report)

                val event = sentEvents().single()
                assertThat(event).contains("REFRESH_UNFINISHED")
                assertThat(event).contains("\"trigger\":\"periodic\"")
                assertThat(event).contains("\"stage\":\"guide\"")
                assertThat(event).contains("\"running-s\":\"120\"")
                assertThat(event).contains("\"started-ago-min\":\"40\"")
                assertThat(event).contains("\"guide-s\":\"120\"")
                assertThat(event).contains("\"least-free-mb\":\"150\"")
                assertThat(event).contains("\"low-memory\":\"yes\"")
                assertThat(event).contains("\"trim-running-low\":\"2\"")
                assertThat(event).contains("\"trim-ui-hidden\":\"1\"")
                assertThat(event).contains("\"rebooted\":\"yes\"")
                assertThat(event).contains("\"vpn\":\"yes\"")
                assertThat(event).contains("\"free-storage-mb\":\"1800\"")
                assertThat(event).contains("\"database-mb\":\"300\"")
                assertThat(event).contains("\"channels\":\"0\"")
                assertThat(event).doesNotContain("example.com")
                assertThat(marker.exists()).isFalse()
            }
            guide.release()
            periodic.await()
        }
    }

    @Test
    fun `a refresh that finishes, fails, throws or is cancelled leaves nothing to report`() = runBlocking<Unit> {
        reports.setOn(true)
        db.sources().insert(PANEL_SOURCE)
        val dying = process()

        withContext(catalogueThreads) {
            // Finishes.
            test.refresh(unfinished = dying).refresh(CatalogueRefresh.Trigger.Manual)
            assertThat(marker.exists()).isFalse()

            // Fails: the provider's channels don't load, and the refresh carries on past them.
            panel.replies["get_live_streams"] = "!500"
            val failed = test.refresh(unfinished = dying).refresh(CatalogueRefresh.Trigger.Periodic)
            assertThat(failed.providerProblems).isEqualTo(1)
            assertThat(marker.exists()).isFalse()
            panel.replies["get_live_streams"] = """[{"stream_id": 1, "name": "BBC One"}]"""

            // Throws.
            val throwing = JourneyTimer(finished = { throw IllegalStateException("timer broke") }, slow = {})
            val thrown = runCatching { test.refresh(throwing, dying).refresh(CatalogueRefresh.Trigger.Periodic) }
            assertThat(thrown.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
            assertThat(marker.exists()).isFalse()

            // Cancelled mid-guide, as WorkManager stopping the worker does. Manual, which downloads
            // the guide again, though the refreshes above have just fetched it.
            val guide = panel.hold("xmltv.php")
            val stopped = async { test.refresh(unfinished = dying).refresh(CatalogueRefresh.Trigger.Manual) }
            during(guide) { assertThat(marker.exists()).isTrue() }
            stopped.cancel(CancellationException("Work stopped"))
            guide.release()
            stopped.join()
            assertThat(marker.exists()).isFalse()
        }

        process().reportLeftover(reports::report)
        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `of two refreshes running together, only the one the process dies in is reported`() = runBlocking<Unit> {
        reports.setOn(true)
        db.sources().insert(PANEL_SOURCE)
        val dying = process()
        val refresh = test.refresh(unfinished = dying)
        val guide = panel.hold("xmltv.php")
        val channels = panel.hold("get_live_streams")

        withContext(catalogueThreads) {
            val guidePass = async { refresh.refresh(CatalogueRefresh.Trigger.GuideSettings) }
            during(guide) {}
            val periodic = async { refresh.refresh(CatalogueRefresh.Trigger.Periodic) }
            during(channels) {
                guide.release()
                guidePass.await()
                // The guide pass is over; the process dies with the catalogue refresh's channels downloading.
                process().reportLeftover(reports::report)
            }
            channels.release()
            periodic.await()
        }

        val event = sentEvents().single()
        assertThat(event).contains("\"trigger\":\"periodic\"")
        assertThat(event).contains("\"stage\":\"channels\"")
        assertThat(event).doesNotContain("guide-settings")
    }

    @Test
    fun `with crash reports off, a leftover marker is thrown away unsent`() {
        process().begin("app-launch").reached("guide", guide = true)
        assertThat(marker.exists()).isTrue()

        process().reportLeftover(reports::report)

        assertThat(sentEvents()).isEmpty()
        assertThat(marker.exists()).isFalse()
    }

    @Test
    fun `with the day's cap reached, a leftover marker is thrown away unsent`() {
        reports.setOn(true)
        repeat(20) { reports.report(JourneyTimer.SlowJourney(JourneyTimer.Journey.OPEN_MOVIES, 9_000, 0, null, 0, 1)) }
        val capped = sentEvents().size
        process().begin("periodic")

        process().reportLeftover(reports::report)

        assertThat(sentEvents()).hasSize(capped)
        assertThat(marker.exists()).isFalse()
    }

    @Test
    fun `a process reports at most one leftover, however often it's asked`() {
        reports.setOn(true)
        process().begin("periodic")
        val next = process()
        next.reportLeftover(reports::report)
        // Another process's marker turning up after, as the same start asking again.
        process().begin("manual")

        next.reportLeftover(reports::report)

        assertThat(sentEvents()).hasSize(1)
    }

    private fun free(mb: Long, low: Boolean = false) = UnfinishedRefreshes.Memory(mb * MB, low)

    private companion object {
        const val MB = 1024L * 1024
        const val MINUTE = 60_000L
    }
}
