/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import app.opentv.PageBack.Companion.isClickable
import app.opentv.R
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.ui.VodViewModel
import app.opentv.ui.vod.LOADING_DETAIL_TAG
import app.opentv.ui.vod.MovieDetailScreen
import app.opentv.ui.vod.SeriesDetailScreen
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Back to a film's or a show's page with its real view model (#429): the page is read again from the
 * database each time it's built, its buttons wait for what they depend on, More like this is read after
 * it shows, and only then does the Highlight go back where the viewer left from. The database is read on
 * its own threads, so the tests wait for the Highlight rather than advancing the clock to it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailPageBackInAppTest {

    private val panel = FakePanel()

    private val compose = createComposeRule()

    @get:Rule
    val testGraph = TestGraph(compose, http = panel.http)

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val page = PageBack(compose)

    private val app = testGraph.app
    private val graph = testGraph.graph

    private val film = Movie(
        id = 7,
        sourceId = PANEL_SOURCE.id,
        streamId = "7",
        name = "The Quiet Road",
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = 2021,
        plot = "A long drive home.",
        durationSeconds = 112 * 60,
        containerExtension = "mkv",
        streamUrl = "https://example.com/m.mkv",
        genre = "Drama",
        cast = "Somebody Famous, Second Billing, Third Billing",
    )

    /** Other dramas, which More like this picks from by genre without TMDB. */
    private val otherFilms = (8L..10L).map { film.copy(id = it, streamId = "$it", name = "Film $it", cast = null) }

    private val show = Series(
        id = 7,
        sourceId = PANEL_SOURCE.id,
        seriesId = "7",
        name = "The Long Way Round",
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = 2024,
        plot = null,
        genre = "Drama",
    )

    private val otherShows = (8L..10L).map { show.copy(id = it, seriesId = "$it", name = "Show $it") }

    private fun waitForHighlightOn(text: String) =
        compose.onAllNodes(isClickable(text) and isFocused()).onFirst().assertExists()

    private fun waitForButton(text: String) = compose.waitUntil(WAIT_MILLIS) {
        compose.onAllNodes(isClickable(text)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assertNotLoading() = compose.onNodeWithTag(LOADING_DETAIL_TAG).assertDoesNotExist()

    private fun askedFor(action: String) = synchronized(panel.asked) { panel.asked.count { it == action } }

    /** The film's page, [stored] as it is: with no cast, it's bare, and opening it asks the panel. */
    private fun showFilmPage(stored: Movie = film) {
        runBlocking {
            graph.database.sources().insert(PANEL_SOURCE)
            graph.database.movies().upsertAll(listOf(stored) + otherFilms)
        }
        val viewModel = testGraph.viewModel { VodViewModel(app, graph) }
        page.show { leave ->
            MovieDetailScreen(
                movieId = film.id,
                onBack = {},
                onPlay = { leave() },
                onPlayFromStart = { leave() },
                onPlayAddonStream = {},
                onOpenMovie = { leave() },
                onOpenPerson = { leave() },
                viewModel = viewModel,
            )
        }
        waitForHighlightOn("Play")
    }

    private fun showShowPage() {
        val stored = (1..4).map { testEpisode(1, it).copy(sourceId = PANEL_SOURCE.id, seriesId = "7") }
        runBlocking {
            graph.database.sources().insert(PANEL_SOURCE)
            graph.database.series().upsertAll(listOf(show) + otherShows)
            graph.database.episodes().upsertAll(stored)
        }
        panel.replies["get_series_info:7"] = """
            {"episodes": {"1": [{"id": "1-1", "episode_num": 1, "title": "Episode 1"},
                                {"id": "1-2", "episode_num": 2, "title": "Episode 2"},
                                {"id": "1-3", "episode_num": 3, "title": "Episode 3"},
                                {"id": "1-4", "episode_num": 4, "title": "Episode 4"}]}}
        """.trimIndent()
        val viewModel = testGraph.viewModel { VodViewModel(app, graph) }
        page.show { leave ->
            SeriesDetailScreen(
                seriesId = show.id,
                onBack = {},
                onPlayEpisode = { leave() },
                onOpenPerson = {},
                onOpenSeries = { leave() },
                viewModel = viewModel,
            )
        }
        waitForHighlightOn("Play S1 E1")
    }

    @Test
    fun `Back from a person opened from a film's cast puts the highlight back on their name`() {
        showFilmPage()
        page.press(Key.DirectionDown)
        page.press(Key.DirectionRight)
        page.clickable("Second Billing").assertIsFocused()
        page.openHighlighted()

        page.back()

        waitForHighlightOn("Second Billing")
        page.clickable("Second Billing").assertIsDisplayed()
    }

    @Test
    fun `Back from a film opened from More like this puts the highlight back on its cover`() {
        showFilmPage()
        compose.onAllNodes(isClickable("Film 8")).onFirst().assertExists()
        page.press(Key.DirectionDown)
        page.press(Key.DirectionDown)
        page.press(Key.DirectionRight)
        val picked = page.highlightedText()
        page.openHighlighted()

        page.back()

        waitForHighlightOn(picked)
        page.clickable(picked).assertIsDisplayed()
    }

    @Test
    fun `Back from an episode played puts the highlight back on it`() {
        showShowPage()
        page.press(Key.DirectionDown)
        page.press(Key.DirectionDown)
        page.press(Key.DirectionDown)
        page.clickable("S1 E3").assertIsFocused()
        page.openHighlighted()

        page.back()

        waitForHighlightOn("S1 E3")
        page.clickable("S1 E3").assertIsDisplayed()
    }

    @Test
    fun `Back from a show opened from More like this puts the highlight back on its cover`() {
        showShowPage()
        compose.onAllNodes(isClickable("More like this")).onFirst().assertExists()
        page.press(Key.DirectionDown)
        page.press(Key.DirectionUp)
        page.press(Key.DirectionRight)
        page.press(Key.DirectionDown)
        page.press(Key.DirectionRight)
        val picked = page.highlightedText()
        page.openHighlighted()

        page.back()

        waitForHighlightOn(picked)
        page.clickable("More like this").assertIsSelected()
    }

    @Test
    fun `a show opened from More like this is handed over, so its page can draw its Hero at once`() {
        showShowPage()
        compose.onAllNodes(isClickable("More like this")).onFirst().assertExists()
        page.press(Key.DirectionDown)
        page.press(Key.DirectionUp)
        page.press(Key.DirectionRight)
        page.press(Key.DirectionDown)
        val picked = page.highlightedText()
        page.openHighlighted()

        val handover = testGraph.viewModel { VodViewModel(app, graph) }.handover
        assertThat(otherShows.mapNotNull { handover.series(it.id)?.name }).containsExactly(picked)
    }

    @Test
    fun `Back from an episode played shows the show's page as it was at once, without asking the panel again`() {
        showShowPage()
        testGraph.awaitIdle()
        assertThat(askedFor("get_series_info:7")).isEqualTo(1)
        page.press(Key.DirectionDown)
        page.press(Key.DirectionDown)
        page.clickable("S1 E2").assertIsFocused()
        page.openHighlighted()

        page.backChecking(::assertNotLoading)

        waitForHighlightOn("S1 E2")
        testGraph.awaitIdle()
        assertThat(askedFor("get_series_info:7")).isEqualTo(1)
        captureScreen("series_details_back_from_player")
    }

    @Test
    fun `Back from finishing an episode shows it watched and moves the main button on, with no Loading`() {
        showShowPage()
        page.openHighlighted()
        runBlocking {
            graph.viewerLibrary.recordProgress(
                "ep:11",
                positionMillis = EPISODE_MILLIS,
                durationMillis = EPISODE_MILLIS,
            )
        }

        page.backChecking(::assertNotLoading)

        waitForButton("Play S1 E2")
    }

    @Test
    fun `a show's page closed and opened again starts from what's stored, not what it kept`() {
        showShowPage()
        runBlocking { graph.database.series().upsertAll(listOf(show.copy(name = "The Longer Way Round"))) }

        page.reopen()

        compose.waitUntil(WAIT_MILLIS) {
            compose.onAllNodes(hasText("The Longer Way Round")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `Back from the film played shows its page as it was at once, without asking the panel again`() {
        // No answer, so the film stays bare, and opening it again would ask once more.
        showFilmPage(film.copy(cast = null))
        testGraph.awaitIdle()
        assertThat(askedFor("get_vod_info:7")).isEqualTo(1)
        page.openHighlighted()

        page.backChecking(::assertNotLoading)

        waitForHighlightOn("Play")
        testGraph.awaitIdle()
        assertThat(askedFor("get_vod_info:7")).isEqualTo(1)
        captureScreen("movie_details_back_from_player")
    }

    @Test
    fun `Back from watching part of the film offers to resume it, with no Loading`() {
        showFilmPage()
        page.openHighlighted()
        runBlocking {
            graph.viewerLibrary.recordProgress(
                "movie:7",
                positionMillis = FILM_PART_MILLIS,
                durationMillis = FILM_MILLIS,
            )
        }

        page.backChecking(::assertNotLoading)

        waitForButton(app.getString(R.string.vod_resume))
    }

    @Test
    fun `a film's page closed and opened again starts from what's stored, not what it kept`() {
        showFilmPage()
        runBlocking { graph.database.movies().upsertAll(listOf(film.copy(name = "The Quieter Road"))) }

        page.reopen()

        compose.waitUntil(WAIT_MILLIS) {
            compose.onAllNodes(hasText("The Quieter Road")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val WAIT_MILLIS = 5_000L

        /** 40 minutes, as testEpisode lasts. */
        const val EPISODE_MILLIS = 2_400_000L

        /** The film's 112 minutes, and 20 of them. */
        const val FILM_MILLIS = 112 * 60_000L
        const val FILM_PART_MILLIS = 20 * 60_000L
    }
}
