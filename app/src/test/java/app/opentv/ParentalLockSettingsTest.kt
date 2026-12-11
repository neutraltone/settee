/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.text.InputType
import android.view.KeyEvent
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.test.espresso.Espresso
import app.opentv.ui.settings.SettingsMemory
import app.opentv.ui.settings.SettingsScreen
import app.opentv.ui.settings.SettingsSection
import app.opentv.ui.settings.SettingsTags
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings › Parental lock's PIN: entering it, setting it, and the wait after five wrong ones, which
 * each count once (#503).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParentalLockSettingsTest {

    private val compose = createComposeRule()

    /** The graph's clock, which the pane times a wait by: moved on by hand, to end one. */
    private var now = System.currentTimeMillis()

    // Settings of its own, so a wait it starts can't reach another test's PIN.
    @get:Rule
    val testGraph = TestGraph(compose, name = "parental-lock-settings-test", clock = { now })

    private val graph = testGraph.graph
    private lateinit var view: View
    private val device = DeviceKeyboard(compose) { view }

    private fun show(memory: SettingsMemory = SettingsMemory(SettingsSection.Parental), onBack: () -> Unit = {}) =
        compose.setTvContent {
            view = LocalView.current
            SettingsScreen(
                memory = memory,
                onBack = onBack,
                onAddProvider = {},
                onEditProvider = {},
                onOpenChannels = {},
                onOpenLockedCategories = {},
                openSubtitles = null,
            )
        }

    private fun press(vararg keys: Int) = keys.forEach(device::remote)

    private fun highlighted() = compose.onNode(isFocused())

    private fun paneTitle() = compose.onNodeWithTag(SettingsTags.PANE_TITLE)

    private fun waitFor(text: String) = compose.onAllNodes(hasText(text)).onFirst().assertExists()

    private fun lockedWithPin() {
        graph.settings.setPin("1234")
        graph.settings.forgetPinEntry()
    }

    @Test
    fun `Parental lock shows only Enter your PIN until the PIN is entered, then its settings until the app closes`() {
        lockedWithPin()
        val memory = SettingsMemory(SettingsSection.Parental)
        var showing by mutableStateOf(true)
        compose.setTvContent {
            view = LocalView.current
            if (showing) {
                SettingsScreen(
                    memory = memory,
                    onBack = { showing = false },
                    onAddProvider = {},
                    onEditProvider = {},
                    onOpenChannels = {},
                    onOpenLockedCategories = {},
                    openSubtitles = null,
                )
            }
        }
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        highlighted().assertTextContains("Enter your PIN")
        compose.onNodeWithText("Show hidden categories now").assertDoesNotExist()
        captureScreen("settings_parental_locked")

        press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.entryKeyboard().run {
            assertThat(connection().first.inputType)
                .isEqualTo(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
            type("9999")
            compose.onNodeWithText("That isn't the PIN. Try again.").assertExists()
            pressAction()

            // Four more wrong make five, which start a wait the PIN entry says the length of.
            listOf("0000", "1111", "2222", "3333").forEach { replaceAll(it) }
            waitFor("Too many wrong PINs. Try again in 1 minute.")
            captureScreen("settings_parental_pin_wait")

            now += WAIT_MILLIS
            replaceAll("1234")
            pressAction()
        }
        waitFor("Show hidden categories now")
        compose.onNodeWithText("Enter your PIN").assertDoesNotExist()
        paneTitle().assertTextContains("Parental lock")
        highlighted().assertTextContains("Show hidden categories now")
        captureScreen("settings_parental")

        // Leaving Settings doesn't lock it again: only closing the app does.
        Espresso.pressBack()
        Espresso.pressBack()
        compose.runOnIdle { assertThat(showing).isFalse() }
        showing = true
        compose.onNodeWithText("Show hidden categories now").assertExists()
    }

    @Test
    fun `a wrong PIN refused as it's typed and again on Save counts as one try`() {
        lockedWithPin()
        show()
        press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
        compose.entryKeyboard().run {
            type("9999")
            compose.onNodeWithText("That isn't the PIN. Try again.").assertExists()
            pressAction()
            pressAction()
        }
        compose.waitForIdle()

        // Three more wrong PINs start no wait; a fourth makes five, which does.
        repeat(3) { graph.settings.checkPin("0000", now) }
        assertThat(graph.settings.pinWaitRunningUntil(now)).isNull()
        graph.settings.checkPin("0000", now)
        assertThat(graph.settings.pinWaitRunningUntil(now)).isNotNull()
    }

    @Test
    fun `during a wait, Enter your PIN turns the right PIN away and Back still leaves`() {
        lockedWithPin()
        repeat(5) { graph.settings.checkPin("0000", now) }
        show()
        press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor("Too many wrong PINs. Try again in 1 minute.")

        compose.entryKeyboard().run {
            type("1234")
            pressAction()
        }
        compose.waitForIdle()
        assertThat(graph.settings.pinEntered.value).isFalse()
        compose.onNodeWithText("Too many wrong PINs. Try again in 1 minute.").assertExists()

        // Back leaves, onto the row that opened it.
        Espresso.pressBack()
        compose.onNodeWithText("Too many wrong PINs. Try again in 1 minute.").assertDoesNotExist()
        highlighted().assertTextContains("Enter your PIN")
    }

    @Test
    fun `a PIN typed during a wait isn't tried when the wait ends, only once it's saved`() {
        lockedWithPin()
        repeat(5) { graph.settings.checkPin("0000", now) }
        show()
        press(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)
        compose.entryKeyboard().run {
            type("1234")
            now += WAIT_MILLIS
            compose.mainClock.advanceTimeBy(WAIT_MILLIS)
            compose.onNodeWithText("Too many wrong PINs. Try again in 1 minute.").assertDoesNotExist()

            // Tried, the right PIN would have opened the settings and forgotten the wait.
            assertThat(graph.settings.pinEntered.value).isFalse()
            assertThat(graph.settings.pinLockout.value.waits).isEqualTo(1)

            pressAction()
        }
        waitFor("Show hidden categories now")
    }

    @Test
    fun `with no PIN, Parental lock shows its settings and sets a PIN typed twice`() {
        graph.settings.clearPin()
        show()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Show hidden categories now").assertExists()

        compose.onNodeWithText("Set a PIN").requestFocus()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        compose.entryKeyboard().run {
            type("2468")
            pressAction()
        }
        compose.onNodeWithText("Type the PIN again").assertExists()
        compose.entryKeyboard().run {
            type("2468")
            pressAction()
        }

        compose.runOnIdle { assertThat(graph.settings.pinIsSet.value).isTrue() }
        assertThat(graph.settings.verifyPin("2468")).isTrue()
        compose.onNodeWithText("Change the PIN").assertExists()
    }

    private companion object {
        const val WAIT_MILLIS = 60_000L
    }
}
