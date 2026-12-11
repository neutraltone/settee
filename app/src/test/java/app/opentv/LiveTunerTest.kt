/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.model.Channel
import app.opentv.data.repo.LineupChannel
import app.opentv.data.repo.MediaKey
import app.opentv.ui.player.LiveTuner
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** How the live player moves between Channels (#451): zaps queue up and wait, picks play at once. */
class LiveTunerTest {

    private val lineup = (10L..20L).map { id -> LineupChannel(row(id), listOf(row(id))) }

    /** What reached the controller: the Channel's row and whether it waits its switch time. */
    private val played = mutableListOf<Pair<Long, Boolean>>()
    private val shown = mutableListOf<Long>()

    private fun tuner(scope: CoroutineScope, lookup: suspend () -> Unit = {}) = LiveTuner(
        scope,
        step = { from, delta ->
            lookup()
            lineup.indexOfFirst { it.has(from) }.let { lineup.getOrNull(it + delta) }
        },
        play = { request, debounce -> played += (request.key as MediaKey.Live).channelId to debounce },
        onShown = { shown += it.id },
    )

    @Test
    fun `each zap steps from where the last one got to, even while the lineup is slow to answer`() = runTest {
        // Slower for the earlier presses, so an unqueued later one would finish first.
        var wait = 50L
        val tuner = tuner(this) { delay(wait.also { wait -= 10 }) }
        tuner.tune(lineup[0])
        played.clear()

        repeat(5) { tuner.zap(1) { error("not at the end") } }
        testScheduler.advanceUntilIdle()

        assertThat(played).containsExactly(11L to true, 12L to true, 13L to true, 14L to true, 15L to true).inOrder()
        assertThat(tuner.currentId).isEqualTo(15L)
        assertThat(tuner.channel).isEqualTo(lineup[5])
    }

    @Test
    fun `a pick and a Quality chosen play without waiting`() = runTest {
        val tuner = tuner(this)

        tuner.tune(lineup[3])
        tuner.tuneQuality(lineup[3].primary)

        assertThat(played).containsExactly(13L to false, 13L to false).inOrder()
    }

    @Test
    fun `a dialled channel waits like a zap`() = runTest {
        val tuner = tuner(this)

        tuner.tune(lineup[3], wait = true)

        assertThat(played).containsExactly(13L to true)
    }

    @Test
    fun `past the end of the lineup it says so and tunes nothing`() = runTest {
        val tuner = tuner(this)
        tuner.tune(lineup.last())
        played.clear()
        var ends = 0

        tuner.zap(1) { ends++ }
        testScheduler.advanceUntilIdle()

        assertThat(ends).isEqualTo(1)
        assertThat(played).isEmpty()
        assertThat(tuner.currentId).isEqualTo(20L)
    }

    @Test
    fun `the last channel shown is the one the zaps stopped at`() = runTest {
        val tuner = tuner(this)
        tuner.tune(lineup[0])

        repeat(3) { tuner.zap(1) {} }
        testScheduler.advanceUntilIdle()

        assertThat(shown.last()).isEqualTo(13L)
    }

    private fun row(id: Long) = Channel(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = "Channel $id",
        categoryId = null,
        logoUrl = null,
        epgChannelId = null,
        number = null,
        streamUrl = "http://example.com/live/u/p/$id.ts",
    )
}
