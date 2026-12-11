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
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** How the live player moves between Channels (#451): zaps queue up and wait, picks play at once. */
class LiveTunerTest {

    private val lineup = (10L..20L).map { id -> LineupChannel(row(id), listOf(row(id))) }

    /** What reached the controller: the Channel's row and whether it waits its switch time. */
    private val played = mutableListOf<Pair<Long, Boolean>>()
    private val tuned = mutableListOf<Long>()

    private fun tuner(scope: CoroutineScope, lookup: suspend () -> Unit = {}) = LiveTuner(
        scope,
        find = { id -> lineup.firstOrNull { it.has(id) } },
        step = { from, delta ->
            lookup()
            lineup.indexOfFirst { it.has(from) }.let { lineup.getOrNull(it + delta) }
        },
        play = { request, debounce -> played += (request.key as MediaKey.Live).channelId to debounce },
        onTuned = { tuned += it.id },
        switchWaitMillis = SWITCH_WAIT_MILLIS,
    )

    /** A tuner on row [id], with what it took to get there forgotten. */
    private fun TestScope.onChannel(id: Long, scope: CoroutineScope = this, lookup: suspend () -> Unit = {}) =
        tuner(scope, lookup).also {
            it.pick(id)
            testScheduler.advanceUntilIdle()
            played.clear()
            tuned.clear()
        }

    @Test
    fun `each zap steps from where the last one got to, even while the lineup is slow to answer`() = runTest {
        // Slower for the earlier presses, so an unqueued later one would finish first.
        var wait = 50L
        val tuner = onChannel(10L) { delay(wait.also { wait -= 10 }) }

        repeat(5) { tuner.zap(1) { error("not at the end") } }
        testScheduler.advanceUntilIdle()

        assertThat(played).containsExactly(11L to true, 12L to true, 13L to true, 14L to true, 15L to true).inOrder()
        assertThat(tuner.currentId).isEqualTo(15L)
        assertThat(tuner.channel).isEqualTo(lineup[5])
    }

    @Test
    fun `a pick after zaps still looking plays last, at once`() = runTest {
        val tuner = onChannel(10L) { delay(50) }

        repeat(3) { tuner.zap(1) {} }
        tuner.pick(18L)
        testScheduler.advanceUntilIdle()

        assertThat(played.last()).isEqualTo(18L to false)
        assertThat(tuner.currentId).isEqualTo(18L)
    }

    @Test
    fun `a pick and a Quality chosen play without waiting`() = runTest {
        val tuner = tuner(this)

        tuner.pick(13L)
        testScheduler.advanceUntilIdle()
        tuner.pickQuality(lineup[3].primary)

        assertThat(played).containsExactly(13L to false, 13L to false).inOrder()
    }

    @Test
    fun `a dialled channel waits like a zap`() = runTest {
        val tuner = onChannel(10L)

        tuner.dial(13L)
        testScheduler.advanceUntilIdle()

        assertThat(played).containsExactly(13L to true)
    }

    @Test
    fun `past the end of the lineup it says so and tunes nothing`() = runTest {
        val tuner = onChannel(20L)
        var ends = 0

        tuner.zap(1) { ends++ }
        testScheduler.advanceUntilIdle()

        assertThat(ends).isEqualTo(1)
        assertThat(played).isEmpty()
        assertThat(tuner.currentId).isEqualTo(20L)
    }

    @Test
    fun `only the channel the zaps stopped at is tuned, once the switch wait is over`() = runTest {
        val tuner = onChannel(10L)

        repeat(3) { tuner.zap(1) {} }
        testScheduler.runCurrent()
        assertThat(tuned).isEmpty()
        testScheduler.advanceUntilIdle()

        assertThat(tuned).containsExactly(13L)
    }

    @Test
    fun `leaving during the switch wait tunes nothing new`() = runTest {
        // The player screen's own scope, which leaving cancels.
        val screen = CoroutineScope(coroutineContext + Job())
        val tuner = onChannel(10L, screen)

        tuner.zap(1) {}
        testScheduler.runCurrent()
        screen.cancel()
        testScheduler.advanceUntilIdle()

        assertThat(tuned).isEmpty()
    }

    @Test
    fun `Last channel is the one on before the zaps, not one passed on the way`() = runTest {
        val tuner = onChannel(10L)

        repeat(3) { tuner.zap(1) {} }
        testScheduler.advanceUntilIdle()

        assertThat(tuner.previousId).isEqualTo(10L)
    }

    @Test
    fun `zapping again after landing makes the landed channel the last one`() = runTest {
        val tuner = onChannel(10L)
        repeat(3) { tuner.zap(1) {} }
        testScheduler.advanceUntilIdle()

        tuner.zap(1) {}
        testScheduler.advanceUntilIdle()

        assertThat(tuner.previousId).isEqualTo(13L)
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

    private companion object {
        const val SWITCH_WAIT_MILLIS = 350L
    }
}
