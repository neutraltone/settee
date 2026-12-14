/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.opentv.R
import app.opentv.ui.design.AerialTv
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeShapes
import app.opentv.ui.design.SetteeSpace
import app.opentv.ui.design.rememberSkeletonPulse
import kotlinx.coroutines.delay

/* What Movie Details and Series Details show while they wait to draw their content. */

/**
 * Details before the title's stored row has been read: only the background, with no words, as the read
 * usually takes a frame or two and anything drawn would flicker. If it ever takes longer than
 * [AERIAL_TV_AFTER_MILLIS], the full-size aerial TV appears, as on any other screen that isn't rows
 * (docs/LOOK.md, Waiting).
 */
@Composable
internal fun LoadingDetail() {
    val slow = waitedLong()
    ScreenFrame(Modifier.testTag(LOADING_DETAIL_TAG)) {
        if (slow) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AerialTv(stringResource(R.string.vod_detail_loading))
            }
        }
    }
}

/** Whether this has been composed for [AERIAL_TV_AFTER_MILLIS]: a wait long enough to show the aerial TV for. */
@Composable
private fun waitedLong(): Boolean {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(AERIAL_TV_AFTER_MILLIS)
        slow = true
    }
    return slow
}

private const val AERIAL_TV_AFTER_MILLIS = 500L

/**
 * Where Details' buttons will be, while a Hero drawn from a handed-over title waits for them (#766): a blank
 * pill for each of [buttons], under the skeletons' one slow pulse, so the page waits as its rows do. The
 * small aerial TV sat here once, and looked like a stray icon where the buttons go.
 *
 * Each pill is the size of the real button with that label and icon, set by an invisible one, so it matches
 * at any font size and the row lands on it without moving. Nothing in it can take the Highlight or be heard:
 * until the stored reads are back the main button may yet change from Play to Resume, so the pills say nothing.
 */
@Composable
internal fun HeldButtonRow(buttons: List<HeldButton>) {
    val pulse = rememberSkeletonPulse()
    Row(
        horizontalArrangement = Arrangement.spacedBy(SetteeSpace.CardGap),
        modifier = pulse.testTag(SKELETON_BUTTONS).clearAndSetSemantics {},
    ) {
        for (button in buttons) {
            Box {
                PillButton(
                    label = stringResource(button.label),
                    onClick = {},
                    icon = button.icon,
                    enabled = false,
                    modifier = Modifier.alpha(0f),
                )
                Box(Modifier.matchParentSize().background(SetteeColors.Surface, SetteeShapes.Pill))
            }
        }
    }
}

/** A button a [HeldButtonRow] holds the place of: its label and icon, which set its pill's size. */
internal class HeldButton(@StringRes val label: Int, val icon: ImageVector)

/** The buttons every film's Details have, whatever else the film adds. */
internal val FILM_HELD_BUTTONS = listOf(
    HeldButton(R.string.vod_play, Icons.Filled.PlayArrow),
    HeldButton(R.string.common_favourite, Icons.Outlined.StarOutline),
    HeldButton(R.string.options_mark_watched, Icons.Filled.Check),
)

/** The buttons every show's Details have. */
internal val SHOW_HELD_BUTTONS = listOf(
    HeldButton(R.string.vod_play, Icons.Filled.PlayArrow),
    HeldButton(R.string.common_favourite, Icons.Outlined.StarOutline),
)

/** [HeldButtonRow]'s, for tests. */
internal const val SKELETON_BUTTONS = "skeleton_buttons"

/** [LoadingDetail]'s, for tests that Details came back without it (#758). */
internal const val LOADING_DETAIL_TAG = "loading_detail"
