/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * A button: a pill on a Raised fill, solid coral with dark text while it has the Highlight (docs/LOOK.md).
 * One that isn't [enabled] has quiet text and the Highlight passes over it.
 */
@Composable
fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    HighlightSurface(
        onClick = onClick,
        style = HighlightStyle.Button,
        modifier = modifier,
        enabled = enabled,
    ) { highlighted ->
        val colour = when {
            highlighted -> SetteeColors.OnAccent
            enabled -> SetteeColors.Text
            else -> SetteeColors.QuietText
        }
        Row(
            Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(22.dp))
            Text(label, style = SetteeType.Body, color = colour, maxLines = 1)
        }
    }
}

/**
 * A button for an aside, such as Help: [icon] and [label] in Quiet text with no fill behind them, so
 * it doesn't compete with the buttons that act. With the Highlight it's an ordinary coral button.
 * Every button needs a resting fill to read as one, except this: its icon says it can be pressed.
 */
@Composable
fun QuietButton(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    HighlightSurface(onClick = onClick, style = HighlightStyle.QuietButton, modifier = modifier) { highlighted ->
        val colour = if (highlighted) SetteeColors.OnAccent else SetteeColors.QuietText
        Row(
            // 8 dp, not a button's 10: the icon is taller than a line of text, and with the Highlight this
            // has to be the same height as the buttons beside it.
            Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = colour, modifier = Modifier.size(20.dp))
            Text(label, style = SetteeType.Body, color = colour, maxLines = 1)
        }
    }
}
