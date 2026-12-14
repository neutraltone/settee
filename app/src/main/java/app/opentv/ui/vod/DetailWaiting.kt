/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.opentv.R
import app.opentv.ui.design.AerialTv
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.SkeletonButton
import app.opentv.ui.design.SkeletonButtons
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
 * Where Details' buttons will be, while a Hero drawn from a handed-over title waits for them (#766): a
 * skeleton pill for each of [buttons] ([SkeletonButtons]), so the page waits as its rows do. The small aerial
 * TV sat here once, and looked like a stray icon where the buttons go.
 */
@Composable
internal fun HeldButtonRow(buttons: List<HeldButton>) {
    SkeletonButtons(buttons.map { SkeletonButton(stringResource(it.label), it.icon) })
}

/**
 * A button on Details: its label and icon as the page draws it, so a [HeldButtonRow] holding its place is
 * the size it will be.
 */
internal class HeldButton(@StringRes val label: Int, val icon: ImageVector)

/**
 * The buttons Details draw, read by both the real rows and the [HeldButtonRow]s that wait for them, so a
 * change to one changes the other and the held row stays the size of the row that replaces it.
 */
internal object DetailButton {
    val Play = HeldButton(R.string.vod_play, Icons.Filled.PlayArrow)
    val Favourite = HeldButton(R.string.common_favourite, Icons.Outlined.StarOutline)
    val MarkWatched = HeldButton(R.string.options_mark_watched, Icons.Filled.Check)
}

/** The buttons every film's Details have, whatever else the film adds. */
internal val FILM_HELD_BUTTONS = listOf(DetailButton.Play, DetailButton.Favourite, DetailButton.MarkWatched)

/** The buttons a show's Details have while its episodes may still be coming. */
internal val SHOW_HELD_BUTTONS = listOf(DetailButton.Play, DetailButton.Favourite)

/** [LoadingDetail]'s, for tests that Details came back without it (#758). */
internal const val LOADING_DETAIL_TAG = "loading_detail"
