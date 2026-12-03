/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/**
 * One of a screen's rows of cards as the Highlight sees it (Home's, For you's): its list key and its
 * cards' keys, in order. Home's rows still on their way are among them with no cards; For you's aren't.
 */
internal class PickRow(val key: String, val items: List<String>)

/**
 * A card the viewer picked on Home or For you: its row and the card's key, with where each stood, so the
 * Highlight has somewhere to go if the card itself has gone by the time they come back. [rowIndex] is
 * among the [PickRow]s, which isn't always where the row is in the list.
 */
internal data class RowPick(val row: String, val rowIndex: Int, val item: String, val index: Int) {
    companion object {
        val Saver = listSaver<RowPick?, Any>(
            save = { pick -> pick?.run { listOf(row, rowIndex, item, index) }.orEmpty() },
            restore = {
                it.takeIf {
                    it.size == 4
                }?.let { RowPick(it[0] as String, it[1] as Int, it[2] as String, it[3] as Int) }
            },
        )
    }
}

/**
 * Where the Highlight goes on coming back to a screen after [pick], given the [rows] it has now. Null
 * while the pick's own row is still on its way, or no row has any cards: see [restoreWaitsOn].
 */
internal fun restoreTarget(rows: List<PickRow>, pick: RowPick): RowPick? {
    val rowIndex = rows.indexOfFirst { it.key == pick.row }
    if (rowIndex < 0) {
        // The whole row has gone (its last Favourite removed, say): the row that now stands where it
        // stood takes the Highlight, as it does when a row goes while the viewer is on the screen. A
        // row still on its way has no card to take it, so the next one down does, or else the nearest up.
        val below = rows.indices.firstOrNull { it >= pick.rowIndex && rows[it].items.isNotEmpty() }
        val index = below ?: rows.indexOfLast { it.items.isNotEmpty() }
        return rows.getOrNull(index)?.let { RowPick(it.key, index, it.items.first(), 0) }
    }
    val items = rows[rowIndex].items
    val index = items.indexOf(pick.item).takeIf { it >= 0 } ?: pick.index.coerceAtMost(items.lastIndex)
    return items.getOrNull(index)?.let { RowPick(pick.row, rowIndex, it, index) }
}

/**
 * The index of the row still on its way that holds the Highlight until [restoreTarget] has a card for
 * it: the pick's own, or the one where it stood. Null when there's a card already, or no rows at all.
 */
private fun restoreWaitsOn(rows: List<PickRow>, pick: RowPick): Int? {
    if (rows.isEmpty() || restoreTarget(rows, pick) != null) return null
    return rows.indexOfFirst { it.key == pick.row }.takeIf { it >= 0 } ?: pick.rowIndex.coerceAtMost(rows.lastIndex)
}

/**
 * The Highlight on the place of the [row] a picked card is still to land in, held by the place's first
 * card until then. [onLeft] when the viewer moves off it, so the card landing doesn't pull the
 * Highlight back; losing it because the place went isn't that.
 */
@Stable
internal class WaitingPlace(private val row: State<String?>, private val onLeft: State<() -> Unit>) {
    private var holder: String? = null
    private val requester = FocusRequester()

    private val modifier = Modifier.focusRequester(requester).onFocusChanged {
        if (it.isFocused) {
            holder = row.value
        } else if (holder != null && holder == row.value) {
            holder = null
            onLeft.value()
        }
    }

    /** For the first card of [place], a row's key, when it's the one waited on; else [otherwise]. */
    fun modifierFor(place: String, otherwise: Modifier?): Modifier? = if (place == row.value) modifier else otherwise

    fun takeHighlight() {
        runCatching { requester.requestFocus() }
    }
}

/** Where the Highlight waits while [pick]'s card has yet to land in [rows], which [column] draws in the same order. */
@Composable
internal fun rememberWaitingPlace(
    rows: List<PickRow>,
    pick: RowPick?,
    column: LazyListState,
    onLeft: () -> Unit,
): WaitingPlace {
    val index = pick?.let { restoreWaitsOn(rows, it) }
    val row = index?.let { rows[it].key }
    val rowNow = rememberUpdatedState(row)
    val left = rememberUpdatedState(onLeft)
    val waiting = remember { WaitingPlace(rowNow, left) }
    LaunchedEffect(row) {
        if (index == null) return@LaunchedEffect
        column.scrollToItem(index)
        withFrameNanos {}
        waiting.takeHighlight()
    }
    return waiting
}
