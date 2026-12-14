/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection

/*
 * Compose mirrors layouts in Arabic and Persian, but not what's drawn or moved by hand: a
 * translationX, a gradient or a line at x = 0 stays on the left. These turn "towards the end" and
 * "from the start" into screen directions, the way LineKey does for the remote's keys (#803).
 */

/** The sign of a move towards the end of a line: right in left-to-right, left in right-to-left. */
val LayoutDirection.towardsEnd: Float get() = if (this == LayoutDirection.Rtl) -1f else 1f

/** Where the start edge of something [width] wide is, from its left: its right edge in right-to-left. */
fun LayoutDirection.startEdge(width: Float): Float = if (this == LayoutDirection.Rtl) width else 0f

/**
 * Where a strip [length] wide against the start edge of something [width] wide begins, from its left:
 * at 0, or [length] short of the right edge in right-to-left. For a clip or a rect drawn at an x.
 */
fun LayoutDirection.startStripLeft(width: Float, length: Float): Float =
    if (this == LayoutDirection.Rtl) width - length else 0f

/**
 * A horizontal gradient whose [colorStops] run from the start edge of something [width] wide, over
 * [length] towards its end: right to left in Arabic and Persian, so a fade stays under the text it
 * darkens.
 */
fun startToEndGradient(
    layoutDirection: LayoutDirection,
    width: Float,
    vararg colorStops: Pair<Float, Color>,
    length: Float = width,
): Brush {
    val start = layoutDirection.startEdge(width)
    return Brush.horizontalGradient(
        *colorStops,
        startX = start,
        endX = start + length * layoutDirection.towardsEnd,
    )
}
