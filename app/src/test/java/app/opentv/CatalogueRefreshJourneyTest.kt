/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.core.JourneyTimer
import app.opentv.core.JourneyTimer.Journey
import app.opentv.data.repo.CatalogueRefresh
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * A Catalogue Refresh's own time leaves out waiting for another download's turn or a guide pass
 * already running (#718, ADR 0010). The panel's calls aren't marked as network here, so everything
 * else a refresh spends on the timer's clock, which only the test moves, is its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CatalogueRefreshJourneyTest {

    @get:Rule
    val testGraph = TestGraph(name = "catalogue-refresh-journey-test")

    private val elapsed = AtomicLong(1_000_000)
    private val slow = mutableListOf<JourneyTimer.SlowJourney>()
    private val timer = JourneyTimer(now = elapsed::get, slow = { synchronized(slow) { slow += it } })

    private val test = TestCatalog(testGraph.app, testGraph.database, dispatchers = testGraph.graph.dispatchers) {
        1_000_000_000L
    }
    private val db = test.db
    private val panel = test.panel

    /** What the series rules' rescan does: nothing, unless a test says. */
    @Volatile private var rescan: () -> Unit = {}
    private val refresh = test.refresh(timer) { rescan() }

    init {
        panel.replies[""] = """{"user_info": {"status": "Active"}}"""
        panel.replies["get_live_streams"] = """[{"stream_id": 1, "name": "BBC One"}]"""
        panel.replies["get_vod_streams"] = """[{"stream_id": 3, "name": "Drive", "added": "100"}]"""
        panel.replies["xmltv.php"] = """<?xml version="1.0"?><tv><programme start="20260101100000 +0000" """ +
            """stop="20260101110000 +0000" channel="bbc1"><title>News</title></programme></tv>"""
    }

    @After
    fun close() {
        test.settings.forgetDatabaseRows()
        test.close()
    }

    private val catalogueThreads get() = testGraph.graph.dispatchers.default

    private suspend fun settle() = withContext(Dispatchers.Default) { testGraph.awaitIdle() }

    private fun pass(millis: Long) = elapsed.addAndGet(millis)

    /** The refresh's phase lines, as a script reading logcat finds them. */
    private fun phases() = ShadowLog.getLogsForTag("CatalogueRefresh")
        .map { it.msg }
        .filter { it.startsWith("phase=") }

    /** Lets the request [hold] stops through, after [millis] on the timer's clock. */
    private suspend fun taking(hold: FakePanel.Hold, millis: Long) {
        during(hold) { pass(millis) }
        hold.release()
    }

    @Test
    fun `waiting for another download's turn isn't a refresh's own time`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        val opened = panel.hold("get_vod_streams")
        val ownWork = panel.hold("get_live_categories")

        withContext(catalogueThreads) {
            // Opening Movies holds the provider's turn while its films download.
            val movies = async { refresh.refresh(CatalogueRefresh.Trigger.OpenedMoviesOrShows) }
            val periodic = during(opened) {
                async { refresh.refresh(CatalogueRefresh.Trigger.Periodic) }.also { settle() }
            }
            pass(300_000)
            opened.release()
            during(ownWork) { pass(280_000) }
            ownWork.release()
            movies.await()
            periodic.await()
        }

        val journey = slow.single()
        assertThat(journey.journey).isEqualTo(Journey.CATALOGUE_REFRESH)
        assertThat(journey.ownMillis).isEqualTo(280_000)
        assertThat(journey.networkMillis).isEqualTo(300_000)
        assertThat(phases().first())
            .isEqualTo("phase=channels provider=1 kind=xtream ms=580000 waited_ms=300000 outcome=ok")
    }

    @Test
    fun `waiting for a guide pass already running isn't a refresh's own time`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        val otherPass = panel.hold("xmltv.php")
        val ownWork = panel.hold("get_live_categories")

        withContext(catalogueThreads) {
            // Guide settings' pass, started before the refresh, holds the guide while it downloads.
            val guide = async { refresh.refresh(CatalogueRefresh.Trigger.GuideSettings) }
            val periodic = during(otherPass) { async { refresh.refresh(CatalogueRefresh.Trigger.Periodic) } }
            during(ownWork) { pass(280_000) }
            ownWork.release()
            settle()
            pass(300_000)
            otherPass.release()
            guide.await()
            periodic.await()
        }

        val journey = slow.single()
        assertThat(journey.ownMillis).isEqualTo(280_000)
        assertThat(journey.networkMillis).isEqualTo(300_000)
    }

    @Test
    fun `each phase of a refresh logs how long it took, naming only the provider's kind`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        val channels = panel.hold("get_live_streams")
        val movies = panel.hold("get_vod_streams")
        val guide = panel.hold("xmltv.php")
        rescan = { pass(4_000) }

        withContext(catalogueThreads) {
            val periodic = async { refresh.refresh(CatalogueRefresh.Trigger.Periodic) }
            taking(channels, 1_000)
            taking(movies, 2_000)
            taking(guide, 3_000)
            periodic.await()
        }

        assertThat(phases()).containsExactly(
            "phase=channels provider=1 kind=xtream ms=1000 waited_ms=0 outcome=ok",
            "phase=movies-and-shows provider=1 kind=xtream ms=2000 waited_ms=0 outcome=ok",
            "phase=guide provider=all kind=xtream ms=3000 waited_ms=0 outcome=ok",
            // The guide's matcher, which takes no time on this clock: the guide's line ends where it starts.
            "phase=matching provider=all kind=xtream ms=0 waited_ms=0 outcome=ok",
            "phase=catalogue-refresh provider=all kind=xtream ms=6000 waited_ms=0 outcome=ok",
            "phase=series-rules provider=all kind=xtream ms=4000 outcome=ok",
        ).inOrder()
        assertThat(phases().joinToString()).doesNotContain(PANEL_SOURCE.name)
    }

    @Test
    fun `a provider whose channels fail logs that phase as failed, and no movies and shows after it`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        panel.replies["get_live_streams"] = "!500"

        withContext(catalogueThreads) { refresh.refresh(CatalogueRefresh.Trigger.Periodic) }

        val lines = phases()
        assertThat(lines.first()).startsWith("phase=channels provider=1 kind=xtream ")
        assertThat(lines.first()).endsWith(" outcome=failed")
        assertThat(lines.none { it.startsWith("phase=movies-and-shows") }).isTrue()
        assertThat(lines.drop(1).all { it.endsWith(" outcome=ok") }).isTrue()
    }

    @Test
    fun `a guide that fails to download logs the guide phase as failed`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        panel.replies["xmltv.php"] = "!503"

        withContext(catalogueThreads) { refresh.refresh(CatalogueRefresh.Trigger.Periodic) }

        val guide = phases().single { it.startsWith("phase=guide ") }
        assertThat(guide).endsWith(" outcome=failed")
    }

    @Test
    fun `a guide Settee turned on itself that fails logs the guide phase as failed too`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        // Enough UK channels for Settee to turn on the UK guide itself, which the panel can't serve.
        panel.replies["get_live_streams"] =
            (1..5).joinToString(",", "[", "]") { """{"stream_id": $it, "name": "UK| Channel $it"}""" }

        withContext(catalogueThreads) { refresh.refresh(CatalogueRefresh.Trigger.Periodic) }

        assertThat(db.epgFeeds().all().filter { it.builtIn && it.enabled }).isNotEmpty()
        val guide = phases().single { it.startsWith("phase=guide ") }
        assertThat(guide).endsWith(" outcome=failed")
    }
}
