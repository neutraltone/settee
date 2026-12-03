/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

/**
 * One row of a settings list, with one target: OK, or a tap, calls [onClick]. What sits at its end
 * says what OK does:
 *
 * - [switch]: a [Switch] in that state, which OK flips.
 * - [value]: the current choice and a chevron, for a row that opens a choice or an entry screen.
 * - [opens]: a chevron alone, for a row that opens a screen of its own.
 * - none: an action, or an item in a list.
 *
 * [note] is a quiet line under the label, such as which Profile a setting belongs to, or an error's
 * sentence, left out when blank; [detail] is that error's code, kind, status and format, in a smaller
 * quiet line (LOOK.md, Voice), never left out where an error has one. [onOptions] gives the row
 * options (hold Select), for an item with more to do than its main thing.
 *
 * [lifted] draws the row as picked up to be moved ([HighlightStyle.LiftedRow]), and [leading] goes
 * before the label, such as the grip a finger drags that row by.
 */
@Composable
fun ListRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    note: String? = null,
    detail: String? = null,
    switch: Boolean? = null,
    opens: Boolean = value != null,
    onOptions: (() -> Unit)? = null,
    lifted: Boolean = false,
    leading: (@Composable RowScope.(highlighted: Boolean) -> Unit)? = null,
) {
    HighlightSurface(
        onClick = onClick,
        style = if (lifted) HighlightStyle.LiftedRow else HighlightStyle.ListRow,
        onOptions = onOptions,
        modifier = modifier
            .fillMaxWidth()
            .semantics { if (switch != null) toggleableState = ToggleableState(switch) },
    ) { focused ->
        val valueWidth = value?.let { rememberValueRoom(label, opens = opens, switch = switch != null) }
        // A lifted row keeps its Raised fill, where coral's On accent text would be too dark to read.
        val highlighted = focused && !lifted
        val text = if (highlighted) SetteeColors.OnAccent else SetteeColors.Text
        val quiet = if (highlighted) SetteeColors.OnAccent else SetteeColors.QuietText
        Row(
            Modifier.fillMaxWidth().heightIn(min = ROW_HEIGHT).padding(horizontal = SIDE, vertical = TOP_BOTTOM),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.let {
                it(highlighted)
                Spacer(Modifier.width(SIDE))
            }
            Column(Modifier.weight(1f)) {
                Text(label, SetteeType.RowTitle, color = text, maxLines = 2)
                note?.takeIf { it.isNotBlank() }?.let {
                    Text(it, SetteeType.Body, color = quiet, maxLines = NOTE_LINES)
                }
                detail?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        SetteeType.Body,
                        color = quiet,
                        maxLines = 1,
                        modifier = Modifier.testTag(ERROR_DETAIL_TAG),
                    )
                }
            }
            value?.let {
                Spacer(Modifier.width(SIDE))
                Text(it, SetteeType.Body, color = quiet, maxLines = 1, modifier = valueWidth ?: Modifier)
            }
            if (opens) {
                Spacer(Modifier.width(GAP))
                Text(CHEVRON, SetteeType.RowTitle, color = quiet)
            }
            switch?.let {
                Spacer(Modifier.width(SIDE))
                Switch(on = it, highlighted = highlighted)
            }
        }
    }
}

/**
 * The width a value may take: all it needs where [label] fits on one line beside it, otherwise at
 * least half the room, so a long value (a network drive's path) is cut short rather than the label.
 * The Row measures the value before the label, which has the weight, so left alone a value could
 * take all but a letter of the label's room; held to half everywhere, a long value beside a short
 * label was cut with room to spare (#507). [opens] and [switch] say what comes after the value,
 * which is measured after it and needs its room kept.
 */
@Composable
private fun rememberValueRoom(label: String, opens: Boolean, switch: Boolean): Modifier {
    val measurer = rememberTextMeasurer()
    val locale = LocalConfiguration.current.locales[0]
    val density = LocalDensity.current
    val (labelPx, afterPx) = remember(label, opens, switch, locale, density, measurer) {
        val labelStyle = SetteeType.RowTitle.forText(label, locale)
        val labelPx = measurer.measure(label, labelStyle, maxLines = 1, softWrap = false).size.width
        val chevronPx = if (opens) {
            measurer.measure(CHEVRON, SetteeType.RowTitle.forLocale(locale)).size.width +
                with(density) { GAP.roundToPx() }
        } else {
            0
        }
        val switchPx = if (switch) with(density) { (SIDE + TRACK_WIDTH).roundToPx() } else 0
        labelPx to chevronPx + switchPx
    }
    return Modifier.layout { measurable, constraints ->
        val limited = if (constraints.hasBoundedWidth) {
            val room = (constraints.maxWidth - afterPx).coerceAtLeast(0)
            constraints.copy(minWidth = 0, maxWidth = maxOf(room / 2, room - labelPx - ROUNDING_PX))
        } else {
            constraints
        }
        val placeable = measurable.measure(limited)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

/**
 * A switch's look, for a [ListRow] to show its state. It can't take the Highlight itself: the row
 * is the one target, and OK on the row flips it. On the row's coral fill a coral track would
 * vanish, so a highlighted switch draws in dark instead.
 */
@Composable
fun Switch(on: Boolean, highlighted: Boolean, modifier: Modifier = Modifier) {
    val track = when {
        highlighted -> SetteeColors.OnAccent
        on -> SetteeColors.Accent
        else -> SetteeColors.Raised
    }
    val thumb = when {
        highlighted && on -> SetteeColors.Accent
        on -> SetteeColors.Text
        else -> SetteeColors.QuietText
    }
    Box(
        modifier
            .size(width = TRACK_WIDTH, height = TRACK_HEIGHT)
            .background(track, SetteeShapes.Pill)
            .padding(THUMB_INSET),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(TRACK_HEIGHT - THUMB_INSET * 2).background(thumb, SetteeShapes.Pill))
    }
}

// Room for a whole explanation beside a value, which a TV row has no other way to show.
private const val NOTE_LINES = 4
private val ROW_HEIGHT = 52.dp
private val SIDE = 10.dp

/** A [ListRow]'s own inset, so text set under a row can start where its label does. */
val ListRowInset = SIDE
private val TOP_BOTTOM = 8.dp
private val GAP = 8.dp
private val TRACK_WIDTH = 44.dp
private val TRACK_HEIGHT = 24.dp
private val THUMB_INSET = 3.dp
private const val CHEVRON = "›"

// A pixel in hand, so rounding between the label's measure and the Row's never wraps the label.
private const val ROUNDING_PX = 1
