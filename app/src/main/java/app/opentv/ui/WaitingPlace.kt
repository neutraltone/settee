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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester

/**
 * The Highlight on the place a pick being restored waits at, held by the place's first card until
 * there's a card to go to. The pick is let go of ([onPick] with null) when the viewer moves off, so a
 * card landing later doesn't pull the Highlight back.
 */
@Stable
internal class WaitingPlace(
    private val place: State<RestoreTo.Place?>,
    private val pick: State<RowPick?>,
    private val row: State<String?>,
    private val onPick: (RowPick?) -> Unit,
) {
    private val highlight = PlaceHighlight(row, onHeld = ::stayHere, onLeft = { onPick(null) })

    // Waiting where the pick's row stood, as that has gone: this row is the pick from here, or another
    // landing first would move the Highlight off it. It has no card yet, so its first will do.
    private fun stayHere() {
        val here = place.value ?: return
        if (pick.value?.row != here.row) onPick(RowPick(here.row, here.rowIndex, item = "", index = 0))
    }

    /** For the first card of the place [key], a row's key, when it's the one waited at; else [otherwise]. */
    fun modifierFor(key: String, otherwise: Modifier?): Modifier? =
        if (key == row.value) highlight.modifier else otherwise

    /** If the place can't take the Highlight, [fallback] does, rather than leave the remote with nothing to move. */
    fun takeHighlight(fallback: FocusRequester) {
        if (highlight.request()) return
        onPick(null)
        runCatching { fallback.requestFocus() }
    }
}

/** The place [pick] waits at in [column], if it's to wait ([to]); [onPick] as what's being restored changes. */
@Composable
internal fun rememberWaitingPlace(
    to: RestoreTo?,
    pick: RowPick?,
    column: LazyListState,
    fallback: FocusRequester,
    onPick: (RowPick?) -> Unit,
): WaitingPlace {
    val place = to as? RestoreTo.Place
    val placeNow = rememberUpdatedState(place)
    val pickNow = rememberUpdatedState(pick)
    val rowNow = rememberUpdatedState(place?.row)
    val waiting = remember { WaitingPlace(placeNow, pickNow, rowNow, onPick) }
    LaunchedEffect(place?.row) {
        if (place == null) return@LaunchedEffect
        column.scrollToItem(place.rowIndex)
        withFrameNanos {}
        waiting.takeHighlight(fallback)
    }
    return waiting
}
