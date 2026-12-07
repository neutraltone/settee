/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.ui.Cover
import app.opentv.ui.HomeState
import app.opentv.ui.HomeViewModel
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Home's Trending rows from what TMDB says is trending: opening Home asks TMDB when the lists are due,
 * and each row holds the titles the Providers carry, in TMDB's order, or isn't there under five.
 */
// Plain Application: OpenTvApp schedules WorkManager on start, which the view model doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HomeTrendingStateTest {

    private val panel = FakePanel()

    @get:Rule
    val testGraph = TestGraph(name = "home-trending-state-test", http = panel.http)

    private val app = testGraph.app
    private val graph = testGraph.graph.apply { tmdbKey = "key" }
    private val db = graph.database

    private fun movie(id: Long, name: String) = Movie(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mp4",
        streamUrl = "https://example.com/$id",
        tmdbId = "${1000 + id}",
    )

    private fun series(id: Long, name: String) = Series(
        id = id,
        sourceId = 1,
        seriesId = "$id",
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        tmdbId = "${2000 + id}",
    )

    private fun trending(vararg tmdbIds: Long) =
        """{"results":[${tmdbIds.joinToString(",") { """{"id":$it}""" }}],"total_pages":1}"""

    @Before
    fun setUp(): Unit = runBlocking {
        db.sources().insert(Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"))
        db.movies().upsertAll(
            listOf(movie(1, "Alien"), movie(2, "Brazil"), movie(3, "Dune"), movie(4, "Heat"), movie(5, "Ronin")),
        )
        db.series().upsertAll(listOf(series(1, "Shogun"), series(2, "The Bear")))
        // TMDB's order, with titles the Providers don't carry among them.
        panel.replies["/3/trending/movie/week"] = trending(1003, 9999, 1001, 1005, 1002, 1004)
        panel.replies["/3/trending/tv/week"] = trending(2002, 2001, 8888)
    }

    @Test
    fun `opening Home asks TMDB, then shows Trending movies in its order and no Trending shows under five`() {
        val home = testGraph.viewModel { HomeViewModel(app, graph) }
        testGraph.launch { home.state.collect {} }

        val drawn = home.whenDrawn { it.trendingMovies.isNotEmpty() }

        assertThat(drawn.trendingMovies.names()).containsExactly("Dune", "Alien", "Ronin", "Brazil", "Heat").inOrder()
        assertThat(drawn.trendingShows).isEmpty()
    }

    /**
     * The first of Home's states [drawn] holds of, once the graph has nothing left running: Home is
     * looked at, so its rows come, until then.
     */
    private fun HomeViewModel.whenDrawn(drawn: (HomeState) -> Boolean): HomeState {
        var found: HomeState? = null
        val looking = testGraph.launch { found = state.filterNotNull().first(drawn) }
        testGraph.awaitIdle()
        looking.cancel()
        return checkNotNull(found) { "Home was never drawn as expected; it's now ${state.value}" }
    }

    private fun List<Cover>.names() = map { it.title.name }
}
