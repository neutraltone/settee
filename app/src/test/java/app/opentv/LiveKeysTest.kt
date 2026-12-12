/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.LayoutDirection
import app.opentv.ui.player.ErrorButton
import app.opentv.ui.player.LiveKey
import app.opentv.ui.player.LiveScreen
import app.opentv.ui.player.OK_KEYS
import app.opentv.ui.player.liveKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Where the live player sends a key press, by what's on screen (#370). Robolectric only so Compose's
 * [Key] has Android's key codes behind it, whatever its companion reads when it loads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LiveKeysTest {

    private val nothingShowing = LiveScreen(overlayOpen = false, controlsVisible = false, retryableError = false)
    private val retryableError = nothingShowing.copy(retryableError = true)

    @Test
    fun `with nothing showing, OK opens the controls`() {
        for (ok in OK_KEYS) assertThat(liveKey(ok, nothingShowing)).isEqualTo(LiveKey.Reveal)
    }

    @Test
    fun `on an error trying again could fix, OK tries again rather than opening the controls`() {
        for (ok in OK_KEYS) assertThat(liveKey(ok, retryableError)).isEqualTo(LiveKey.Retry)
    }

    @Test
    fun `on an error trying again could fix, up and down still change channel, whichever button is highlighted`() {
        val screens = listOf(
            retryableError,
            retryableError.copy(errorButton = ErrorButton.REPORT),
            retryableError.copy(errorButton = ErrorButton.HELP),
        )
        for (screen in screens) {
            assertThat(liveKey(Key.DirectionUp, screen)).isEqualTo(LiveKey.Zap(-1))
            assertThat(liveKey(Key.ChannelUp, screen)).isEqualTo(LiveKey.Zap(-1))
            assertThat(liveKey(Key.DirectionDown, screen)).isEqualTo(LiveKey.Zap(1))
            assertThat(liveKey(Key.ChannelDown, screen)).isEqualTo(LiveKey.Zap(1))
        }
    }

    @Test
    fun `on Try again, Right goes to the next button, and OK still tries again`() {
        assertThat(liveKey(Key.DirectionRight, retryableError)).isEqualTo(LiveKey.ToFocused)
        assertThat(liveKey(Key.DirectionLeft, retryableError)).isEqualTo(LiveKey.OpenChannelList)
        for (ok in OK_KEYS) assertThat(liveKey(ok, retryableError)).isEqualTo(LiveKey.Retry)
    }

    @Test
    fun `on Report, OK presses it, and Left and Right go to the buttons beside it`() {
        val onReport = retryableError.copy(errorButton = ErrorButton.REPORT)

        for (ok in OK_KEYS) assertThat(liveKey(ok, onReport)).isEqualTo(LiveKey.ToFocused)
        assertThat(liveKey(Key.DirectionLeft, onReport)).isEqualTo(LiveKey.ToFocused)
        assertThat(liveKey(Key.DirectionRight, onReport)).isEqualTo(LiveKey.ToFocused)
    }

    @Test
    fun `on Help, OK presses it, Left goes back along the buttons, and Right opens the qualities`() {
        val onHelp = retryableError.copy(errorButton = ErrorButton.HELP)

        for (ok in OK_KEYS) assertThat(liveKey(ok, onHelp)).isEqualTo(LiveKey.ToFocused)
        assertThat(liveKey(Key.DirectionLeft, onHelp)).isEqualTo(LiveKey.ToFocused)
        assertThat(liveKey(Key.DirectionRight, onHelp)).isEqualTo(LiveKey.OpenQualities)
    }

    @Test
    fun `Back is left to whatever has focus, and then the player's own Back step, whatever is showing`() {
        val screens = listOf(
            nothingShowing,
            retryableError,
            retryableError.copy(controlsVisible = true),
            retryableError.copy(overlayOpen = true),
        )
        for (screen in screens) {
            assertThat(liveKey(Key.Back, screen)).isEqualTo(LiveKey.PassThrough)
            assertThat(liveKey(Key.Escape, screen)).isEqualTo(LiveKey.PassThrough)
        }
    }

    @Test
    fun `on an error trying again could fix, digits still start a channel number`() {
        assertThat(liveKey(Key.Seven, retryableError)).isEqualTo(LiveKey.Digit('7'))
        assertThat(liveKey(Key.NumPad0, retryableError)).isEqualTo(LiveKey.Digit('0'))
    }

    @Test
    fun `with the controls up over an error, OK presses the control and the channel keys still zap`() {
        val barUp = retryableError.copy(controlsVisible = true)

        assertThat(liveKey(Key.DirectionCenter, barUp)).isEqualTo(LiveKey.ToFocused)
        assertThat(liveKey(Key.ChannelDown, barUp)).isEqualTo(LiveKey.Zap(1))
    }

    @Test
    fun `with the channel list over an error, it keeps the d-pad`() {
        val listOpen = retryableError.copy(overlayOpen = true)

        assertThat(liveKey(Key.DirectionCenter, listOpen)).isEqualTo(LiveKey.ToFocused)
    }

    @Test
    fun `with nothing showing, left opens the channel list, right the qualities, and Menu the options`() {
        assertThat(liveKey(Key.DirectionLeft, nothingShowing)).isEqualTo(LiveKey.OpenChannelList)
        assertThat(liveKey(Key.DirectionRight, nothingShowing)).isEqualTo(LiveKey.OpenQualities)
        assertThat(liveKey(Key.Menu, nothingShowing)).isEqualTo(LiveKey.OpenOptions)
    }

    @Test
    fun `in Arabic, with nothing showing, the key towards the start opens the channel list and the other the qualities`() {
        assertThat(liveKey(Key.DirectionRight, nothingShowing, LayoutDirection.Rtl)).isEqualTo(LiveKey.OpenChannelList)
        assertThat(liveKey(Key.DirectionLeft, nothingShowing, LayoutDirection.Rtl)).isEqualTo(LiveKey.OpenQualities)
    }

    @Test
    fun `in Arabic, the error's buttons run right to left, with the keys past either end opening the panels`() {
        val onHelp = retryableError.copy(errorButton = ErrorButton.HELP)

        assertThat(liveKey(Key.DirectionLeft, retryableError, LayoutDirection.Rtl)).isEqualTo(LiveKey.ToFocused)
        assertThat(liveKey(Key.DirectionRight, retryableError, LayoutDirection.Rtl)).isEqualTo(LiveKey.OpenChannelList)
        assertThat(liveKey(Key.DirectionRight, onHelp, LayoutDirection.Rtl)).isEqualTo(LiveKey.ToFocused)
        assertThat(liveKey(Key.DirectionLeft, onHelp, LayoutDirection.Rtl)).isEqualTo(LiveKey.OpenQualities)
    }

    @Test
    fun `another key with nothing showing passes through`() {
        assertThat(liveKey(Key.Info, nothingShowing)).isEqualTo(LiveKey.PassThrough)
    }
}
