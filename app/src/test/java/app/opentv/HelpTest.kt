/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import app.opentv.core.ErrorCode
import app.opentv.core.HelpTopic
import app.opentv.core.ViewerError
import app.opentv.ui.HelpButton
import app.opentv.ui.TitleWithHelp
import app.opentv.ui.design.ActionButton
import app.opentv.ui.design.ButtonFlow
import app.opentv.ui.design.SetteeColors
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Help button, as a test finds it: [nth] where a screen has more than one. */
fun ComposeContentTestRule.helpButton(nth: Int = 0): SemanticsNodeInteraction =
    onAllNodes(hasText("Help") and hasClickAction())[nth]

/**
 * With the Highlight on [help]: OK opens the panel, which shows the page ending [address], and Back
 * closes it with the Highlight back on [help].
 */
fun ComposeContentTestRule.assertHelpOpens(address: String, help: () -> SemanticsNodeInteraction = { helpButton() }) {
    help().assertIsFocused().performClick()
    waitForIdle()
    onNode(hasText(address, substring = true)).assertIsInSidePanel()
    onNode(hasText("Close") and isFocused()).assertExists()
    onNodeWithContentDescription("QR code for this help page").assertExists()
    pressBackOnPanel()
    waitForIdle()
    onNodeWithContentDescription("QR code for this help page").assertDoesNotExist()
    help().assertIsFocused()
}

/** Help: a button that opens a panel with a page's address and QR code (#305). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HelpTest {

    @get:Rule
    val compose = createComposeRule()

    private fun show(help: @Composable () -> Unit) {
        compose.setTvContent(help)
        compose.helpButton().requestFocus()
    }

    @Test
    fun `an error's Help shows its troubleshooting entry, and Back returns to Help`() {
        show { HelpButton(ViewerError("The stream stopped.", "HTTP 403", ErrorCode.P12)) }

        compose.assertHelpOpens("/docs/troubleshooting#P12")
        compose.helpButton().performClick()
        compose.onNodeWithText("What this error means and what to try.").assertIsInSidePanel()
        captureScreen("help_panel_error")
    }

    @Test
    fun `an error saved before codes opens the top of the troubleshooting page`() {
        show { HelpButton(ViewerError("The stream stopped.", "HTTP 403")) }

        compose.assertHelpOpens("/docs/troubleshooting")
        compose.helpButton().performClick()
        compose.onNodeWithText("#", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a topic's Help says what its page is about, and Close puts the Highlight back`() {
        show { HelpButton(HelpTopic.STALKER) }

        compose.helpButton().performClick()
        compose.onNodeWithText("How to add a Stalker portal, step by step.").assertIsInSidePanel()
        captureScreen("help_panel_topic")
        compose.pressKeyOnPanel(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.waitForIdle()
        compose.helpButton().assertIsFocused()
    }

    @Test
    fun `Help rests as quiet words with no fill, and takes the coral Highlight like any button`() {
        compose.setTvContent {
            ButtonFlow {
                ActionButton("Try again", onClick = {})
                HelpButton(ViewerError("The stream stopped.", "HTTP 403", ErrorCode.P12))
            }
        }
        compose.onNodeWithText("Try again").requestFocus()

        assertThat(helpFill()).isEqualTo(SetteeColors.Background)
        captureScreen("help_button_resting")

        compose.helpButton().requestFocus()

        assertThat(helpFill()).isEqualTo(SetteeColors.Accent)
        captureScreen("help_button_highlighted")
    }

    @Test
    fun `a title's Help follows its words, not the far end of the line`() {
        compose.setTvContent { TitleWithHelp("M3U playlist", HelpTopic.M3U) }

        val title = compose.onNodeWithText("M3U playlist").getUnclippedBoundsInRoot()
        val help = compose.helpButton().getUnclippedBoundsInRoot()
        assertThat(help.left.value).isAtLeast(title.right.value)
        // Its icon 24 dp after the title: the pill's own 18 dp of room, then 6.
        assertThat(help.left.value - title.right.value).isAtMost(8f)
    }

    /** What's drawn just inside Help's left end, clear of its icon and words. */
    private fun helpFill(): Color {
        compose.waitForIdle()
        val bounds = compose.helpButton().fetchSemanticsNode().boundsInRoot
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        // A fifth of its height in from the left: inside the pill, before the icon starts.
        return pixels[(bounds.left + bounds.height / 5).toInt(), bounds.center.y.toInt()]
    }
}
