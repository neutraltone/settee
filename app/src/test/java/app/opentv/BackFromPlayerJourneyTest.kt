/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.opentv.core.JourneyTimer.Journey
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.ui.VodViewModel
import app.opentv.ui.vod.LOADING_DETAIL_TAG
import app.opentv.ui.vod.MovieDetailScreen
import app.opentv.ui.vod.SeriesDetailScreen
import com.google.common.truth.Truth.assertThat
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Back from the film or episode player is timed until the title page it returns to has drawn its content
 * (#765, ADR 0010), through a NavHost with the real Movie Details and Series Details and a stand-in for the
 * player, left the way the app leaves it. Seen through the timer's finished listener: a cancelled journey
 * never reaches it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackFromPlayerJourneyTest {

    private val panel = FakePanel()

    private val compose = createComposeRule()

    private val finished: MutableList<Journey> = Collections.synchronizedList(mutableListOf())

    @get:Rule
    val testGraph = TestGraph(compose, http = panel.http, journeyFinished = { finished += it.journey })

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val graph = testGraph.graph
    private lateinit var nav: NavHostController
    private lateinit var scope: CoroutineScope
    private val viewModel by lazy { testGraph.viewModel { VodViewModel(testGraph.app, graph) } }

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
    )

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

    private fun setApp() {
        runBlocking {
            graph.database.sources().insert(PANEL_SOURCE)
            graph.database.movies().upsertAll(listOf(film))
            graph.database.series().upsertAll(listOf(show))
            graph.database.episodes().upsertAll(
                (1..2).map { testEpisode(1, it).copy(sourceId = PANEL_SOURCE.id, seriesId = "7") },
            )
        }
        panel.replies["get_series_info:7"] = """
            {"episodes": {"1": [{"id": "1-1", "episode_num": 1, "title": "Episode 1"},
                                {"id": "1-2", "episode_num": 2, "title": "Episode 2"}]}}
        """.trimIndent()
        compose.setTvContent {
            nav = rememberNavController()
            scope = rememberCoroutineScope()
            WatchBackFromPlayer(nav, graph.backFromPlayer)
            NavHost(nav, startDestination = HOME) {
                composable(HOME) { Box(Modifier.fillMaxSize()) }
                composable(PLAYER) { Box(Modifier.fillMaxSize()) }
                composable(Routes.MOVIE_DETAIL) { entry ->
                    MovieDetailScreen(
                        movieId = entry.arguments!!.getString("movieId")!!.toLong(),
                        onPlay = {},
                        onPlayFromStart = {},
                        onPlayAddonStream = {},
                        onOpenMovie = {},
                        onOpenPerson = {},
                        onBack = {},
                        viewModel = viewModel,
                    )
                }
                composable(Routes.SERIES_DETAIL) { entry ->
                    SeriesDetailScreen(
                        seriesId = entry.arguments!!.getString("seriesId")!!.toLong(),
                        onPlayEpisode = {},
                        onOpenPerson = {},
                        onOpenSeries = {},
                        onBack = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun go(vararg routes: String) = compose.runOnIdle { routes.forEach { nav.navigate(it) } }

    /** Back in the player, as its `onBack` leaves it, for [titlePage]. */
    private fun pressBack(titlePage: String?) = compose.runOnIdle {
        nav.leaveVodPlayer(nav.currentBackStackEntry!!, graph.backFromPlayer, scope) { titlePage }
    }

    private fun waitForButton(text: String) {
        compose.onAllNodes(hasText(text) and hasClickAction()).onFirst().assertExists()
        compose.waitForIdle()
    }

    private fun running() = graph.journeys.running(Journey.BACK_FROM_PLAYER)

    @Test
    fun `Back from the film player to the film's page under it ends when the page draws with its buttons`() {
        setApp()
        go(Routes.movieDetail(film.id), PLAYER)

        pressBack(Routes.movieDetail(film.id))
        waitForButton("Play")

        assertThat(finished).containsExactly(Journey.BACK_FROM_PLAYER)
    }

    @Test
    fun `Back from an episode to its series' page under the player ends when the page draws`() {
        setApp()
        go(Routes.seriesDetail(show.id), PLAYER)

        pressBack(Routes.seriesDetail(show.id))
        waitForButton("Play S1 E1")

        assertThat(finished).containsExactly(Journey.BACK_FROM_PLAYER)
    }

    @Test
    fun `Back from an episode started from Continue Watching ends when its new series page draws`() {
        setApp()
        go(PLAYER)

        pressBack(Routes.seriesDetail(show.id))
        waitForButton("Play S1 E1")

        assertThat(finished).containsExactly(Journey.BACK_FROM_PLAYER)
        compose.runOnIdle { assertThat(nav.currentDestination?.route).isEqualTo(Routes.SERIES_DETAIL) }
    }

    @Test
    fun `Back to a new series page draws the series' Hero at once, and the journey ends when its buttons come`() {
        setApp()
        go(PLAYER)
        // As the player leaving for Details hands over the episode's series.
        viewModel.handover.put(show)
        testGraph.hold()
        try {
            pressBack(Routes.seriesDetail(show.id))
            compose.waitForIdle()

            compose.onNodeWithText(show.name).assertExists()
            compose.onNodeWithTag(LOADING_DETAIL_TAG).assertDoesNotExist()
            // The Hero isn't Details drawing their content: the journey runs on until the buttons do.
            assertThat(finished).isEmpty()
        } finally {
            testGraph.release()
        }
        waitForButton("Play S1 E1")

        assertThat(finished).containsExactly(Journey.BACK_FROM_PLAYER)
    }

    @Test
    fun `Back with no title page found is not timed`() {
        setApp()
        go(PLAYER)

        pressBack(titlePage = null)
        compose.waitForIdle()

        compose.runOnIdle { assertThat(nav.currentDestination?.route).isEqualTo(HOME) }
        assertThat(running()).isFalse()
        assertThat(finished).isEmpty()
    }

    @Test
    fun `leaving the page with Back before it draws cancels the journey`() {
        setApp()
        go(Routes.movieDetail(film.id), PLAYER)
        testGraph.hold()

        pressBack(Routes.movieDetail(film.id))
        compose.runOnIdle { assertThat(running()).isTrue() }
        compose.runOnIdle { nav.popBackStack() }
        testGraph.release()
        compose.waitForIdle()

        assertThat(running()).isFalse()
        assertThat(finished).isEmpty()
    }

    @Test
    fun `another player starting before the page draws cancels the journey`() {
        setApp()
        go(PLAYER)
        testGraph.hold()

        pressBack(Routes.movieDetail(film.id))
        go(PLAYER)
        testGraph.release()
        compose.waitForIdle()

        assertThat(running()).isFalse()
        assertThat(finished).isEmpty()
    }

    @Test
    fun `a page lookup that fails or is cancelled stops the journey, and the next Back is timed`() {
        setApp()
        go(PLAYER)
        // The player's own scope, which goes when the player does, mid-lookup; the failure is swallowed
        // here as the app's would crash it, so the test can see what's left behind.
        val playerScope = CoroutineScope(Dispatchers.Main + SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
        val lookup = CompletableDeferred<String?>()

        compose.runOnIdle {
            nav.leaveVodPlayer(nav.currentBackStackEntry!!, graph.backFromPlayer, playerScope) { lookup.await() }
        }
        compose.runOnIdle { assertThat(running()).isTrue() }
        compose.runOnIdle { playerScope.cancel() }
        compose.waitForIdle()
        assertThat(running()).isFalse()

        val failing = CoroutineScope(Dispatchers.Main + SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
        compose.runOnIdle {
            nav.leaveVodPlayer(nav.currentBackStackEntry!!, graph.backFromPlayer, failing) { error("no page") }
        }
        compose.waitForIdle()
        assertThat(running()).isFalse()

        pressBack(Routes.movieDetail(film.id))
        waitForButton("Play")

        assertThat(finished).containsExactly(Journey.BACK_FROM_PLAYER)
    }

    private companion object {
        const val HOME = "home"
        const val PLAYER = "player"
    }
}
