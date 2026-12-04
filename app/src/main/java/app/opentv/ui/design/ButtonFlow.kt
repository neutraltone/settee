/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * An error's buttons, [gap] apart. They carry on to a second line where the language's words are too long
 * for one: a plain row would squeeze the last ones until their words were cut off.
 */
@Composable
fun ButtonFlow(
    gap: Dp = BUTTON_GAP,
    alignment: Alignment.Horizontal = Alignment.CenterHorizontally,
    buttons: @Composable () -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(gap, alignment),
        verticalArrangement = Arrangement.spacedBy(gap),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { buttons() }
}

private val BUTTON_GAP = 12.dp
