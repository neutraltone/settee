/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.opentv.core.ErrorCode
import app.opentv.core.ViewerError
import app.opentv.ui.HelpButton
import app.opentv.ui.design.ButtonFlow
import app.opentv.ui.design.ERROR_DETAIL_TAG
import app.opentv.ui.design.ErrorMessage
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.ScreenFrame
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every error is one sentence with a quiet detail line under it (#166). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ErrorMessageTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `an error shows its sentence with the detail line under it`() {
        compose.setTvContent {
            ScreenFrame {
                ErrorMessage(
                    sentence = "Your provider refused this. Your account may be in use on another device, " +
                        "so stop it there and try again.",
                    detail = "P1 · IO bad HTTP status · HTTP 403 · HEVC, 1920x1080",
                )
            }
        }

        compose.onNodeWithText("Your provider refused this.", substring = true).assertExists()
        compose.onNodeWithTag(ERROR_DETAIL_TAG).assertTextEquals("P1 · IO bad HTTP status · HTTP 403 · HEVC, 1920x1080")
        captureScreen("ds_error_message")
    }

    @Test
    fun `an error with nothing known for its detail line draws no empty line`() {
        compose.setTvContent {
            ScreenFrame { ErrorMessage(sentence = "This didn't play. Try again, or pick something else.", detail = "") }
        }

        compose.onAllNodesWithTag(ERROR_DETAIL_TAG).assertCountEquals(0)
    }

    private val stopped = ViewerError("The stream stopped.", "HTTP 403", ErrorCode.P12)

    @Test
    fun `an error's Help ends its detail line, above its buttons, and is Up from them`() {
        compose.setTvContent {
            ScreenFrame {
                ErrorMessage(
                    stopped.sentence,
                    stopped.detailLine,
                    help = { HelpButton(stopped) },
                    actions = { ButtonFlow { PillButton("Try again", {}) } },
                )
            }
        }
        val tryAgain = compose.onNode(hasText("Try again") and hasClickAction())
        val detail = compose.onNodeWithTag(ERROR_DETAIL_TAG, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val help = compose.helpButton().getUnclippedBoundsInRoot()

        // On the detail line: after its words, level with them.
        assertThat(help.left.value).isAtLeast(detail.right.value)
        assertThat(help.top.value).isAtMost(detail.top.value)
        assertThat(help.bottom.value).isAtLeast(detail.bottom.value)
        assertThat(help.bottom.value).isAtMost(tryAgain.getUnclippedBoundsInRoot().top.value)

        tryAgain.requestFocus()
        tryAgain.performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()
        compose.helpButton().assertIsFocused()
        captureScreen("ds_error_message_help")
    }

    @Test
    fun `coming Down onto an error lands on its buttons, not the Help above them`() {
        compose.setTvContent {
            ScreenFrame {
                Column {
                    PillButton("Play", {})
                    ErrorMessage(
                        stopped.sentence,
                        stopped.detailLine,
                        textAlign = TextAlign.Start,
                        help = { HelpButton(stopped) },
                        actions = { ButtonFlow { PillButton("Try again", {}) } },
                    )
                }
            }
        }
        val play = compose.onNode(hasText("Play") and hasClickAction())
        play.requestFocus()
        play.performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()

        compose.onNode(hasText("Try again") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun `a detail line too long for its space gives way to Help, which stays on screen`() {
        compose.setTvContent {
            ScreenFrame {
                ErrorMessage(
                    stopped.sentence,
                    "P12 · IO bad HTTP status · HTTP 403 · HEVC, 1920x1080 · Sent to Settee",
                    Modifier.width(320.dp),
                    help = { HelpButton(stopped) },
                )
            }
        }

        val help = compose.helpButton().getUnclippedBoundsInRoot()
        assertThat(help.right.value).isAtMost(48f + 320f)
    }
}
