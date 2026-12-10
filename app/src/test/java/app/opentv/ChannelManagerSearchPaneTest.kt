/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.opentv.data.model.Channel
import app.opentv.data.repo.LineupChannel
import app.opentv.ui.ChannelsViewModel
import app.opentv.ui.SearchAnswer
import app.opentv.ui.channels.ChannelManagerSearchPane
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Plain Application: OpenTvApp schedules WorkManager on start, which a lone composable doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChannelManagerSearchPaneTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val query = TextFieldState()

    private var leftToRail = false
    private lateinit var view: View
    private val device = DeviceKeyboard(compose) { view }

    /** What the search has answered; null answers whatever is typed, at once. */
    private var answer by mutableStateOf<SearchAnswer<ChannelsViewModel.Row>?>(null)

    private fun show(results: List<ChannelsViewModel.Row> = emptyList()) {
        compose.setTvContent {
            view = LocalView.current
            ChannelManagerSearchPane(
                query = query,
                results = answer ?: SearchAnswer(query.text.trim().toString(), results),
                onToggle = {},
                onOptions = {},
                onExitLeft = {
                    leftToRail = true
                    true
                },
            )
        }
        compose.waitForIdle()
    }

    @Test
    fun `what the device keyboard types becomes the search`() {
        show()
        assertThat(device.highlighted()).isTrue()

        device.type("news")

        assertThat(query.text.toString()).isEqualTo("news")
        captureScreen("channel_manager_search")
    }

    @Test
    fun `Down from the search box moves the highlight onto the first match`() {
        query.setTextAndPlaceCursorAtEnd("news")
        show(results = listOf(channelRow("Sky News"), channelRow("BBC News")))

        device.remote(KeyEvent.KEYCODE_DPAD_DOWN)

        compose.onNode(hasText("Sky News", substring = true) and hasClickAction()).assertIsFocused()
        captureScreen("channel_manager_search_results")
    }

    @Test
    fun `Left from the start of the search box goes back to the categories`() {
        show()

        device.remote(KeyEvent.KEYCODE_DPAD_LEFT)

        assertThat(leftToRail).isTrue()
    }

    @Test
    fun `Left goes back to the categories once the cursor has been moved to the start`() {
        show()
        device.type("news")
        repeat(4) { device.remote(KeyEvent.KEYCODE_DPAD_LEFT) }
        assertThat(leftToRail).isFalse()

        device.remote(KeyEvent.KEYCODE_DPAD_LEFT)

        assertThat(leftToRail).isTrue()
    }

    @Test
    fun `Left inside typed text moves the cursor and stays in the box`() {
        query.setTextAndPlaceCursorAtEnd("news")
        show()

        device.remote(KeyEvent.KEYCODE_DPAD_LEFT)

        assertThat(leftToRail).isFalse()
        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `"No channels match" waits until the search has answered what's typed`() {
        query.setTextAndPlaceCursorAtEnd("b")
        answer = SearchAnswer("b", emptyList())
        show()

        query.setTextAndPlaceCursorAtEnd("bb")
        compose.waitForIdle()

        compose.onNodeWithText("Keep typing…").assertExists()
        compose.onNodeWithText(NO_MATCH, substring = true).assertDoesNotExist()

        answer = SearchAnswer("bb", emptyList())
        compose.waitForIdle()

        compose.onNodeWithText("No channels match “bb”", substring = true).assertExists()
        captureScreen("channel_manager_search_no_match")
    }

    @Test
    fun `the last matches stay while the next letter is searched`() {
        query.setTextAndPlaceCursorAtEnd("news")
        answer = SearchAnswer("news", listOf(channelRow("Sky News")))
        show()

        query.setTextAndPlaceCursorAtEnd("newsx")
        compose.waitForIdle()

        compose.onNodeWithText("Sky News", substring = true).assertExists()
        compose.onNodeWithText(NO_MATCH, substring = true).assertDoesNotExist()

        answer = SearchAnswer("newsx", emptyList())
        compose.waitForIdle()

        compose.onNodeWithText("Sky News", substring = true).assertDoesNotExist()
        compose.onNodeWithText(NO_MATCH, substring = true).assertExists()
    }

    private fun channelRow(name: String): ChannelsViewModel.Row {
        val channel = Channel(
            id = name.hashCode().toLong(),
            sourceId = 1,
            streamId = name,
            name = name,
            streamUrl = "https://example.com/$name.ts",
            categoryId = null,
            logoUrl = "https://example.com/$name.png",
            epgChannelId = null,
            number = null,
        )
        return ChannelsViewModel.Row(LineupChannel(channel, listOf(channel)))
    }
}

private const val NO_MATCH = "No channels match"
