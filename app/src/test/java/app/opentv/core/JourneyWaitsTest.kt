/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import app.opentv.core.JourneyTimer.Journey
import com.google.common.truth.Truth.assertThat
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test

/**
 * Waiting that isn't a network call, such as for another download's turn or a guide pass already
 * running, is a journey's wait and not Settee's own time (#718, ADR 0010). Timed on a clock only the
 * test moves.
 */
class JourneyWaitsTest {

    private var clock = 1_000_000L
    private val slow = mutableListOf<JourneyTimer.SlowJourney>()
    private val timer = JourneyTimer(now = { clock }, slow = { slow += it })

    @Test
    fun `waiting for a turn is waiting and not Settee's own time`() {
        timer.start(Journey.CATALOGUE_REFRESH)
        clock += 280_000
        timer.waiting { clock += 100_000 }
        timer.end(Journey.CATALOGUE_REFRESH)

        val journey = slow.single()
        assertThat(journey.ownMillis).isEqualTo(280_000)
        assertThat(journey.networkMillis).isEqualTo(100_000)
    }

    @Test
    fun `a wait that began before the journey isn't its wait`() {
        // A guide pass's turn already being waited for when the refresh starts.
        val earlier = timer.waitBegins()
        timer.start(Journey.CATALOGUE_REFRESH)
        clock += 280_000
        earlier.end()
        timer.end(Journey.CATALOGUE_REFRESH)

        assertThat(slow.single().ownMillis).isEqualTo(280_000)
    }

    @Test
    fun `a wait overlapping a call, or another wait, counts once`() {
        timer.start(Journey.CATALOGUE_REFRESH)
        val call = timer.network.create(CALL).apply { callStart(CALL) }
        clock += 10_000
        val turn = timer.waitBegins()
        clock += 20_000
        val guide = timer.waitBegins()
        clock += 30_000
        call.callEnd(CALL)
        clock += 40_000
        turn.end()
        guide.end()
        clock += 280_000
        timer.end(Journey.CATALOGUE_REFRESH)

        val journey = slow.single()
        assertThat(journey.networkMillis).isEqualTo(100_000)
        assertThat(journey.ownMillis).isEqualTo(280_000)
    }

    @Test
    fun `a wait ended twice counts once`() {
        timer.start(Journey.CATALOGUE_REFRESH)
        val turn = timer.waitBegins()
        clock += 10_000
        turn.end()
        clock += 280_000
        turn.end()
        timer.end(Journey.CATALOGUE_REFRESH)

        assertThat(slow.single().networkMillis).isEqualTo(10_000)
    }

    @Test
    fun `a part of a journey says how long it took and how much of that was waiting`() {
        timer.start(Journey.CATALOGUE_REFRESH)
        clock += 5_000
        val channels = timer.part(Journey.CATALOGUE_REFRESH)
        clock += 2_000
        timer.waiting { clock += 3_000 }
        val call = timer.network.create(CALL).apply { callStart(CALL) }
        clock += 4_000
        call.callEnd(CALL)
        clock += 1_000

        val took = channels.done()

        assertThat(took.totalMillis).isEqualTo(10_000)
        assertThat(took.waitedMillis).isEqualTo(7_000)
    }

    @Test
    fun `a part after the journey has ended says only how long it took`() {
        timer.start(Journey.CATALOGUE_REFRESH)
        timer.end(Journey.CATALOGUE_REFRESH)
        val matching = timer.part(Journey.CATALOGUE_REFRESH)
        timer.waiting { clock += 3_000 }

        val took = matching.done()

        assertThat(took.totalMillis).isEqualTo(3_000)
        assertThat(took.waitedMillis).isNull()
    }

    private companion object {
        val CALL = OkHttpClient().newCall(Request.Builder().url("https://example.com").build())
    }
}
