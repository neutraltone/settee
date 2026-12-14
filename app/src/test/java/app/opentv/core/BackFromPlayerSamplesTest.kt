/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import app.opentv.core.BackFromPlayer.Page
import app.opentv.core.JourneyTimer.Journey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * A slow Back from a player carries the thread samples taken while it waited (#799): arranged on the
 * press and dropped when its page draws, or when it's cancelled, on one fake clock for the journey and
 * the samples.
 */
class BackFromPlayerSamplesTest {

    private var clock = 0L
    private val tasks = mutableListOf<Pair<Long, () -> Unit>>()
    private var sampled = 0
    private val slow = mutableListOf<JourneyTimer.SlowJourney>()
    private val scheduler = ThreadSamples.Scheduler { millis, task ->
        val entry = (clock + millis) to task
        tasks += entry
        ThreadSamples.Cancel { tasks.remove(entry) }
    }
    private val samples = ThreadSamples(
        on = { true },
        threads = {
            sampled++
            listOf(ThreadSamples.Stack("arch_disk_io_0", Thread.State.RUNNABLE, emptyArray()))
        },
        scheduler = scheduler,
    )
    private val back = BackFromPlayer(
        JourneyTimer(now = { clock }) { slow += it },
        sinceProcessStart = { 60_000 },
        busy = { emptyList() },
        samples = samples,
    )

    private fun waitFor(millis: Long) {
        clock += millis
        while (true) {
            val due = tasks.filter { it.first <= clock }.minByOrNull { it.first } ?: return
            tasks.remove(due)
            due.second()
        }
    }

    private fun returnTo(page: Page = Page.RETURNED) {
        back.pressed()
        back.landed(page, "entry")
    }

    @Test
    fun `a slow return carries a sample from 3 s and another from 10 s`() {
        returnTo()
        waitFor(12_000)
        back.drawn()

        assertThat(slow.single().samples.map { it.tag }).containsExactly("db-3s", "db-10s").inOrder()
    }

    @Test
    fun `a return that draws between samples carries the first, and takes no more`() {
        returnTo()
        waitFor(4_000)
        back.drawn()
        waitFor(20_000)

        assertThat(slow.single().samples.map { it.tag }).containsExactly("db-3s")
        assertThat(sampled).isEqualTo(1)
    }

    @Test
    fun `a return that draws within 3 s takes none`() {
        returnTo()
        waitFor(2_000)
        back.drawn()
        waitFor(20_000)

        assertThat(sampled).isEqualTo(0)
        assertThat(tasks).isEmpty()
    }

    @Test
    fun `a return cancelled between samples takes no more`() {
        returnTo()
        waitFor(5_000)
        back.moved("somewhere else")
        waitFor(20_000)

        assertThat(sampled).isEqualTo(1)
        assertThat(slow).isEmpty()
    }

    @Test
    fun `a Back that finds no page takes none`() {
        back.pressed()
        back.landed(page = null, entryId = null)
        waitFor(20_000)

        assertThat(sampled).isEqualTo(0)
    }

    @Test
    fun `a second press while the page is looked up doesn't arrange a second set`() {
        back.pressed()
        back.pressed()
        assertThat(tasks).hasSize(Journey.BACK_FROM_PLAYER.sampledAt.size)
    }

    @Test
    fun `the next return starts its own samples, without the last one's`() {
        returnTo()
        waitFor(4_000)
        back.moved("somewhere else")

        returnTo()
        waitFor(4_000)
        back.drawn()

        assertThat(slow.single().samples).hasSize(1)
        assertThat(sampled).isEqualTo(2)
    }
}
