/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.model.Category
import app.opentv.data.model.Movie
import app.opentv.data.model.StreamKind
import app.opentv.ui.VodViewModel
import app.opentv.ui.browseKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A category's grid while the titles wait to be grouped, as a busy refresh holds them up (#767). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VodGridGroupingTest {

    @get:Rule
    val testGraph = TestGraph(stallTitleGrouping = true)

    private val app = testGraph.app
    private val graph = testGraph.graph
    private val viewModel by lazy { testGraph.viewModel { VodViewModel(app, graph) } }

    private fun movie(id: Long, name: String, tmdbId: String = "8363") = Movie(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = name,
        categoryId = "c",
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mkv",
        streamUrl = "https://example.com/$id",
        tmdbId = tmdbId,
    )

    @Test
    fun `the grid shows every Version until the titles are grouped, then keeps the highlighted one where it was`() =
        runBlocking {
            val films = Category("c", 1, "Films", StreamKind.MOVIE)
            graph.database.categories().upsertAll(listOf(films))
            graph.database.movies().upsertAll(
                listOf(
                    movie(1, "EN - Superbad (2007)"),
                    movie(2, "EN - Zulu (1964)", "7777"),
                    movie(3, "NF - Superbad (2007)"),
                ),
            )
            testGraph.launch { viewModel.movieGrid.collect {} }

            viewModel.selectMovieCategory(films.browseKey)
            val ungrouped = testGraph.firstWhenIdle(viewModel.movieGrid) { it != null }
            viewModel.coverHighlighted(StreamKind.MOVIE, 3)
            testGraph.releaseTitleGrouping()
            val grouped = testGraph.firstWhenIdle(viewModel.movieGrid) { it.orEmpty().size < 3 }

            assertThat(ungrouped?.map { it.id }).containsExactly(1L, 2L, 3L).inOrder()
            assertThat(grouped?.map { it.id }).containsExactly(2L, 3L).inOrder()
        }
}
