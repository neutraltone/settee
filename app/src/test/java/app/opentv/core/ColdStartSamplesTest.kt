/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import app.opentv.core.JourneyTimer.Journey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * A slow cold start carries the thread samples taken while the viewer waited for Home (#823): timed
 * from the process starting, arranged when the app reaches the journey, and dropped when Home draws
 * or the start is cancelled, on one fake clock for the journey and the samples.
 */
class ColdStartSamplesTest {

    /** Since the process started: it starts at 0. */
    private var clock = 0L
    private val tasks = mutableListOf<Pair<Long, () -> Unit>>()
    private var sampled = 0
    private var reporting = true
    private val slow = mutableListOf<JourneyTimer.SlowJourney>()
    private val scheduler = ThreadSamples.Scheduler { millis, task ->
        val entry = (clock + millis) to task
        tasks += entry
        ThreadSamples.Cancel { tasks.remove(entry) }
    }
    private val samples = ThreadSamples(
        on = { reporting },
        threads = {
            sampled++
            listOf(ThreadSamples.Stack("arch_disk_io_0", Thread.State.BLOCKED, emptyArray()))
        },
        scheduler = scheduler,
    )
    private val journeys = JourneyTimer(now = { clock }) { slow += it }
    private val coldStart = journeys.SampledJourney(Journey.COLD_START, samples)

    private fun waitFor(millis: Long) {
        val until = clock + millis
        while (true) {
            val due = tasks.filter { it.first <= until }.minByOrNull { it.first } ?: break
            tasks.remove(due)
            clock = due.first
            due.second()
        }
        clock = until
    }

    /** The app reaches the journey [millis] after the process started, as `onCreate` does. */
    private fun startAfter(millis: Long) {
        clock = millis
        coldStart.start(at = 0)
    }

    @Test
    fun `a slow cold start carries samples from 6 s and 20 s after the process started`() {
        startAfter(1_500)
        waitFor(24_000)
        coldStart.end()

        val journey = slow.single()
        assertThat(journey.journey).isEqualTo(Journey.COLD_START)
        assertThat(journey.samples.map { it.tag }).containsExactly("db-6s", "db-20s").inOrder()
    }

    @Test
    fun `each sample is taken at its time after the process started, not after the journey was reached`() {
        val takenAt = mutableListOf<Long>()
        val timed = ThreadSamples(
            on = { true },
            threads = {
                takenAt += clock
                emptyList()
            },
            scheduler = scheduler,
        )
        val start = journeys.SampledJourney(Journey.COLD_START, timed)
        clock = 2_000
        start.start(at = 0)
        waitFor(70_000)

        assertThat(takenAt).containsExactly(6_000L, 20_000L, 60_000L).inOrder()
    }

    @Test
    fun `a sample whose time passed before the journey was reached is skipped, not taken late`() {
        startAfter(7_000)
        waitFor(14_000)
        coldStart.end()

        assertThat(slow.single().samples.map { it.tag }).containsExactly("db-20s")
        assertThat(sampled).isEqualTo(1)
    }

    @Test
    fun `a cold start that draws Home within its first sample time takes none`() {
        startAfter(1_000)
        waitFor(4_000)
        coldStart.end()
        waitFor(100_000)

        assertThat(sampled).isEqualTo(0)
        assertThat(tasks).isEmpty()
    }

    @Test
    fun `a cancelled cold start stops the samples not yet taken and sends nothing`() {
        startAfter(1_000)
        waitFor(8_000)
        coldStart.cancel()
        waitFor(100_000)

        assertThat(sampled).isEqualTo(1)
        assertThat(tasks).isEmpty()
        assertThat(journeys.running(Journey.COLD_START)).isFalse()
        assertThat(slow).isEmpty()
    }

    @Test
    fun `nothing is arranged while Crash Reports are off`() {
        reporting = false
        startAfter(1_000)

        assertThat(tasks).isEmpty()
        waitFor(30_000)
        coldStart.end()
        assertThat(slow.single().samples).isEmpty()
    }

    @Test
    fun `a sample falling due after Crash Reports were turned off is not taken`() {
        startAfter(1_000)
        reporting = false
        waitFor(30_000)
        coldStart.end()

        assertThat(sampled).isEqualTo(0)
        assertThat(slow.single().samples).isEmpty()
    }
}
