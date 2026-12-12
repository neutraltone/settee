/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.player

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.LayoutDirection
import app.opentv.ui.design.LineKey
import app.opentv.ui.design.alongLine

/** What the live player has up when a key comes in, as far as where the key goes. */
internal data class LiveScreen(
    /** The channel list or a picker, which owns the whole d-pad while it's up. */
    val overlayOpen: Boolean,
    val controlsVisible: Boolean,
    /** A failure trying again could fix, so Try again is on screen. */
    val retryableError: Boolean,
    /** Which of that failure's buttons has the Highlight. */
    val errorButton: ErrorButton = ErrorButton.TRY_AGAIN,
)

/** A live channel's error buttons, start to end. Report isn't always offered; Help always is. */
internal enum class ErrorButton { TRY_AGAIN, REPORT, HELP }

/** What a key press does in the live player. */
internal sealed interface LiveKey {
    /** Not this handler's: it goes on to whatever has focus, and Back then to the player's [backOnRelease]. */
    data object PassThrough : LiveKey

    /** The channel list, a picker or the control bar takes it: it moves their highlight or presses a row. */
    data object ToFocused : LiveKey

    data class Digit(val digit: Char) : LiveKey
    data class Zap(val delta: Int) : LiveKey
    data object OpenChannelList : LiveKey
    data object OpenQualities : LiveKey
    data object OpenOptions : LiveKey
    data object Reveal : LiveKey
    data object Retry : LiveKey
}

/**
 * Where a key pressed down in the live player goes. Media keys and a held OK are dealt with before
 * this. Left and Right follow [layoutDirection]: the channel list opens at the screen's start.
 */
internal fun liveKey(key: Key, screen: LiveScreen, layoutDirection: LayoutDirection = LayoutDirection.Ltr): LiveKey {
    val along = key.alongLine(layoutDirection)
    val digit = keyToDigit(key)
    return when {
        // Whatever has focus gets the first say, a picker above all (BackOnRelease).
        key == Key.Back || key == Key.Escape -> LiveKey.PassThrough
        // Typing a channel number jumps to it, TiviMate-style.
        digit != null -> LiveKey.Digit(digit)
        screen.overlayOpen -> LiveKey.ToFocused
        key == Key.Menu -> LiveKey.OpenOptions
        // With the controls up, the d-pad moves around them: Down reaches Subtitles and the pills, and
        // Up reaches close (docs/LOOK.md, Player). The channel keys still zap.
        screen.controlsVisible && key != Key.ChannelUp && key != Key.ChannelDown -> LiveKey.ToFocused
        screen.retryableError && movesBetweenButtons(key, along, screen.errorButton) -> LiveKey.ToFocused
        else -> overPicture(key, along, screen.retryableError)
    }
}

/**
 * Whether [key] is for the error's row of buttons, with the Highlight on [from]: Left and Right move
 * along it, and OK presses the ones after Try again. Up and Down still change channel, the key
 * towards the start from Try again opens the channel list, and the other from Help the qualities.
 */
private fun movesBetweenButtons(key: Key, along: LineKey?, from: ErrorButton): Boolean = when {
    along == LineKey.End -> from != ErrorButton.HELP
    along == LineKey.Start || key in OK_KEYS -> from != ErrorButton.TRY_AGAIN
    else -> false
}

/** With nothing over the picture, or Try again alone. */
private fun overPicture(key: Key, along: LineKey?, retryableError: Boolean): LiveKey = when {
    // This remote has no CH+/CH- keys, so up and down are the channel changer, a dead channel's too:
    // zapping away is how the viewer leaves it.
    key == Key.DirectionUp || key == Key.ChannelUp -> LiveKey.Zap(-1)
    key == Key.DirectionDown || key == Key.ChannelDown -> LiveKey.Zap(1)
    along == LineKey.Start -> LiveKey.OpenChannelList
    along == LineKey.End -> LiveKey.OpenQualities
    // The highlight's on Try again, but this handler sees OK before the button does.
    key in OK_KEYS -> if (retryableError) LiveKey.Retry else LiveKey.Reveal
    else -> LiveKey.PassThrough
}

/** Maps a remote's number keys (top row and numeric keypad) to a digit, or null for other keys. */
private fun keyToDigit(key: Key): Char? = when (key) {
    Key.Zero, Key.NumPad0 -> '0'
    Key.One, Key.NumPad1 -> '1'
    Key.Two, Key.NumPad2 -> '2'
    Key.Three, Key.NumPad3 -> '3'
    Key.Four, Key.NumPad4 -> '4'
    Key.Five, Key.NumPad5 -> '5'
    Key.Six, Key.NumPad6 -> '6'
    Key.Seven, Key.NumPad7 -> '7'
    Key.Eight, Key.NumPad8 -> '8'
    Key.Nine, Key.NumPad9 -> '9'
    else -> null
}
