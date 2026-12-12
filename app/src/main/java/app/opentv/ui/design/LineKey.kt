/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.LayoutDirection

/**
 * The remote's Left or Right as the layout reads it: towards where a line starts, or where it ends.
 * In Arabic and Persian the screen mirrors, so the key towards the side menu is Right, and a
 * handler that checked for Left would send the Highlight the wrong way (#802).
 */
enum class LineKey { Start, End }

/**
 * Which way along a line [this] key goes in [layoutDirection], or null for any key but Left and
 * Right. Up and Down don't mirror. Not for a playback timeline: the seek bar keeps Left as back.
 */
fun Key.alongLine(layoutDirection: LayoutDirection): LineKey? {
    val rtl = layoutDirection == LayoutDirection.Rtl
    return when (this) {
        Key.DirectionLeft -> if (rtl) LineKey.End else LineKey.Start
        Key.DirectionRight -> if (rtl) LineKey.Start else LineKey.End
        else -> null
    }
}

/** The focus search towards this end of a line in [layoutDirection]: Compose's own Left and Right don't mirror. */
fun LineKey.focusDirection(layoutDirection: LayoutDirection): FocusDirection {
    val rtl = layoutDirection == LayoutDirection.Rtl
    return when (this) {
        LineKey.Start -> if (rtl) FocusDirection.Right else FocusDirection.Left
        LineKey.End -> if (rtl) FocusDirection.Left else FocusDirection.Right
    }
}

/**
 * Puts the Highlight in the row [this] is on, at the card nearest the row's start, as a press from
 * the side menu or a sidebar would. A plain requestFocus enters a group at its leftmost child
 * whatever the layout direction, which in right-to-left is the far end of the row: entering it
 * moving towards the end does it from the start's side. For a single row: a group of rows would be
 * entered at the bottom one in right-to-left.
 */
fun FocusRequester.enterRow(layoutDirection: LayoutDirection): Boolean =
    requestFocus(LineKey.End.focusDirection(layoutDirection))
