/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * A row of buttons still loading: a blank pill where each of [buttons] will stand, pulsing as one layer
 * ([rememberSkeletonPulse]). Each is the size of the [PillButton] with that label and icon, set by an
 * invisible one, fitted to the row's width as [rememberButtonLabels] fits the real row, with the Highlight
 * on the first, where it lands. So the row lands on them without moving, at any font size or language.
 *
 * None can take the Highlight, and none is heard: the label a pill stands for may yet change, as Play to
 * Resume. Tests find the row by [SKELETON_BUTTONS].
 */
@Composable
fun SkeletonButtons(buttons: List<SkeletonButton>, modifier: Modifier = Modifier) {
    val pulse = rememberSkeletonPulse()
    BoxWithConstraints(modifier) {
        val fits = rememberButtonLabels(buttons.map { it.label }, 0, constraints.maxWidth, SetteeSpace.CardGap)
        Row(
            horizontalArrangement = Arrangement.spacedBy(SetteeSpace.CardGap),
            modifier = pulse.testTag(SKELETON_BUTTONS).clearAndSetSemantics {},
        ) {
            buttons.forEachIndexed { index, button ->
                Box {
                    PillButton(
                        label = button.label,
                        onClick = {},
                        modifier = Modifier.alpha(0f),
                        icon = button.icon,
                        enabled = false,
                        fit = fits.getOrElse(index) { PillLabel.Whole },
                    )
                    Box(Modifier.matchParentSize().blank(SetteeShapes.Pill))
                }
            }
        }
    }
}

/** A button a [SkeletonButtons] row holds the place of: its label and icon, which set its pill's size. */
class SkeletonButton(val label: String, val icon: ImageVector)

/** What tests find a [SkeletonButtons] row by. */
const val SKELETON_BUTTONS = "skeleton-buttons"
