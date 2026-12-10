/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.test.espresso.Espresso
import app.opentv.ui.settings.SettingsMemory
import app.opentv.ui.settings.SettingsScreen
import app.opentv.ui.settings.SettingsSection
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Enter your PIN after wrong PINs: each counts once, and five start a wait it says the length of (#503). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParentalPinWaitTest {

    private val compose = createComposeRule()

    // Settings of its own, so a wait it starts can't reach another test's PIN.
    @get:Rule
    val testGraph = TestGraph(compose, name = "parental-pin-wait-test")

    private val graph = testGraph.graph
    private lateinit var view: View
    private val device = DeviceKeyboard(compose) { view }

    private fun show(memory: SettingsMemory) = compose.setTvContent {
        view = LocalView.current
        SettingsScreen(
            memory = memory,
            onBack = {},
            onAddProvider = {},
            onEditProvider = {},
            onOpenChannels = {},
            onOpenLockedCategories = {},
            openSubtitles = null,
        )
    }

    private fun press(vararg keys: Int) = keys.forEach(device::remote)

    private fun highlighted() = compose.onNode(isFocused())

    private fun waitFor(text: String) = compose.onAllNodes(hasText(text)).onFirst().assertExists()

    @Test
    fun `a wrong PIN refused as it's typed and again on Save counts as one try`() {
        graph.settings.setPin("1234")
        graph.settings.forgetPinEntry()
        show(SettingsMemory(SettingsSection.Parental))
        press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
        compose.entryKeyboard().run {
            type("9999")
            compose.onNodeWithText("That isn't the PIN. Try again.").assertExists()
            pressAction()
            pressAction()
        }
        compose.waitForIdle()

        // Three more wrong PINs start no wait; a fourth makes five, which does.
        repeat(3) { graph.settings.checkPin("0000") }
        assertThat(graph.settings.pinWaitEndsAt()).isNull()
        graph.settings.checkPin("0000")
        assertThat(graph.settings.pinWaitEndsAt()).isNotNull()
    }

    @Test
    fun `after five wrong PINs, Enter your PIN says when to try again and turns the right PIN away`() {
        graph.settings.setPin("1234")
        graph.settings.forgetPinEntry()
        repeat(5) { graph.settings.checkPin("0000") }
        show(SettingsMemory(SettingsSection.Parental))
        press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("Too many wrong PINs. Try again in 1 minute.")
        captureScreen("settings_parental_pin_wait")

        compose.entryKeyboard().run {
            type("1234")
            pressAction()
        }
        compose.waitForIdle()
        assertThat(graph.settings.pinEntered.value).isFalse()
        compose.onNodeWithText("Too many wrong PINs. Try again in 1 minute.").assertExists()

        // Back still leaves, onto the row that opened it.
        Espresso.pressBack()
        compose.onNodeWithText("Too many wrong PINs. Try again in 1 minute.").assertDoesNotExist()
        highlighted().assertTextContains("Enter your PIN")
    }
}
