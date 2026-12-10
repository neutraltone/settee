/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import kotlin.math.ceil

/**
 * A list still loading, as a list of full-width rows lays them out: blank rows [rowHeight] tall and
 * [gap] apart, as many as reach the bottom, pulsing as one layer ([rememberSkeletonPulse]). None can
 * take the Highlight.
 */
@Composable
fun SkeletonRows(rowHeight: Dp, gap: Dp, modifier: Modifier = Modifier) {
    val pulse = rememberSkeletonPulse()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val rows = ceil((maxHeight.bounded(FALLBACK_HEIGHT) + gap) / (rowHeight + gap)).toInt().coerceAtLeast(1)
        Column(pulse, verticalArrangement = Arrangement.spacedBy(gap)) {
            repeat(rows) { Box(Modifier.fillMaxWidth().height(rowHeight).blank(SetteeShapes.Card)) }
        }
    }
}
