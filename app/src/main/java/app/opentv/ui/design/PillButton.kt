/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A button: a pill on a Raised fill, solid coral with dark text while it has the Highlight (docs/LOOK.md).
 * One that isn't [enabled] has quiet text and the Highlight passes over it. In a row of them that may not
 * all fit, [fit] is how it shows its label ([rememberButtonLabels]); one shown as its icon alone needs an
 * [icon]. Menu, a held OK or a long press calls [onOptions], where there is one.
 */
@Composable
fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    fit: PillLabel = PillLabel.Whole,
    onOptions: (() -> Unit)? = null,
) {
    HighlightSurface(
        onClick = onClick,
        style = HighlightStyle.Button,
        modifier = modifier,
        onOptions = onOptions,
        enabled = enabled,
    ) { highlighted ->
        val colour = when {
            highlighted -> SetteeColors.OnAccent
            enabled -> SetteeColors.Text
            else -> SetteeColors.QuietText
        }
        Row(
            Modifier.padding(horizontal = ButtonPadding, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(ButtonIconGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) PillIcon(icon, label, fit, colour, ButtonIcon)
            if (fit != PillLabel.IconOnly) {
                Text(
                    label,
                    style = SetteeType.Body,
                    color = colour,
                    maxLines = 1,
                    modifier = if (fit is PillLabel.Cut) Modifier.widthIn(max = fit.width) else Modifier,
                )
            }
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

/**
 * A pill's [icon], [size] across and tinted [tint], named [label] where [fit] shows it alone. Then it
 * stands on an empty line of the label's text, so the pill is as tall as the labelled ones beside it,
 * whatever the font size: sized from the icon alone, it shrank under them as the font grew.
 */
@Composable
fun PillIcon(icon: ImageVector, label: String, fit: PillLabel, tint: Color, size: Dp) {
    val alone = fit == PillLabel.IconOnly
    Box(contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label.takeIf { alone }, tint = tint, modifier = Modifier.size(size))
        if (alone) Text("", style = SetteeType.Body, modifier = Modifier.width(0.dp))
    }
}

/**
 * How each [PillButton] with an icon shows its label, in a row of them [rowWidth] pixels wide, [gap] apart,
 * with the Highlight on the [highlighted] one (an index into [labels]), if any: whole or not at all
 * ([rememberWholeLabels]).
 */
@Composable
fun rememberButtonLabels(labels: List<String>, highlighted: Int?, rowWidth: Int, gap: Dp): List<PillLabel> =
    rememberWholeLabels(labels, highlighted, rowWidth, gap, ButtonPadding, ButtonIcon, ButtonIconGap)

private val ButtonPadding = 22.dp
private val ButtonIcon = 22.dp
private val ButtonIconGap = 8.dp
