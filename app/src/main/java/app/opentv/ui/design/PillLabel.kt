/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp

/** How a pill shows its label. */
sealed interface PillLabel {
    /** No label: the icon alone, which then names the pill. */
    data object IconOnly : PillLabel

    data object Whole : PillLabel

    /** Cut to [width] with an ellipsis. */
    data class Cut(val width: Dp) : PillLabel
}

/**
 * How each pill in a row [rowWidth] pixels wide shows its label, so the row is never scrolled or wrapped
 * and no label is cut: where they don't all fit, the pill with the Highlight ([highlighted], an index
 * into [labels], or null when it's elsewhere) keeps its whole label, and all the others show their icon
 * alone (docs/LOOK.md, Pills and Details). A row of labels cut to an
 * ellipsis read as squashed, and a label is only needed to say what OK will do. Measured here rather
 * than left to the Row, which gave the first pills all they wanted and squeezed the last until their
 * labels wrapped and were clipped.
 */
@Composable
fun rememberWholeLabels(
    labels: List<String>,
    highlighted: Int?,
    rowWidth: Int,
    gap: Dp,
    padding: Dp,
    icon: Dp,
    iconGap: Dp,
): List<PillLabel> {
    val natural = rememberNaturalWidths(labels)
    return with(LocalDensity.current) {
        wholeLabels(
            natural,
            highlighted,
            room = rowWidth - gap.roundToPx() * (labels.size - 1),
            labelled = (padding * 2 + icon + iconGap).roundToPx(),
            iconOnly = (padding * 2 + icon).roundToPx(),
        ).let { pillLabels(it, natural) }
    }
}

/**
 * Whether a row [rowWidth] pixels wide has room for [labels]' pills as [rememberWholeLabels] lays them
 * out at the narrowest: the longest label whole beside every other pill's icon. A phone held upright
 * hasn't, even for the icons alone, and the last pills were squeezed to slivers; there the row scrolls
 * instead, every label whole, and the Highlight brings each pill into view.
 */
@Composable
fun rememberPillsFit(labels: List<String>, rowWidth: Int, gap: Dp, padding: Dp, icon: Dp, iconGap: Dp): Boolean {
    val natural = rememberNaturalWidths(labels)
    return with(LocalDensity.current) {
        pillsFit(
            natural,
            room = rowWidth - gap.roundToPx() * (labels.size - 1),
            labelled = (padding * 2 + icon + iconGap).roundToPx(),
            iconOnly = (padding * 2 + icon).roundToPx(),
        )
    }
}

/** [rememberPillsFit]'s sum, in pixels, with [wholeLabels]' pixel in hand for each pill. */
internal fun pillsFit(natural: List<Int>, room: Int, labelled: Int, iconOnly: Int): Boolean =
    natural.isEmpty() || (natural.max() + labelled + iconOnly * (natural.size - 1) <= room - natural.size)

/** Each of [labels]' widths in the face Text will draw it in, so these are the widths the Row will find. */
@Composable
private fun rememberNaturalWidths(labels: List<String>): List<Int> {
    val measurer = rememberTextMeasurer()
    val locale = LocalConfiguration.current.locales[0]
    return remember(labels, locale, measurer) {
        labels.map { label ->
            measurer.measure(label, SetteeType.Body.forText(label, locale), maxLines = 1, softWrap = false).size.width
        }
    }
}

private fun Density.pillLabels(fits: List<Int?>, natural: List<Int>): List<PillLabel> = fits.mapIndexed { index, fit ->
    when {
        fit == null -> PillLabel.IconOnly
        fit < natural[index] -> PillLabel.Cut(fit.toDp())
        else -> PillLabel.Whole
    }
}

/**
 * How wide each pill's label is, in pixels, given the labels' [natural] widths and the [room] the pills
 * have between their gaps; null for a pill shown as its icon alone. Where they don't all fit whole, every
 * pill but the [highlighted] one shows its icon alone, and that one keeps its whole label, cut only when
 * the row is too narrow even for that. A pill takes [labelled] around its label, or [iconOnly] without.
 *
 * All the others rather than only the longest: dropping labels by length took them from whichever words
 * happened to be longest in the language, which read as random, and the row changed from one language
 * to the next.
 */
internal fun wholeLabels(natural: List<Int>, highlighted: Int?, room: Int, labelled: Int, iconOnly: Int): List<Int?> {
    // A pixel each in hand, so rounding between this sum and the Row's never squeezes the last pill.
    val usable = room - natural.size
    if (natural.sumOf { it + labelled } <= usable) return natural
    return natural.indices.map { index ->
        if (index != highlighted) return@map null
        val left = usable - iconOnly * (natural.size - 1) - labelled
        minOf(natural[index], left).takeIf { it > 0 }
    }
}
