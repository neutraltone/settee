/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.opentv.R
import app.opentv.ui.design.AerialTv
import app.opentv.ui.design.AerialTvSize
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.ScreenFrame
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
 * Where Details' buttons will be, while a Hero drawn from a handed-over title waits for them (#766): blank
 * and exactly as tall as the row, so nothing moves when the buttons take it, with the small aerial TV in it
 * once the wait passes [AERIAL_TV_AFTER_MILLIS]. Nothing in it can take the Highlight: until the stored
 * reads are back, the main button may yet change from Play to Resume under it.
 */
@Composable
internal fun HeldButtonRow() {
    val slow = waitedLong()
    Box(contentAlignment = Alignment.CenterStart) {
        // A button that can't be seen, reached or heard sets the height, so it matches the real row at any
        // font size, where a fixed height would drift from it.
        PillButton(
            label = " ",
            onClick = {},
            icon = Icons.Filled.PlayArrow,
            enabled = false,
            modifier = Modifier.alpha(0f).clearAndSetSemantics {},
        )
        if (slow) AerialTv(stringResource(R.string.vod_detail_loading), size = AerialTvSize.Small)
    }
}

/** [LoadingDetail]'s, for tests that Details came back without it (#758). */
internal const val LOADING_DETAIL_TAG = "loading_detail"
