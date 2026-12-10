/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.ui.vod.TitleHandover
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** The titles handed to Movie Details and Series Details by whatever opened them (#766). */
class TitleHandoverTest {

    private fun film(id: Long) = Movie(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = "Film $id",
        categoryId = null,
        posterUrl = "https://example.com/$id.jpg",
        rating = null,
        year = 2020,
        plot = null,
        durationSeconds = null,
        containerExtension = "mp4",
        streamUrl = "http://example.com/movie/u/p/$id.mp4",
    )

    private fun show(id: Long) = Series(
        id = id,
        sourceId = 1,
        seriesId = "$id",
        name = "Show $id",
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = 2020,
        plot = null,
    )

    @Test
    fun `a film and a show handed over come back by their own kind and id`() {
        val handover = TitleHandover()
        handover.put(film(3))
        handover.put(show(3))

        assertThat(handover.movie(3)?.name).isEqualTo("Film 3")
        assertThat(handover.series(3)?.name).isEqualTo("Show 3")
        assertThat(handover.movie(4)).isNull()
        assertThat(handover.series(4)).isNull()
    }

    @Test
    fun `a handed-over film keeps no stream URL, which can hold the account's password`() {
        val handover = TitleHandover()
        handover.put(film(3))

        assertThat(handover.movie(3)?.streamUrl).isEmpty()
        assertThat(handover.movie(3)?.posterUrl).isEqualTo("https://example.com/3.jpg")
    }

    @Test
    fun `it keeps only the last few titles handed over`() {
        val handover = TitleHandover()
        (1L..TitleHandover.KEPT + 1L).forEach { handover.put(film(it)) }

        assertThat(handover.movie(1)).isNull()
        assertThat(handover.movie(TitleHandover.KEPT + 1L)).isNotNull()
        assertThat(handover.movie(2)).isNotNull()
    }

    @Test
    fun `a title handed over again replaces what was kept for it`() {
        val handover = TitleHandover()
        handover.put(film(3))
        handover.put(film(3).copy(name = "Renamed"))

        assertThat(handover.movie(3)?.name).isEqualTo("Renamed")
    }
}
