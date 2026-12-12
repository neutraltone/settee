/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.opentv.core.JourneyTimer
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.repo.TitleCover
import app.opentv.data.repo.TitleKind
import app.opentv.ui.VodViewModel
import app.opentv.ui.design.SKELETON_CARD
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.vod.CoverGrid
import app.opentv.ui.vod.ForYou
import app.opentv.ui.vod.MoviesScreen
import app.opentv.ui.vod.ProvidersCarry
import app.opentv.ui.vod.SeriesScreen
import app.opentv.ui.vod.TitleRow
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Movies and Shows while For you's rows are on their way (#581): the rows quick checks expect, held
 * by skeletons from the first frame, rather than nothing until every row has come. Every read of the
 * catalogue is held, as a big one is slow on a Stick.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class VodSkeletonTest {

    private val compose = createComposeRule()

    @get:Rule
    val testGraph = TestGraph(compose, name = "vod-skeleton-test")

    private val app = testGraph.app
    private val graph = testGraph.graph

    @Before
    fun setUp(): Unit = runBlocking {
        val db = graph.database
        db.sources().insert(Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"))
        db.movies().upsertAll(listOf(heat))
        db.series().upsertAll(listOf(severance))
        // Something played and a Favourite of each, so both tabs expect Continue Watching and Favourites.
        graph.viewerLibrary.recordProgress("movie:1", positionMillis = HALF, durationMillis = HALF * 2)
        graph.viewerLibrary.recordProgress("ep:5", positionMillis = HALF, durationMillis = HALF * 2)
        graph.viewerLibrary.favourites.set(heat, true)
        graph.viewerLibrary.favourites.set(severance, true)
        testGraph.hold()
    }

    @Test
    fun `Movies holds places for Continue Watching and Favourites while they load, the first card highlighted`() {
        setBesideRail {
            MoviesScreen(
                onOpenMovie = {},
                onResume = {},
                providers = ProvidersCarry.NO_PROVIDER,
                isSyncing = false,
                viewModel = testGraph.viewModel { VodViewModel(app, graph) },
            )
        }
        compose.onAllNodes(hasTestTag(SKELETON_CARD)).onFirst().assertExists()

        intoTheScreen()
        compose.onAllNodesWithTag(SKELETON_CARD).onFirst().assertIsFocused()
        compose.onNodeWithText("Continue watching").assertExists()
        compose.onNodeWithText("Favourites").assertExists()
        // Recently added's place is further down, under Recommended's, off the screen.
        assertThat(compose.onAllNodes(hasText("Loading movies")).fetchSemanticsNodes()).isEmpty()
        captureScreen("movies_skeleton")
    }

    @Test
    fun `Shows holds places for Continue Watching and Favourites while they load, the first card highlighted`() {
        setBesideRail {
            SeriesScreen(
                onOpenSeries = {},
                onResume = {},
                providers = ProvidersCarry.NO_PROVIDER,
                isSyncing = false,
                viewModel = testGraph.viewModel { VodViewModel(app, graph) },
            )
        }
        compose.onAllNodes(hasTestTag(SKELETON_CARD)).onFirst().assertExists()

        intoTheScreen()
        compose.onAllNodesWithTag(SKELETON_CARD).onFirst().assertIsFocused()
        compose.onNodeWithText("Continue watching").assertExists()
        compose.onNodeWithText("Favourites").assertExists()
        // Recently added's place is further down, under Recommended's, off the screen.
        captureScreen("shows_skeleton")
    }

    @Test
    fun `Movies' Continue Watching lands with the Highlight on its first card`() {
        setBesideRail {
            MoviesScreen(
                onOpenMovie = {},
                onResume = {},
                providers = ProvidersCarry.NO_PROVIDER,
                isSyncing = false,
                viewModel = testGraph.viewModel { VodViewModel(app, graph) },
            )
        }
        compose.onAllNodes(hasTestTag(SKELETON_CARD)).onFirst().assertExists()
        intoTheScreen()

        testGraph.release()
        // Its card and its Favourite's: Continue Watching's is the first, at the top.
        compose.onAllNodes(hasText("Heat") and hasClickAction()).assertCountEquals(2)
        compose.waitForIdle()

        compose.onAllNodes(hasText("Heat") and hasClickAction())[0].assertIsFocused()
    }

    @Test
    fun `opening Movies is timed until its first row has drawn with its cards, not while skeletons show`() {
        // As picking the tab on the rail starts it.
        graph.journeys.start(JourneyTimer.Journey.OPEN_MOVIES)
        setBesideRail {
            MoviesScreen(
                onOpenMovie = {},
                onResume = {},
                providers = ProvidersCarry.NO_PROVIDER,
                isSyncing = false,
                viewModel = testGraph.viewModel { VodViewModel(app, graph) },
            )
        }
        compose.onAllNodes(hasTestTag(SKELETON_CARD)).onFirst().assertExists()
        assertThat(graph.journeys.running(JourneyTimer.Journey.OPEN_MOVIES)).isTrue()

        testGraph.release()
        compose.onAllNodes(hasText("Heat") and hasClickAction()).assertCountEquals(2)
        compose.waitForIdle()

        assertThat(graph.journeys.running(JourneyTimer.Journey.OPEN_MOVIES)).isFalse()
    }

    @Test
    fun `Continue Watching coming back empty on For you hands the Highlight on to the row now leading`() {
        var resumeLoading by mutableStateOf(true)
        var favourites by mutableStateOf(emptyList<Movie>())
        setBesideRail {
            ScreenFrame {
                ForYou(
                    resume = emptyList(),
                    rows = listOf(TitleRow("favourites", "Favourites", favourites)),
                    onResume = {},
                    cover = { TitleCover(it.id, it.name, it.name, posterUrl = null) },
                    onOpen = {},
                    onHighlight = {},
                    options = { null },
                    resumeLoading = resumeLoading,
                    logoKind = TitleKind.MOVIE,
                )
            }
        }
        intoTheScreen()
        compose.onAllNodesWithTag(SKELETON_CARD).onFirst().assertIsFocused()

        resumeLoading = false
        compose.waitForIdle()
        compose.onAllNodesWithTag(SKELETON_CARD).onFirst().assertIsFocused()
        favourites = listOf(heat)
        compose.waitForIdle()

        compose.onAllNodes(hasText("Heat") and hasClickAction())[0].assertIsFocused()
    }

    /** [screen] beside something focusable standing in for the rail, which has the Highlight. */
    private fun setBesideRail(screen: @Composable () -> Unit) {
        compose.setTvContent {
            Row {
                Box(Modifier.size(40.dp).focusable().testTag(RAIL))
                Box(Modifier.weight(1f)) { screen() }
            }
        }
        compose.onNodeWithTag(RAIL).requestFocus()
    }

    /** Right from the rail into the screen, as the rail hands it the Highlight. */
    private fun intoTheScreen() {
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
    }

    @Test
    fun `a category whose covers are still loading shows a grid of skeleton covers, not a message`() {
        compose.setTvContent {
            ScreenFrame {
                CoverGrid(null, empty = "None", onHighlight = {}, onOpen = {}, onOptions = null)
            }
        }

        assertThat(compose.onAllNodesWithTag(SKELETON_CARD).fetchSemanticsNodes().size).isGreaterThan(1)
        assertThat(compose.onAllNodes(hasText("Loading movies")).fetchSemanticsNodes()).isEmpty()
    }

    private val heat = Movie(
        id = 1,
        sourceId = 1,
        streamId = "1",
        name = "Heat",
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mkv",
        streamUrl = "https://example.com/1",
    )

    private val severance = Series(
        id = 2,
        sourceId = 1,
        seriesId = "2",
        name = "Severance",
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
    )

    private companion object {
        const val HALF = 3_000_000L
        const val RAIL = "rail"
    }
}
