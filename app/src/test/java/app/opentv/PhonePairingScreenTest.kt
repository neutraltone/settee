/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.opentv.core.ErrorCode
import app.opentv.core.ViewerError
import app.opentv.pairing.PairingServer
import app.opentv.ui.onboarding.Listening
import app.opentv.ui.onboarding.PairingConnecting
import app.opentv.ui.onboarding.PairingFailed
import app.opentv.ui.onboarding.PairingStarting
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
class PhonePairingScreenTest {

    @get:Rule
    val compose = createComposeRule()

    // A fixed session rather than PairingServer's, whose address and tokens change every run.
    private val session = PairingServer.Session(
        url = "http://192.168.0.14:41234/?t=0123456789abcdef",
        confirmCode = "482913",
        host = "192.168.0.14",
        port = 41234,
        shortToken = "k7mx4ht",
    )

    @Test
    fun `a phone that can't scan the QR code is shown an address it can type`() {
        compose.setTvContent {
            // Laid out as PhonePairingScreen lays it out.
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Listening(session, onCancel = {})
            }
        }

        compose.onNodeWithText("192.168.0.14:41234/k7mx4ht").assertIsDisplayed()
        captureScreen("phone_pairing_listening")
    }

    @Test
    fun `when pairing has stopped, Try again has the Highlight, with Help after Type it here`() {
        compose.setTvContent {
            PairingFailed(ViewerError("The code ran out.", "TimedOut", ErrorCode.D1), onTryAgain = {}, onTypeHere = {})
        }

        compose.onNodeWithText("Try again").assertIsFocused()
        captureScreen("phone_pairing_failed")
        repeat(2) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            compose.waitForIdle()
        }
        compose.assertHelpOpens("/docs/troubleshooting#D1")
    }

    @Test
    fun `while pairing gets ready, the aerial TV waits`() {
        compose.setTvContent { PairingStarting() }

        compose.onNodeWithContentDescription("Getting pairing ready").assertIsDisplayed()
        captureScreen("phone_pairing_starting")
    }

    @Test
    fun `once the phone has sent the details, the aerial TV waits over what's happening`() {
        compose.setTvContent { PairingConnecting() }

        compose.onNodeWithContentDescription("Still working").assertIsDisplayed()
        compose.onNodeWithText("Got it. Connecting to your provider…").assertIsDisplayed()
        captureScreen("phone_pairing_connecting")
    }
}
