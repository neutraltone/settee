/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.opentv.core.ServerProblem
import app.opentv.pairing.ManagerServer
import app.opentv.pairing.PairingServer
import app.opentv.ui.design.ActionButton
import app.opentv.ui.settings.ManagerContent
import app.opentv.ui.settings.PhoneQrPanel
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where Try again is a row of its own, Help is the next thing Down (#283). */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TryAgainWithHelpTest {

    private val compose = createComposeRule()

    @get:Rule
    val testGraph = TestGraph(compose)

    private fun tryAgain() = compose.onNode(hasText("Try again") and hasClickAction())

    private fun SemanticsNodeInteraction.press(key: Key) {
        performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    @Test
    fun `Manage on phone or laptop's Try again has Help below it`() {
        var started = 0
        compose.setTvContent {
            Column { ManagerContent(ManagerServer.State.Failed(ServerProblem.TIMED_OUT), { started++ }, {}) }
        }
        tryAgain().requestFocus()
        captureScreen("settings_manager_failed")

        tryAgain().press(Key.DirectionDown)
        compose.helpButton().assertIsFocused()
        captureScreen("settings_manager_failed_help")
        compose.assertHelpOpens("/docs/troubleshooting#D5")

        compose.helpButton().press(Key.DirectionUp)
        tryAgain().assertIsFocused().press(Key.DirectionCenter)
        assertThat(started).isEqualTo(1)
    }

    @Test
    fun `Help stays clear of Done whatever stopped the phone's QR code`() {
        var problem by mutableStateOf(ServerProblem.NO_NETWORK)
        compose.setTvContent {
            Column {
                PhoneQrPanel(
                    PairingServer.State.Failed(problem, "IO"),
                    onRetry = {},
                    wording = testGraph.graph.errorWording,
                    codeSize = 200.dp,
                )
                ActionButton("Done", onClick = {})
            }
        }
        ServerProblem.entries.forEach {
            problem = it
            compose.waitForIdle()
            val help = compose.helpButton().getUnclippedBoundsInRoot()
            val done = compose.onNode(hasText("Done") and hasClickAction()).getUnclippedBoundsInRoot()
            assertWithMessage("$it").that(help.bottom.value).isAtMost(done.top.value)
        }
    }

    @Test
    fun `a phone's QR code that couldn't start has Help between Try again and Done`() {
        compose.setTvContent {
            Column {
                PhoneQrPanel(
                    PairingServer.State.Failed(ServerProblem.NO_NETWORK),
                    onRetry = {},
                    wording = testGraph.graph.errorWording,
                    codeSize = 200.dp,
                )
                ActionButton("Done", onClick = {})
            }
        }
        tryAgain().requestFocus()
        captureScreen("phone_qr_failed")

        tryAgain().press(Key.DirectionDown)
        compose.helpButton().assertIsFocused().assertIsDisplayed()
        captureScreen("phone_qr_failed_help")
        compose.assertHelpOpens("/docs/troubleshooting#D3")

        compose.helpButton().press(Key.DirectionDown)
        compose.onNode(hasText("Done") and hasClickAction()).assertIsFocused().press(Key.DirectionUp)
        compose.helpButton().assertIsFocused().press(Key.DirectionUp)
        tryAgain().assertIsFocused()
    }
}
