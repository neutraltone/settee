/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.compose.runtime.saveable.listSaver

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

/** Where the Highlight goes on coming back to a screen after a pick ([restoreTo]). */
internal sealed interface RestoreTo {
    data class Card(val pick: RowPick) : RestoreTo

    /** The place of the row [row], still on its way, until there's a card to go to. */
    data class Place(val row: String, val rowIndex: Int) : RestoreTo
}

/** Where the Highlight goes on coming back to a screen after [pick], given the [rows] it has now. */
internal fun restoreTo(rows: List<PickRow>, pick: RowPick): RestoreTo? {
    val own = rows.indexOfFirst { it.key == pick.row }
    val rowIndex = if (own >= 0) own else rowInPlaceOf(rows, pick)
    val row = rows.getOrNull(rowIndex)
    return when {
        row == null -> null
        row.items.isEmpty() -> RestoreTo.Place(row.key, rowIndex)
        else -> {
            val still = row.items.indexOf(pick.item).takeIf { it >= 0 }
            val index = if (own < 0) 0 else still ?: pick.index.coerceAtMost(row.items.lastIndex)
            RestoreTo.Card(RowPick(row.key, rowIndex, row.items[index], index))
        }
    }
}

/**
 * The index of the row that takes the Highlight when [pick]'s whole row has gone (its last Favourite
 * removed, say): the one that now stands where it stood, as when a row goes while the viewer is on the
 * screen. One still on its way has no card to take it, so the next one down does, or else the nearest
 * up; with no cards anywhere, the place standing there holds it. -1 with no [rows] at all.
 */
private fun rowInPlaceOf(rows: List<PickRow>, pick: RowPick): Int {
    fun hasCards(index: Int) = rows[index].items.isNotEmpty()
    return rows.indices.firstOrNull { it >= pick.rowIndex && hasCards(it) }
        ?: rows.indices.lastOrNull(::hasCards)
        ?: pick.rowIndex.coerceAtMost(rows.lastIndex)
}
