/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusRequester
import app.opentv.ui.PickRow
import app.opentv.ui.RestoreTo
import app.opentv.ui.RowPick
import app.opentv.ui.WaitingPlace
import app.opentv.ui.restoreTo
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HomeRestoreTargetTest {

    private val cw = PickRow("cw", listOf("movie:9"))

    @Test
    fun `a picked card still in its row is where the highlight goes, wherever it has moved to`() {
        val rows = listOf(PickRow("movies", listOf("5", "2", "4")))

        assertThat(
            restoreTo(rows, RowPick("movies", 1, "4", 1)),
        ).isEqualTo(RestoreTo.Card(RowPick("movies", 0, "4", 2)))
    }

    @Test
    fun `a picked card that has gone hands the highlight to the card now in its place`() {
        val rows = listOf(cw, PickRow("movies", listOf("2", "6", "7")))

        assertThat(
            restoreTo(rows, RowPick("movies", 1, "4", 1)),
        ).isEqualTo(RestoreTo.Card(RowPick("movies", 1, "6", 1)))
    }

    @Test
    fun `a picked last card that has gone hands the highlight to the new last card`() {
        val rows = listOf(cw, PickRow("movies", listOf("2", "4")))

        assertThat(
            restoreTo(rows, RowPick("movies", 1, "7", 2)),
        ).isEqualTo(RestoreTo.Card(RowPick("movies", 1, "4", 1)))
    }

    @Test
    fun `when the picked card's row has gone, the highlight goes to the first card of the row in its place`() {
        val rows = listOf(cw, PickRow("channels", listOf("3", "8")))

        assertThat(
            restoreTo(rows, RowPick("movies", 1, "4", 0)),
        ).isEqualTo(RestoreTo.Card(RowPick("channels", 1, "3", 0)))
    }

    @Test
    fun `when the picked card's row was the last and has gone, the highlight goes to the new last row`() {
        val rows = listOf(cw)

        assertThat(
            restoreTo(rows, RowPick("movies", 1, "4", 0)),
        ).isEqualTo(RestoreTo.Card(RowPick("cw", 0, "movie:9", 0)))
    }

    @Test
    fun `with no rows left there is nowhere to go back to`() {
        assertThat(restoreTo(emptyList(), RowPick("movies", 0, "4", 0))).isNull()
    }

    @Test
    fun `while the picked card's row is still loading the highlight waits at its place`() {
        val rows = listOf(cw, PickRow("movies", emptyList()))

        val to = restoreTo(rows, RowPick("movies", 1, "4", 0))

        assertThat(to).isEqualTo(RestoreTo.Place("movies", 1))
    }

    @Test
    fun `when the picked card's row has gone, a loading row in its place is passed over for one with cards`() {
        val rows = listOf(cw, PickRow("shows", emptyList()), PickRow("channels", listOf("3")))

        assertThat(
            restoreTo(rows, RowPick("movies", 1, "4", 0)),
        ).isEqualTo(RestoreTo.Card(RowPick("channels", 2, "3", 0)))
    }

    @Test
    fun `when only loading rows are left from there down, the nearest row above with cards takes it`() {
        val rows = listOf(PickRow("live", listOf("live")), cw, PickRow("shows", emptyList()))

        assertThat(
            restoreTo(rows, RowPick("movies", 2, "4", 0)),
        ).isEqualTo(RestoreTo.Card(RowPick("cw", 1, "movie:9", 0)))
    }

    @Test
    fun `with the picked card's row gone and every other loading, the highlight waits at the place where it stood`() {
        val rows = listOf(PickRow("cw", emptyList()), PickRow("shows", emptyList()))

        val to = restoreTo(rows, RowPick("movies", 1, "4", 0))

        assertThat(to).isEqualTo(RestoreTo.Place("shows", 1))
    }

    @Test
    fun `a place that can't take the highlight lets go of the pick, so its row landing later doesn't take it`() {
        val place = RestoreTo.Place("movies", 1)
        val pick = mutableStateOf<RowPick?>(RowPick("movies", 1, "4", 0))
        // Never drawn, so nothing can take the highlight.
        val waiting = WaitingPlace(mutableStateOf(place), pick, mutableStateOf(place.row)) { pick.value = it }

        waiting.takeHighlight(fallback = FocusRequester())

        assertThat(pick.value).isNull()
    }
}
