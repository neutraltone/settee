/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.opentv.data.model.Movie
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.repo.HomeArrangement
import app.opentv.data.repo.MediaKey
import app.opentv.ui.HomeScreen
import app.opentv.ui.HomeViewModel
import app.opentv.ui.design.SKELETON_CARD
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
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
 * Back to Home draws its rows in its first frame, however long the screen over it was open. From a
 * player it is built again, and draws the rows it last had but Continue Watching, which waits for
 * rows that know what was just watched (#192, #762).
 * Through the real [KeptShell].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeBackTest {

    private val compose = createComposeRule()

    @get:Rule
    val testGraph = TestGraph(compose)

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val app = testGraph.app
    private val graph = testGraph.graph
    private val db = graph.database

    private lateinit var nav: NavHostController

    @Before
    fun setUp(): Unit = runBlocking {
        db.sources().insert(Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"))
        db.movies().upsertAll(listOf(superbad))
        graph.viewerLibrary.recordProgress("movie:1", positionMillis = 600_000, durationMillis = 6_000_000)
    }

    private fun setApp() {
        val home = testGraph.viewModel { HomeViewModel(app, graph) }
        compose.setTvContent {
            nav = rememberNavController()
            KeptShell(
                nav,
                shell = {
                    // Tagged so a test sees the frame Home is back in, even before it has rows to draw.
                    // Full size, so it counts as displayed in a frame with nothing in it yet.
                    Box(Modifier.fillMaxSize().testTag(HOME)) {
                        HomeScreen(
                            onResume = {},
                            onOpenSeries = {},
                            onOpenMovie = {},
                            onPlayChannel = {},
                            onOpenLive = {},
                            takeFocus = true,
                            onNothingToShow = {},
                            onAddProvider = null,
                            viewModel = home,
                        )
                    }
                },
            ) {
                ScreensNavHost(nav, startDestination = Routes.MAIN) {
                    mainShellRoute()
                    composable(Routes.SETTINGS) { Text("Settings", SetteeType.Body) }
                    composable(Routes.VOD_PLAYER) { Text("Player", SetteeType.Body) }
                }
            }
            KeepHomeLive(nav, graph.homeKeptLive)
        }
    }

    private fun assertShown(text: String) = compose.onAllNodes(hasText(text, substring = true)).onFirst().assertExists()

    // Displayed rather than present: under Settings, Home is still built (KeptShell), just not placed.
    private fun homeShown() = runCatching { compose.onNodeWithTag(HOME).assertIsDisplayed() }.isSuccess

    private fun skeletons() = compose.onAllNodesWithTag(SKELETON_CARD).fetchSemanticsNodes().size

    private fun superbads() = compose.onAllNodes(hasText("Superbad", substring = true)).fetchSemanticsNodes().size

    /** Opens [route] over Home and stays there for longer than Home once kept its rows. */
    private fun awayAt(route: String, until: String) {
        assertShown("Superbad")
        compose.runOnIdle { nav.navigate(route) }
        assertShown(until)
        check(!homeShown()) { "Home still showing under $until" }
        testGraph.advanceBy(15_000)
    }

    /** Presses Back and moves on a frame at a time until the frame Home is back in. */
    private fun backToHomesFirstFrame() {
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { nav.popBackStack() }
        repeat(MAX_FRAMES) {
            if (homeShown()) return
            compose.mainClock.advanceTimeByFrame()
        }
        error("Home never came back")
    }

    @Test
    fun `back from Settings after a long time there, Home's first frame has its rows`() {
        setApp()
        awayAt(Routes.SETTINGS, until = "Settings")

        backToHomesFirstFrame()

        assertShown("Superbad")
    }

    @Test
    fun `back from a player after a long time there, Home draws its last rows at once but not Continue Watching`() {
        // Recently added movies straight under Continue Watching, so both are on screen together.
        runBlocking { graph.profileSettings.arrangeHome(HomeArrangement.USUAL.moved(from = 5, to = 1)) }
        setApp()
        assertShown("Superbad")
        // Long enough on Home for it to keep the rows it finished, as a viewer choosing what to watch is.
        testGraph.advanceBy(3_000)
        awayAt(Routes.vodPlayer(MediaKey.Movie(1)), until = "Player")
        // The fresh rows are held until Home's rows have been checked: read quickly, they'd already be
        // in, and Home couldn't show which rows came from the last ones.
        testGraph.hold()

        backToHomesFirstFrame()
        // On to Home's rows, once the quick checks that say which rows to hold places for are back: they
        // aren't held, but take a moment on Room's threads, and until then Home draws only skeletons.
        compose.mainClock.autoAdvance = true
        compose.waitUntil(TIMEOUT_MILLIS) { superbads() > 0 }

        // Recently Added from the rows Home last finished, the catalogue's own still held; Continue
        // Watching, which the player has probably just changed, holds its place until its fresh cards come.
        assertThat(superbads()).isEqualTo(1)
        assertThat(skeletons()).isGreaterThan(0)
        captureScreen("home_back_from_player")
        testGraph.release()
        compose.waitUntil(TIMEOUT_MILLIS) { skeletons() == 0 }
        assertShown("Superbad")
    }

    private val superbad = Movie(
        id = 1,
        sourceId = 1,
        streamId = "1",
        name = "EN - Superbad (2007)",
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = 2007,
        plot = null,
        durationSeconds = null,
        containerExtension = "mkv",
        streamUrl = "https://example.com/1",
        // So it's Recently Added as well as in Continue Watching.
        addedMillis = 1,
    )

    private companion object {
        const val HOME = "home"
        const val MAX_FRAMES = 10
        const val TIMEOUT_MILLIS = 10_000L
    }
}
