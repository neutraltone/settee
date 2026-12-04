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
import androidx.compose.ui.unit.dp

/** How a pill shows its label. */
sealed interface PillLabel {
    /** No label: the icon alone, which then names the pill. */
    data object IconOnly : PillLabel

    data object Whole : PillLabel

    /** Cut to [width] with an ellipsis. */
    data class Cut(val width: Dp) : PillLabel
}

/**
 * How each pill in a row [rowWidth] pixels wide shows its label, so the row is never scrolled or wrapped:
 * where they don't all fit, the pills share the width, the shortest keeping their whole label and the
 * longest cut to an ellipsis, and a pill whose label can't keep a recognisable start shows its icon alone
 * (docs/LOOK.md, Pills). Measured here rather than left to the Row, which gave the first pills all they
 * wanted and squeezed the last until their labels wrapped and were clipped.
 */
@Composable
fun rememberPillLabels(
    labels: List<String>,
    rowWidth: Int,
    gap: Dp,
    padding: Dp,
    icon: Dp,
    iconGap: Dp,
): List<PillLabel> {
    val natural = rememberNaturalWidths(labels)
    return with(LocalDensity.current) {
        fitLabels(
            natural,
            room = rowWidth - gap.roundToPx() * (labels.size - 1),
            labelled = (padding * 2 + icon + iconGap).roundToPx(),
            iconOnly = (padding * 2 + icon).roundToPx(),
            shortest = MinPillLabel.roundToPx(),
        ).let { pillLabels(it, natural) }
    }
}

/**
 * As [rememberPillLabels], but no label is ever cut: where they don't all fit, the pill with the
 * Highlight ([highlighted], an index into [labels], or null when it's elsewhere) keeps its whole
 * label, and the longest of the others show their icon alone until the rest fit (docs/LOOK.md, Details).
 * For a page's buttons, where a row of cut labels read as squashed and a label is only needed to say
 * what OK will do.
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
 * How wide each pill's label may be, in pixels, given the labels' [natural] widths and the [room]
 * the pills have between their gaps; null for a pill shown as its icon alone. A pill takes
 * [labelled] around its label, or [iconOnly] without one. Labels share what's left evenly, any
 * shorter than an even share keeping their own width; when that share is under [shortest], the
 * longest label goes, its pill to its icon, and the rest share again.
 */
internal fun fitLabels(natural: List<Int>, room: Int, labelled: Int, iconOnly: Int, shortest: Int): List<Int?> {
    // A pixel each in hand, so rounding between this sum and the Row's never squeezes the last pill.
    val usable = room - natural.size
    val shown = natural.indices.toMutableList()
    var share = 0
    while (shown.isNotEmpty()) {
        val budget = usable - labelled * shown.size - iconOnly * (natural.size - shown.size)
        share = evenShare(shown.map { natural[it] }, budget)
        if (share >= shortest) break
        shown.remove(shown.maxBy { natural[it] })
    }
    return natural.indices.map { if (it in shown) minOf(natural[it], share) else null }
}

/**
 * The widest each of [wanted] may be for them to add up to [budget], those under it keeping their
 * own; as wide as the widest when they all fit.
 */
private fun evenShare(wanted: List<Int>, budget: Int): Int {
    var left = budget
    wanted.sorted().forEachIndexed { index, width ->
        val share = left / (wanted.size - index)
        if (width > share) return share
        left -= width
    }
    return wanted.maxOrNull() ?: 0
}

/**
 * How wide each pill's label is, in pixels, given the labels' [natural] widths and the [room] the pills
 * have between their gaps; null for a pill shown as its icon alone. The [highlighted] pill keeps its whole
 * label, cut only when the others as icons still leave it too little; of the rest, the longest show their
 * icon alone until the others fit whole. A pill takes [labelled] around its label, or [iconOnly] without.
 */
internal fun wholeLabels(natural: List<Int>, highlighted: Int?, room: Int, labelled: Int, iconOnly: Int): List<Int?> {
    // A pixel each in hand, as in fitLabels.
    val usable = room - natural.size
    val shown = natural.indices.toMutableSet()
    fun width() = shown.sumOf { natural[it] + labelled } + (natural.size - shown.size) * iconOnly
    while (width() > usable) {
        val longest = shown.filter { it != highlighted }.maxByOrNull { natural[it] } ?: break
        shown.remove(longest)
    }
    return natural.indices.map { index ->
        when {
            index !in shown -> null
            index == highlighted -> minOf(natural[index], usable - (width() - natural[index]))
                .takeIf { it > 0 }
            else -> natural[index]
        }
    }
}

/** The least of a label worth showing, about four letters and an ellipsis; any less and it's the icon alone. */
private val MinPillLabel = 44.dp
