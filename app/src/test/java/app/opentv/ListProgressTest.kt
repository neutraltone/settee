/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * How far through saving a movie or show list a fetch has got, for Setup's bar. Panels don't say
 * how big the list is, but once it's downloaded the file's size is known, and saving it took most
 * of the time on a Stick.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ListProgressTest {

    private val catalogue = TestCatalog(ApplicationProvider.getApplicationContext())

    @After
    fun close() = catalogue.close()

    @Test
    fun `saving a movie list moves the progress as it goes, never backwards, to the end`() = testing {
        catalogue.db.sources().insert(PANEL_SOURCE)
        catalogue.panel.unsized += "get_vod_streams"
        catalogue.panel.replies["get_vod_streams"] =
            (1..3_000).joinToString(",", "[", "]") { """{"stream_id": $it, "name": "Film $it", "genre": "Drama"}""" }
        val reported = mutableListOf<Float>()

        catalogue.catalog.fetchMovies(PANEL_SOURCE, progress = { reported += it.share })

        assertThat(reported.filter { it > 0.2f && it < 0.8f }).isNotEmpty()
        assertThat(reported).isInOrder()
        assertThat(reported.last()).isEqualTo(1f)
    }

    @Test
    fun `saving a show list moves the progress as it goes, to the end`() = testing {
        catalogue.db.sources().insert(PANEL_SOURCE)
        catalogue.panel.replies["get_series"] =
            (1..3_000).joinToString(",", "[", "]") { """{"series_id": $it, "name": "Show $it"}""" }
        val reported = mutableListOf<Float>()

        catalogue.catalog.fetchShows(PANEL_SOURCE, progress = { reported += it.share })

        assertThat(reported.filter { it > 0.2f && it < 0.8f }).isNotEmpty()
        assertThat(reported.last()).isEqualTo(1f)
    }

    @Test
    fun `saving a movie list counts the films saved so far, as it goes`() = testing {
        catalogue.db.sources().insert(PANEL_SOURCE)
        catalogue.panel.replies["get_vod_streams"] =
            (1..3_000).joinToString(",", "[", "]") { """{"stream_id": $it, "name": "Film $it", "genre": "Drama"}""" }
        val counts = mutableListOf<Int>()

        catalogue.catalog.fetchMovies(PANEL_SOURCE, progress = { counts += it.saved })

        assertThat(counts.filter { it in 1..2_999 }).isNotEmpty()
        assertThat(counts).isInOrder()
        assertThat(counts.last()).isEqualTo(3_000)
    }

    @Test
    fun `a film the list gives twice is counted once, and the bar still reaches its end`() = testing {
        catalogue.db.sources().insert(PANEL_SOURCE)
        // Film 1 again in a later batch of 500, film 3000 twice in its own.
        val ids = (1..3_000) + 1 + 3_000
        catalogue.panel.replies["get_vod_streams"] =
            ids.joinToString(",", "[", "]") { """{"stream_id": $it, "name": "Film $it", "genre": "Drama"}""" }
        val counts = mutableListOf<Int>()
        val shares = mutableListOf<Float>()

        val fetched = catalogue.catalog.fetchMovies(PANEL_SOURCE, progress = {
            counts += it.saved
            shares += it.share
        })

        assertThat(fetched.count).isEqualTo(3_000)
        assertThat(counts).isInOrder()
        assertThat(counts.last()).isEqualTo(3_000)
        assertThat(shares.last()).isEqualTo(1f)
    }

    @Test
    fun `a show the list gives twice is counted once`() = testing {
        catalogue.db.sources().insert(PANEL_SOURCE)
        val ids = (1..1_000) + 1 + 1_000
        catalogue.panel.replies["get_series"] =
            ids.joinToString(",", "[", "]") { """{"series_id": $it, "name": "Show $it"}""" }

        assertThat(catalogue.catalog.fetchShows(PANEL_SOURCE).count).isEqualTo(1_000)
    }
}
