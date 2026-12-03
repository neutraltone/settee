/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import app.opentv.core.AppSettings
import app.opentv.core.PipState
import app.opentv.data.model.Channel
import app.opentv.player.PlaybackQueue
import app.opentv.player.PlayerController
import app.opentv.ui.player.CardChannel
import app.opentv.ui.player.LivePlayerContent
import app.opentv.ui.player.SubtitlePicks
import com.google.common.collect.Range
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The live player's options list, opened by Menu or the bar's Options button. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class, UnstableApi::class)
class LivePlayerOptionsTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val players = TestPlayers(context)
    private val controller = players.controller(LIVE, dvr = true)

    private val zapped = mutableListOf<Int>()
    private var backs = 0
    private var favouriteToggles = 0
    private var recordToggles = 0
    private var variants by mutableStateOf(emptyList<Channel>())
    private var favourite by mutableStateOf(false)
    private var recording by mutableStateOf(false)

    @After
    fun release() {
        controller.release()
        players.close()
    }

    private fun showChannel(
        queue: List<PlaybackQueue.Item> = emptyList(),
        currentId: Long = 1L,
        controller: PlayerController = this.controller,
    ) {
        compose.setTvContent {
            LivePlayerContent(
                controller = controller,
                settings = AppSettings.get(context),
                queue = queue,
                variants = variants,
                currentId = currentId,
                previousId = null,
                cardChannel = queue.firstOrNull { currentId in it.qualityIds }?.let {
                    CardChannel("#${it.id}", it.number, it.name)
                },
                nowAndNext = { null },
                onNow = { emptyMap() },
                recordingThis = recording,
                livePause = true,
                pausePromptDismissed = false,
                onPlayChannel = {},
                onZap = { delta, _ -> zapped += delta },
                onTune = {},
                onToggleRecord = { recordToggles++ },
                favourite = favourite,
                onToggleFavourite = { favouriteToggles++ },
                onTurnOnLivePause = {},
                onDontAskAgain = {},
                subtitlePicks = SubtitlePicks(onOff = {}, onPicked = {}),
                onBack = { backs++ },
            )
        }
        players.play(controller, isLive = true)
        compose.waitForIdle()
    }

    private fun row(id: Long, quality: String) = Channel(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = "Two $quality",
        categoryId = null,
        logoUrl = null,
        epgChannelId = null,
        number = null,
        streamUrl = "http://example.com/live/u/p/$id.ts",
        qualityLabel = quality,
    )

    private fun hideBanner() = compose.mainClock.advanceTimeBy(CARD_TIMEOUT_MILLIS)

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun inList(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun closeList() {
        Espresso.pressBack()
        compose.waitForIdle()
    }

    @Test
    fun `Menu opens the options list over the channel, with what applies to it`() {
        showChannel()

        press(Key.Menu)

        inList("Subtitles").assertIsFocused()
        inList("Audio").assertExists()
        inList("Aspect ratio").assertExists()
        inList("Sleep timer").assertExists()
        inList("Add to Favourites").assertExists()
        inList("Record now").assertExists()
        inList("Quality").assertDoesNotExist()
        captureScreen("live_player_options")
    }

    @Test
    fun `Back closes the list with the bar hidden, and the remote still drives the player`() {
        showChannel(queue = CHANNELS, currentId = 11L)
        hideBanner()
        press(Key.Menu)

        closeList()

        compose.onNodeWithText("Sleep timer").assertDoesNotExist()
        assertThat(backs).isEqualTo(0)
        press(Key.DirectionUp)
        assertThat(zapped).containsExactly(-1)
    }

    private fun openControls() {
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
    }

    @Test
    fun `with the controls up, Down reaches Subtitles then the pills rather than zapping, and Record records`() {
        showChannel()
        openControls()
        captureScreen("live_player_controls")

        press(Key.DirectionDown)
        compose.onNodeWithContentDescription("Subtitles").assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithText("Record").assertIsFocused()
        compose.onNodeWithText("Aspect ratio").assertExists()
        compose.onNodeWithText("Sleep timer").assertExists()
        captureScreen("live_player_pills")

        assertThat(zapped).isEmpty()
        press(Key.DirectionCenter)
        assertThat(recordToggles).isEqualTo(1)
    }

    @Test
    fun `a channel that can't seek has no bar, so the controls open on Pause, with Subtitles to its right`() {
        val unseekable = players.controller(UNSEEKABLE_LIVE, dvr = true)
        try {
            showChannel(controller = unseekable)
            openControls()

            assertThat(compose.seekBarIsFocused()).isFalse()
            compose.onNodeWithContentDescription("Pause").assertIsFocused()
            press(Key.DirectionRight)
            compose.onNodeWithContentDescription("Subtitles").assertIsFocused()
            press(Key.DirectionLeft)
            press(Key.DirectionCenter)

            assertThat(unseekable.player.playWhenReady).isFalse()
        } finally {
            unseekable.release()
        }
    }

    @Test
    fun `OK on the seek bar picks it up rather than pausing, Back puts it down, and Pause is one Left of it`() {
        showChannel()
        openControls()

        press(Key.DirectionCenter)
        press(Key.DirectionLeft)
        assertThat(compose.seekBarIsFocused()).isTrue()
        assertThat(controller.player.playWhenReady).isTrue()

        Espresso.pressBack()
        compose.waitForIdle()
        assertThat(backs).isEqualTo(0)
        press(Key.DirectionLeft)
        compose.onNodeWithContentDescription("Pause").assertIsFocused()
        press(Key.DirectionCenter)

        assertThat(controller.player.playWhenReady).isFalse()
    }

    @Test
    fun `Up from the seek bar reaches close, which leaves the player`() {
        showChannel()
        openControls()

        press(Key.DirectionUp)
        compose.onNodeWithContentDescription("Close").assertIsFocused()
        press(Key.DirectionCenter)

        assertThat(backs).isEqualTo(1)
    }

    @Test
    fun `Back returns the highlight to the seek bar, which hasn't timed out meanwhile`() {
        showChannel()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        assertThat(compose.seekBarIsFocused()).isTrue()
        press(Key.Menu)

        compose.mainClock.advanceTimeBy(CONTROLS_TIMEOUT_MILLIS)
        inList("Sleep timer").assertExists()
        closeList()

        assertThat(compose.seekBarIsFocused()).isTrue()
    }

    @Test
    fun `the Options pill opens the same list`() {
        showChannel()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        press(Key.DirectionDown)

        compose.onNodeWithText("Options").performClick()

        inList("Sleep timer").assertExists()
    }

    @Test
    fun `Quality is offered with more than one, and opens the picker, which stays up`() {
        variants = listOf(row(11L, "HD"), row(12L, "FHD"))
        showChannel(queue = CHANNELS, currentId = 11L)
        press(Key.Menu)

        inList("Quality").performClick()
        compose.mainClock.advanceTimeBy(CONTROLS_TIMEOUT_MILLIS)

        compose.onNodeWithText("FHD").assertExists()
    }

    @Test
    fun `Subtitles opens the bar's picker, which stays up`() {
        showChannel()
        press(Key.Menu)

        inList("Subtitles").performClick()
        compose.mainClock.advanceTimeBy(CONTROLS_TIMEOUT_MILLIS)

        compose.onNodeWithText("Off").assertExists()
    }

    @Test
    fun `Aspect ratio opens the bar's picker`() {
        showChannel()
        press(Key.Menu)

        inList("Aspect ratio").performClick()

        compose.onNodeWithText("Stretch").assertExists()
    }

    private fun openAudioFromTheBar() {
        openControls()
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        compose.onNodeWithContentDescription("Audio").assertIsFocused()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
    }

    /** The Highlight is somewhere in the empty panel: on the panel itself or on its message. */
    private fun assertHighlightInEmptyPanel() {
        compose.onNode(isFocused()).assert(hasText("None available") or hasAnyDescendant(hasText("None available")))
    }

    @Test
    fun `Audio with no tracks opens a panel that takes the highlight, and Left doesn't move it underneath`() {
        showChannel()

        openAudioFromTheBar()

        assertHighlightInEmptyPanel()
        compose.onNodeWithContentDescription("Audio").assertIsNotFocused()
        captureScreen("live_player_audio_empty")

        press(Key.DirectionLeft)

        assertHighlightInEmptyPanel()
    }

    @Test
    fun `one Back closes the empty Audio panel and the highlight goes back to Audio`() {
        showChannel()
        openAudioFromTheBar()

        Espresso.pressBack()
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        compose.waitForIdle()

        compose.onNodeWithText("None available").assertDoesNotExist()
        compose.onNodeWithContentDescription("Audio").assertIsFocused()
    }

    @Test
    fun `choosing in a picker opened from a pill puts the highlight back on that pill`() {
        showChannel()
        openControls()
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        compose.onNodeWithText("Aspect ratio").assertIsFocused()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        compose.onNodeWithText("Stretch").assertExists()

        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        compose.waitForIdle()

        compose.onNodeWithText("Stretch").assertDoesNotExist()
        compose.onNodeWithText("Aspect ratio").assertIsFocused()
    }

    /** Select on a row of the list, as a remote does it: a touch would leave nothing able to take focus. */
    private fun chooseByRemote(text: String) {
        inList(text).performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        compose.waitForIdle()
    }

    @Test
    fun `a picker chosen from the list takes the highlight, so the remote can use it`() {
        showChannel()
        press(Key.Menu)

        chooseByRemote("Subtitles")

        compose.onNodeWithText("Off").assertIsFocused()
    }

    /** The controls up, Down to the bar's Subtitles button and Select: its picker, on Off. */
    private fun openSubtitlesFromTheBar() {
        openControls()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        compose.waitForIdle()
        compose.onNodeWithText("Off").assertIsFocused()
    }

    @Test
    fun `Up from a picker's top row stays in the picker, so Select doesn't close the player`() {
        showChannel()
        openSubtitlesFromTheBar()

        press(Key.DirectionUp)

        compose.onNodeWithText("Off").assertIsFocused()
        compose.onNodeWithContentDescription("Close").assertIsNotFocused()
        press(Key.DirectionCenter)
        assertThat(backs).isEqualTo(0)
        assertThat(controller.player.playWhenReady).isTrue()
    }

    @Test
    fun `Down from a picker's last row stays in the picker`() {
        showChannel()
        openSubtitlesFromTheBar()

        press(Key.DirectionDown)

        compose.onNodeWithText("Off").assertIsFocused()
        compose.onNodeWithContentDescription("Subtitles").assertIsNotFocused()
        compose.onNodeWithContentDescription("Audio").assertIsNotFocused()
    }

    @Test
    fun `Left and Right on a picker's row stay on it rather than reaching the seek bar`() {
        showChannel()
        openSubtitlesFromTheBar()
        val before = controller.player.currentPosition

        press(Key.DirectionLeft)
        compose.onNodeWithText("Off").assertIsFocused()
        press(Key.DirectionRight)
        compose.onNodeWithText("Off").assertIsFocused()

        assertThat(compose.seekBarIsFocused()).isFalse()
        // A live stream plays on meanwhile; a seek would have jumped by far more than this.
        assertThat(controller.player.currentPosition).isIn(Range.closed(before, before + ONE_SECOND))
        assertThat(backs).isEqualTo(0)
    }

    @Test
    fun `the Aspect ratio picker keeps the highlight at its top and its bottom too`() {
        showChannel()
        openControls()
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        compose.onNodeWithText("Record").assertIsFocused()
        press(Key.DirectionRight)
        compose.onNodeWithText("Aspect ratio").assertIsFocused()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        compose.waitForIdle()
        compose.onNodeWithText("Fit").assertIsFocused()

        press(Key.DirectionUp)
        compose.onNodeWithText("Fit").assertIsFocused()
        compose.onNodeWithContentDescription("Close").assertIsNotFocused()

        press(Key.DirectionDown)
        press(Key.DirectionDown)
        compose.onNodeWithText("Stretch").assertIsFocused()
        press(Key.DirectionDown)
        compose.onNodeWithText("Stretch").assertIsFocused()
        compose.onNodeWithContentDescription("Subtitles").assertIsNotFocused()
    }

    @Test
    fun `Favourite and Record act on the channel and say what they'll do`() {
        showChannel()
        press(Key.Menu)
        inList("Add to Favourites").performClick()
        assertThat(favouriteToggles).isEqualTo(1)

        press(Key.Menu)
        inList("Record now").performClick()
        assertThat(recordToggles).isEqualTo(1)

        favourite = true
        recording = true
        press(Key.Menu)
        inList("Remove from Favourites").assertExists()
        inList("Stop recording").assertExists()
    }

    @Test
    fun `Menu doesn't open the list over the channel list`() {
        showChannel(queue = CHANNELS, currentId = 11L)
        press(Key.DirectionLeft)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)

        press(Key.Menu)

        compose.onNodeWithText("Sleep timer").assertDoesNotExist()
    }

    @Test
    fun `Menu doesn't open the list over a picker`() {
        showChannel()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(FOCUS_MILLIS)
        press(Key.DirectionDown)
        compose.onNodeWithText("Aspect ratio", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Fit").assertExists()

        press(Key.Menu)

        inList("Sleep timer").assertDoesNotExist()
    }

    @Test
    fun `the list doesn't open in picture-in-picture`() {
        PipState.setInPip(true)
        try {
            showChannel()

            press(Key.Menu)

            compose.onNodeWithText("Sleep timer").assertDoesNotExist()
        } finally {
            PipState.setInPip(false)
        }
    }

    @Test
    fun `going to picture-in-picture closes the list, and it stays closed coming back`() {
        showChannel()
        press(Key.Menu)
        inList("Sleep timer").assertExists()

        try {
            PipState.setInPip(true)
            compose.waitForIdle()
        } finally {
            PipState.setInPip(false)
        }
        compose.waitForIdle()

        compose.onNodeWithText("Sleep timer").assertDoesNotExist()
    }

    private companion object {
        const val FOCUS_MILLIS = 100L
        const val CARD_TIMEOUT_MILLIS = 5_000L
        const val CONTROLS_TIMEOUT_MILLIS = 6_000L
        const val ONE_SECOND = 1_000L

        val CHANNELS = listOf(
            PlaybackQueue.Item(10L, "One", logoUrl = null, number = 1),
            PlaybackQueue.Item(11L, "Two", logoUrl = null, number = 2),
        )
    }
}
