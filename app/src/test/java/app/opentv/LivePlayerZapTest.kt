/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import app.opentv.core.AppSettings
import app.opentv.data.model.Channel
import app.opentv.data.repo.LineupChannel
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Playable
import app.opentv.player.PlaybackQueue
import app.opentv.ui.player.CardChannel
import app.opentv.ui.player.LivePlayerContent
import app.opentv.ui.player.LiveTuner
import app.opentv.ui.player.SubtitlePicks
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Changing channel over the live picture (#451): the remote's keys through the live player, the
 * [LiveTuner] the player screen moves with and a real controller, counting the streams it opens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class, UnstableApi::class)
class LivePlayerZapTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val players = TestPlayers(context)

    /** Every stream the controller opened, in order: a zap that's passed over never gets this far. */
    private val opened = mutableListOf<Long>()
    private val controller = players.controller(LIVE, dvr = true) { key ->
        opened += (key as MediaKey.Live).channelId
        Playable.Ready(key, "https://example.com/stream", userAgent = "", title = "Live", isLive = true)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lineup = (1..7).map { n -> row(9L + n, n).let { LineupChannel(it, listOf(it)) } } +
        // One Channel in two Qualities, for the Quality picker.
        listOf(row(30L, 8, "FHD"), row(31L, 8, "HD")).let { LineupChannel(it[0], it) }
    private val tuner = LiveTuner(
        scope,
        find = { id -> lineup.firstOrNull { it.has(id) } },
        step = { from, delta -> lineup.indexOfFirst { it.has(from) }.let { lineup.getOrNull(it + delta) } },
        play = { request, debounce -> controller.play(request, debounce = debounce) },
    )

    @After
    fun release() {
        scope.cancel()
        controller.release()
        players.close()
    }

    private fun showChannel(id: Long) {
        val queue = lineup.map {
            PlaybackQueue.Item(it.primary.id, it.primary.name, null, it.primary.number, setOf(it.primary.id))
        }
        compose.setTvContent {
            LivePlayerContent(
                controller = controller,
                settings = AppSettings.get(context),
                queue = queue,
                variants = tuner.channel?.switchable.orEmpty(),
                currentId = tuner.currentId,
                previousId = tuner.previousId,
                onNow = { emptyMap() },
                cardChannel = tuner.channel?.let { CardChannel(it.key, it.primary.number, it.primary.name) },
                nowAndNext = { null },
                recordingThis = false,
                livePause = true,
                pausePromptDismissed = true,
                onPlayChannel = tuner::pick,
                onDialChannel = tuner::dial,
                onZap = tuner::zap,
                onTune = tuner::pickQuality,
                onToggleRecord = {},
                favourite = false,
                onToggleFavourite = {},
                onTurnOnLivePause = {},
                onDontAskAgain = {},
                subtitlePicks = SubtitlePicks(onOff = {}, onPicked = {}),
                onBack = {},
            )
        }
        compose.runOnIdle { tuner.pick(id) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(CARD_TIMEOUT_MILLIS)
        opened.clear()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun `holding Down shows each channel passed and opens only the one it stops at, after the switch wait`() {
        showChannel(10L)

        for (n in 2..6) {
            press(Key.DirectionDown)
            compose.onNodeWithText("Channel ${9 + n}").assertExists()
        }
        assertThat(opened).isEmpty()

        players.advance(SWITCH_WAIT_MILLIS)
        compose.waitForIdle()

        assertThat(opened).containsExactly(15L)
        assertThat(tuner.currentId).isEqualTo(15L)
    }

    @Test
    fun `a channel number tunes once, after the switch wait`() {
        showChannel(10L)

        press(Key.Four)
        compose.mainClock.advanceTimeBy(NUMBER_ENTRY_MILLIS)
        compose.onNodeWithText("Channel 13").assertExists()
        assertThat(opened).isEmpty()

        players.advance(SWITCH_WAIT_MILLIS)
        compose.waitForIdle()

        assertThat(opened).containsExactly(13L)
    }

    @Test
    fun `a channel picked from the list plays without waiting`() {
        showChannel(10L)

        press(Key.DirectionLeft)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)

        assertThat(opened).containsExactly(11L)
    }

    @Test
    fun `a Quality picked from the qualities plays without waiting`() {
        showChannel(30L)

        press(Key.DirectionRight)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        compose.onNodeWithText("HD").performClick()
        compose.waitForIdle()

        assertThat(opened).containsExactly(31L)
    }

    @Test
    fun `past the end of the lineup the banner shows the channel again and nothing new opens`() {
        showChannel(30L)

        press(Key.DirectionDown)
        players.advance(SWITCH_WAIT_MILLIS)
        compose.waitForIdle()

        compose.onNodeWithText("Channel 30").assertExists()
        assertThat(opened).isEmpty()
    }

    private fun row(id: Long, number: Int, quality: String = "") = Channel(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = "Channel $id",
        categoryId = null,
        logoUrl = null,
        epgChannelId = null,
        number = number,
        streamUrl = "http://example.com/live/u/p/$id.ts",
        qualityLabel = quality,
    )

    private companion object {
        const val FOCUS_MILLIS = 100L
        const val CARD_TIMEOUT_MILLIS = 5_000L
        const val NUMBER_ENTRY_MILLIS = 2_500L

        // Longer than the controller's switch wait, which runs on the main looper rather than Compose's clock.
        const val SWITCH_WAIT_MILLIS = 500L
    }
}
