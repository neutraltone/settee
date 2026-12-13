/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import app.opentv.data.model.Movie
import app.opentv.data.model.Recording
import app.opentv.data.model.RecordingStatus
import app.opentv.data.model.Series
import app.opentv.data.repo.CoverBadge
import app.opentv.data.repo.GenreGroup
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.TitleCover
import app.opentv.data.repo.VodTitle
import app.opentv.ui.Cover
import app.opentv.ui.HomeContent
import app.opentv.ui.MainShell
import app.opentv.ui.Tab
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeTheme
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.recordings.RecordingsContent
import app.opentv.ui.recordings.recordingsSections
import app.opentv.ui.visibleTabs
import app.opentv.ui.vod.CoverGrid
import app.opentv.ui.vod.MovieShelves
import app.opentv.ui.vod.SeriesShelves
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The main screen stays built under Settings, Profiles, Search and title pages, so Back to it shows
 * it as it was instead of building it again (#192). Through a NavHost with the real [KeptShell] and
 * rail; the screens opened over it are stand-ins that take the highlight, as every screen does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class KeptShellTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val artwork = PlaceholderArtwork()

    private lateinit var nav: NavHostController

    /** The title last opened with OK, its id, and how many have been. */
    private var opened = ""
    private var openedId = 0L
    private var openedCount = 0

    private fun open(movie: Movie) {
        opened = movie.name
        openedId = movie.id
        openedCount++
        nav.navigate(Routes.movieDetail(movie.id))
    }

    /**
     * The rail over Home, which shows a row of [recent] titles, and Movies, which shows three rows, or
     * a category's [grid] of covers when there is one. Shown by [host]: the test rule, unless a test
     * needs it restored as Android would.
     */
    private fun setApp(
        recent: () -> List<Cover> = { covers("Added", 1L..8L) },
        grid: (() -> List<TitleCover>)? = null,
        favourites: () -> List<Movie> = { (1L..8L).map { movie(it, "Favourite $it") } },
        recordings: () -> List<Recording> = { (1L..3L).map(::recording) },
        host: (@Composable () -> Unit) -> Unit = { compose.setTvContent(it) },
    ) = host {
        nav = rememberNavController()
        KeptShell(
            nav,
            shell = { entry ->
                val tab by entry.shellTab()
                MainShell(
                    tabs = visibleTabs(liveEnabled = true, moviesEnabled = true, seriesEnabled = true),
                    current = tab,
                    onSelect = { nav.selectShellTab(it) },
                    onOpenSearch = {},
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpenProfiles = {},
                    activeProfileName = "Sam",
                    onExit = {},
                    modifier = Modifier.fillMaxSize(),
                ) { shown, takeFocus, onNothingToShow ->
                    if (shown == Tab.MOVIES) {
                        Movies(grid, favourites)
                    } else if (shown == Tab.SHOWS) {
                        Shows()
                    } else if (shown == Tab.RECORDINGS) {
                        Recordings(recordings)
                    } else {
                        HomeContent(
                            continueWatching = emptyList(),
                            favouriteShows = emptyList(),
                            favouriteMovies = emptyList(),
                            favouriteChannels = emptyList(),
                            recentMovies = recent(),
                            onResume = {},
                            onOpenSeries = {},
                            onOpenMovie = ::open,
                            onPlayChannel = {},
                            takeFocus = takeFocus,
                            onNothingToShow = onNothingToShow,
                        )
                    }
                }
            },
        ) {
            ScreensNavHost(nav, startDestination = Routes.MAIN) {
                mainShellRoute()
                composable(Routes.SETTINGS) { StandIn("Settings") }
                composable(Routes.MOVIE_DETAIL) { StandIn("Movie") }
                composable(Routes.VOD_PLAYER) { StandIn("Player") }
            }
        }
    }

    /** The shows in Shows' first row, so a test can take one away as the database would. */
    private var shows by mutableStateOf((1L..8L).map(::series))

    /** Shows: a row of [shows] over a row of others. */
    @Composable
    private fun Shows() = ScreenFrame {
        SeriesShelves(
            resume = emptyList(),
            favourites = shows,
            recommended = emptyList(),
            recentlyAdded = (11L..18L).map(::series),
            genreRows = emptyList(),
            onResume = {},
            onOpenSeries = {},
        )
    }

    /** Whether Recordings' rows come [LOAD_MILLIS] after it's built, as a new view model's do. */
    private var recordingsLoadLate = false

    /** Recordings, whose OK plays the recording. */
    @Composable
    private fun Recordings(recordings: () -> List<Recording>) {
        val loaded by produceState(!recordingsLoadLate) {
            delay(LOAD_MILLIS)
            value = true
        }
        RecordingsList(if (loaded) recordings() else emptyList())
    }

    @Composable
    private fun RecordingsList(recordings: List<Recording>) = RecordingsContent(
        sections = recordingsSections(recordings, emptyList(), emptyList(), NOW),
        profileNames = emptyMap(),
        onPlay = { nav.navigate(Routes.vodPlayer(MediaKey.Recording(it.id))) },
        onRetry = {},
        onChoose = { _, _ -> },
        now = { NOW },
    )

    /** Movies: three rows of films, or a category's [grid] of covers when there is one. */
    @Composable
    private fun Movies(grid: (() -> List<TitleCover>)?, favourites: () -> List<Movie>) = ScreenFrame {
        if (grid != null) {
            CoverGrid(
                grid(),
                empty = "Empty",
                onHighlight = {},
                onOpen = { id -> open(movie(id, grid().first { it.id == id }.name)) },
                onOptions = null,
            )
        } else {
            MovieShelves(
                resume = emptyList(),
                favourites = favourites(),
                recommended = emptyList(),
                recentlyAdded = (11L..18L).map { movie(it, "New $it") },
                genreRows = listOf(GenreGroup("Drama", (21L..28L).map { movie(it, "Drama $it") })),
                onResume = {},
                onOpenMovie = ::open,
            )
        }
    }

    /** A screen with two options, one above the other, that puts the highlight on the first as it opens. */
    @Composable
    private fun StandIn(name: String) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            withFrameNanos {}
            first.requestFocus()
        }
        Column(Modifier.fillMaxSize().background(SetteeColors.Background)) {
            Option("$name option 1", Modifier.focusRequester(first))
            Option("$name option 2")
        }
    }

    @Composable
    private fun Option(label: String, modifier: Modifier = Modifier) {
        Box(modifier.testTag(label).focusable()) { Text(label, SetteeType.Body) }
    }

    /** A rail item, by its icon's description while the rail is closed and by its label while it's open. */
    private fun railItem(name: String) = compose.onNode(hasContentDescription(name) or hasText(name))

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun railItemFocused(name: String) =
        compose.onAllNodes((hasContentDescription(name) or hasText(name)) and isFocused())
            .fetchSemanticsNodes()
            .isNotEmpty()

    /** Back as the remote sends it, through the activity, so whoever handles Back on screen gets it. */
    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun focused(tag: String) = compose.onAllNodes(isFocused()).fetchSemanticsNodes().any {
        it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { "" } == tag
    }

    private fun openSettingsFromRail() {
        homeShowing()
        // By the remote, as a viewer does: requestFocus enters the rail on the open tab's item.
        press(Key.DirectionLeft)
        repeat(RAIL_ITEMS) {
            if (railItemFocused("Settings")) return@repeat
            press(Key.DirectionDown)
        }
        railItem("Settings").assertIsFocused()
        press(Key.DirectionCenter)
        compose.onAllNodes(isFocused() and hasTestTag("Settings option 1")).onFirst().assertExists()
    }

    @Test
    fun `Back from Settings puts the highlight back on the rail's Settings item`() {
        setApp()
        openSettingsFromRail()

        back()

        railItem("Settings").assertIsFocused()
        captureScreen("main_back_from_settings")
    }

    @Test
    fun `Back to Home from a title's page after playing it puts the highlight on the card picked`() {
        setApp()
        homeShowing()
        press(Key.DirectionRight, times = 2)
        press(Key.DirectionCenter)
        assertThat(opened).isEqualTo("Added 3")
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()
        // Play from the page, then Back from the player, which puts the page back: the player let
        // the main screen go, so it was built again under the page.
        compose.runOnIdle { nav.navigate(Routes.vodPlayer(MediaKey.Movie(3))) }
        compose.onAllNodes(isFocused() and hasTestTag("Player option 1")).onFirst().assertExists()
        compose.runOnIdle { nav.leaveVodPlayer(nav.currentBackStackEntry!!, Routes.movieDetail(3)) }
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()

        back()
        press(Key.DirectionCenter)

        assertThat(openedCount).isEqualTo(2)
        assertThat(opened).isEqualTo("Added 3")
    }

    @Test
    fun `while Settings is open the remote never reaches the rail or Home under it`() {
        var recent by mutableStateOf(covers("Added", 1L..8L))
        setApp(recent = { recent })
        openSettingsFromRail()

        press(Key.DirectionLeft, times = 3)
        press(Key.DirectionUp, times = 3)
        press(Key.DirectionRight, times = 3)

        compose.onNodeWithTag("Settings option 1").assertIsFocused()
    }

    @Test
    fun `Home's rows changing under Settings never take the highlight from it`() {
        var recent by mutableStateOf(covers("Added", 1L..8L))
        setApp(recent = { recent })
        openSettingsFromRail()

        // With nothing left to show, Home on screen hands the highlight to the rail.
        recent = emptyList()
        compose.waitForIdle()

        compose.onNodeWithTag("Settings option 1").assertIsFocused()
    }

    @Test
    fun `Back from a title opened on Movies is still on Movies, with the highlight on that title`() {
        setApp()
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.MOVIES) }
        compose.onAllNodes(hasText("Drama 21")).onFirst().assertExists()
        compose.onNodeWithText("Favourite 1").requestFocus()
        press(Key.DirectionDown, times = 2)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        assertThat(opened).isEqualTo("Drama 22")
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()

        back()
        press(Key.DirectionCenter)

        assertThat(openedCount).isEqualTo(2)
        assertThat(opened).isEqualTo("Drama 22")
    }

    /** Whether Home's first card is drawn: placed on screen, under whatever covers it. */
    private fun homeDrawn(): Boolean {
        val card = compose.onAllNodes(hasText("Added 1"))
        return card.fetchSemanticsNodes().isNotEmpty() && card.onFirst().isDisplayed()
    }

    private fun homeShowing() = compose.onAllNodes(hasText("Added 1")).onFirst().assertExists()

    /** Stops the clock, so a screen change can be looked at frame by frame. */
    private fun holdTheClock() {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    /** The few frames a screen change takes: Navigation lets go of the old screen a frame or two after the new one. */
    private fun aFewFrames() = repeat(SWITCH_FRAMES) { compose.mainClock.advanceTimeByFrame() }

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `Settings takes Home's place at once, with no fade`() {
        setApp()
        homeShowing()
        holdTheClock()

        compose.runOnUiThread { nav.navigate(Routes.SETTINGS) }
        aFewFrames()

        assertThat(shown("Settings option 1")).isTrue()
        assertThat(homeDrawn()).isFalse()
    }

    @Test
    fun `Back from Settings shows Home at once, with no fade`() {
        setApp()
        openSettingsFromRail()
        holdTheClock()

        back()
        aFewFrames()

        assertThat(shown("Settings option 1")).isFalse()
        assertThat(homeDrawn()).isTrue()
    }

    @Test
    fun `going on to Home from a screen shows Home at once, with no fade`() {
        setApp()
        openSettingsFromRail()
        holdTheClock()

        // As Setup does when it's finished: on to Home, with nothing left behind it.
        compose.runOnUiThread { nav.leaveSetup(Tab.HOME) }
        aFewFrames()

        assertThat(shown("Settings option 1")).isFalse()
        assertThat(homeDrawn()).isTrue()
    }

    @Test
    fun `a press as Settings opens moves Settings' highlight and never reaches Home`() {
        setApp()
        homeShowing()
        holdTheClock()
        compose.runOnUiThread { nav.navigate(Routes.SETTINGS) }
        aFewFrames()

        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        aFewFrames()

        assertThat(focused("Settings option 2")).isTrue()
        assertThat(openedCount).isEqualTo(0)
    }

    @Test
    fun `Home is let go from under a player as soon as it opens`() {
        setApp()
        homeShowing()
        holdTheClock()

        compose.runOnUiThread { nav.navigate(Routes.vodPlayer(MediaKey.Movie(1))) }
        aFewFrames()

        assertThat(homeDrawn()).isFalse()
        assertThat(shown("Player option 1")).isTrue()
    }

    /** Opens Movies' [grid], which has the films "Grid 1" to "Grid 24", and waits for its covers. */
    private fun openGrid() {
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.MOVIES) }
        compose.onAllNodes(hasText("Grid 1")).onFirst().assertExists()
    }

    /**
     * Plays the title whose page is open; Back from the player puts the page back, over a main
     * screen built again, since the player let it go.
     */
    private fun playAndLeave(id: Long) {
        compose.runOnIdle { nav.navigate(Routes.vodPlayer(MediaKey.Movie(id))) }
        compose.onAllNodes(isFocused() and hasTestTag("Player option 1")).onFirst().assertExists()
        compose.runOnIdle { nav.leaveVodPlayer(nav.currentBackStackEntry!!, Routes.movieDetail(id)) }
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()
    }

    private fun gridCover(title: String) = compose.onNode(hasText(title) and hasClickAction())

    @Test
    fun `Back to a category's grid after playing a title from it puts the highlight on that title, not the rail`() {
        setApp(grid = { gridCovers(1L..24L) })
        openGrid()
        gridCover("Grid 1").requestFocus()
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        val picked = opened
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()
        playAndLeave(openedId)

        back()

        gridCover(picked).assertIsFocused()
        assertThat(railItemFocused("Movies")).isFalse()
        captureScreen("movies_grid_back_from_title")
    }

    /** Opens Grid 3 from a category's grid and plays it; [meanwhile] changes the grid before Back. */
    private fun backToGridAfterPlayingGrid3(meanwhile: (List<TitleCover>) -> List<TitleCover>) {
        var grid by mutableStateOf(gridCovers(1L..24L))
        setApp(grid = { grid })
        openGrid()
        gridCover("Grid 1").requestFocus()
        press(Key.DirectionRight, times = 2)
        press(Key.DirectionCenter)
        assertThat(opened).isEqualTo("Grid 3")
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()
        playAndLeave(3)
        grid = meanwhile(grid)
        compose.waitForIdle()
        back()
    }

    @Test
    fun `Back to a category's grid when the title opened has left it puts the highlight on its first cover`() {
        backToGridAfterPlayingGrid3 { grid -> grid.filterNot { it.name == "Grid 3" } }

        gridCover("Grid 1").assertIsFocused()
        captureScreen("movies_grid_back_title_gone")
    }

    @Test
    fun `Back to a category's grid when another Version now stands for the title opened puts the highlight on it`() {
        // The titles were grouped while it played: Grid 3's cover is now another of its Versions.
        backToGridAfterPlayingGrid3 { grid ->
            grid.map { if (it.id == 3L) TitleCover(99, "4K-EN - Grid 3", it.posterUrl, titleKey = 3) else it }
        }

        gridCover("Grid 3").assertIsFocused()
    }

    @Test
    fun `Back to a category's grid when the titles were grouped and the Version opened has gone finds its title`() {
        // Opened before the titles were grouped, under its own id; grouped since, under another Version's,
        // and a refresh took the one opened away.
        backToGridAfterPlayingGrid3 { grid ->
            grid.map { if (it.id == 3L) TitleCover(40, "4K-EN - Grid 3", it.posterUrl, titleKey = 40) else it }
        }

        gridCover("Grid 3").assertIsFocused()
    }

    @Test
    fun `a grid's cover not grouped into its title yet shows its cleaned name and its name's Quality`() {
        setApp(grid = {
            listOf(TitleCover(1, "4K-EN - Barbie (2023)", null, badge = CoverBadge.FromName)) + gridCovers(2L..12L)
        })
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.MOVIES) }

        gridCover("Barbie (2023)").assertExists()
        compose.onAllNodes(hasText("4K")).onFirst().assertExists()
        captureScreen("movies_grid_ungrouped")
    }

    @Test
    fun `Back to Movies' rows after playing goes into the rows, never the rail`() {
        setApp()
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.MOVIES) }
        compose.onAllNodes(hasText("Drama 21")).onFirst().assertExists()
        compose.onNodeWithText("Favourite 1").requestFocus()
        press(Key.DirectionCenter)
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()
        playAndLeave(1)

        back()

        val highlighted = compose.onNode(isFocused()).fetchSemanticsNode()
            .config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
            .joinToString()
        assertThat(highlighted).containsMatch("Favourite|New|Drama")
        assertThat(railItemFocused("Movies")).isFalse()
    }

    @Test
    fun `Back to Movies when the title opened has left its row puts the highlight on the card now in its place`() {
        var favourites by mutableStateOf((1L..8L).map { movie(it, "Favourite $it") })
        setApp(favourites = { favourites })
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.MOVIES) }
        compose.onAllNodes(hasText("Drama 21")).onFirst().assertExists()
        compose.onNodeWithText("Favourite 1").requestFocus()
        press(Key.DirectionRight, times = 2)
        press(Key.DirectionCenter)
        assertThat(opened).isEqualTo("Favourite 3")
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()
        favourites = favourites.filterNot { it.name == "Favourite 3" }
        compose.waitForIdle()

        back()

        compose.onNodeWithText("Favourite 4").assertIsFocused()
        captureScreen("movies_for_you_back_title_gone")
    }

    @Test
    fun `Back to Movies when the title opened has left after a player let Movies go still lands on its row`() {
        var favourites by mutableStateOf((1L..8L).map { movie(it, "Favourite $it") })
        setApp(favourites = { favourites })
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.MOVIES) }
        compose.onAllNodes(hasText("Drama 21")).onFirst().assertExists()
        compose.onNodeWithText("Favourite 1").requestFocus()
        press(Key.DirectionRight, times = 2)
        press(Key.DirectionCenter)
        compose.onAllNodes(isFocused() and hasTestTag("Movie option 1")).onFirst().assertExists()
        playAndLeave(3)
        favourites = favourites.filterNot { it.name == "Favourite 3" }
        compose.waitForIdle()

        back()

        compose.onNodeWithText("Favourite 4").assertIsFocused()
    }

    /** Opens Recordings and waits for its rows. */
    private fun openRecordings() {
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.RECORDINGS) }
        compose.onAllNodes(hasText("Recording 1")).onFirst().assertExists()
    }

    private fun recordingRow(title: String) = compose.onNode(hasText(title) and hasClickAction())

    /** Plays the highlighted recording, then Back from the player, which has no title page to go to. */
    private fun playRecordingAndLeave() {
        press(Key.DirectionCenter)
        compose.onAllNodes(isFocused() and hasTestTag("Player option 1")).onFirst().assertExists()
        compose.runOnIdle { nav.leaveVodPlayer(nav.currentBackStackEntry!!, null) }
        compose.waitForIdle()
    }

    @Test
    fun `Back from a recording puts the highlight back on its row, not the rail`() {
        setApp()
        openRecordings()
        recordingRow("Recording 2").requestFocus()

        playRecordingAndLeave()

        recordingRow("Recording 2").assertIsFocused()
        assertThat(railItemFocused("Recordings")).isFalse()
        captureScreen("recordings_back_from_recording")
    }

    @Test
    fun `Back from a recording deleted while it played puts the highlight on the first row`() {
        var recordings by mutableStateOf((1L..3L).map(::recording))
        setApp(recordings = { recordings })
        openRecordings()
        recordingRow("Recording 2").requestFocus()
        press(Key.DirectionCenter)
        compose.onAllNodes(isFocused() and hasTestTag("Player option 1")).onFirst().assertExists()
        recordings = recordings.filterNot { it.id == 2L }

        compose.runOnIdle { nav.leaveVodPlayer(nav.currentBackStackEntry!!, null) }
        compose.waitForIdle()

        recordingRow("Recording 1").assertIsFocused()
        assertThat(railItemFocused("Recordings")).isFalse()
    }

    @Test
    fun `Back from the last recording, deleted while it played, puts the highlight on the rail's Recordings item`() {
        var recordings by mutableStateOf(listOf(recording(1)))
        setApp(recordings = { recordings })
        openRecordings()
        recordingRow("Recording 1").requestFocus()
        press(Key.DirectionCenter)
        compose.onAllNodes(isFocused() and hasTestTag("Player option 1")).onFirst().assertExists()
        recordings = emptyList()

        compose.runOnIdle { nav.leaveVodPlayer(nav.currentBackStackEntry!!, null) }
        compose.waitForIdle()

        assertThat(railItemFocused("Recordings")).isTrue()
    }

    @Test
    fun `Back from an episode whose series has gone puts the highlight on a cover in Shows, not the rail`() {
        setApp()
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.SHOWS) }
        compose.onAllNodes(hasText("Show 1")).onFirst().assertExists()
        compose.onNode(hasText("Show 3") and hasClickAction()).requestFocus()
        compose.runOnIdle { nav.navigate(Routes.vodPlayer(MediaKey.Episode(30))) }
        compose.onAllNodes(isFocused() and hasTestTag("Player option 1")).onFirst().assertExists()
        shows = shows.filterNot { it.id == 3L }

        // The series has gone, so the episode has no title page to go back to.
        compose.runOnIdle { nav.leaveVodPlayer(nav.currentBackStackEntry!!, null) }
        compose.waitForIdle()

        assertThat(highlightedText()).contains("Show")
        assertThat(railItemFocused("Shows")).isFalse()
    }

    /** The text of whatever has the highlight, or nothing when nothing has it. */
    private fun highlightedText(): String = compose.onAllNodes(isFocused()).fetchSemanticsNodes().joinToString {
        it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.joinToString()
    }

    private fun series(id: Long) = Series(
        id = id,
        sourceId = 1,
        seriesId = "$id",
        name = "Show $id",
        categoryId = null,
        posterUrl = "https://example.com/s$id.jpg",
        rating = null,
        year = null,
        plot = null,
    )

    /** The app, shown so that [StateRestorationTester.emulateSavedInstanceStateRestore] can rebuild it. */
    private fun setRestorableApp(
        recordings: List<Recording> = (1L..3L).map(::recording),
        recordingsLoadLate: Boolean = false,
    ): StateRestorationTester {
        val restoration = StateRestorationTester(compose)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        this.recordingsLoadLate = recordingsLoadLate
        setApp(recordings = { recordings }) { app ->
            restoration.setContent {
                val inputMode = LocalInputModeManager.current
                SideEffect { inputMode.requestInputMode(InputMode.Keyboard) }
                SetteeTheme { Box(Modifier.fillMaxSize().background(SetteeColors.Background)) { app() } }
            }
        }
        return restoration
    }

    /** Opens [tab] and waits for [shown] in it, then has Android let the app go and bring it back. */
    private fun restoreOn(
        tab: Tab,
        shown: String,
        highlight: String? = null,
        recordings: List<Recording> = (1L..3L).map(::recording),
    ) {
        val restoration = setRestorableApp(recordings)
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(tab) }
        compose.onAllNodes(hasText(shown, substring = true)).onFirst().assertExists()
        highlight?.let { compose.onNode(hasText(it) and hasClickAction()).requestFocus() }

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
    }

    @Test
    fun `brought back on Movies, the highlight is in Movies' rows, not the rail`() {
        restoreOn(Tab.MOVIES, shown = "Drama 21")

        assertThat(highlightedText()).containsMatch("Favourite|New|Drama")
        assertThat(railItemFocused("Movies")).isFalse()
    }

    @Test
    fun `brought back on Recordings whose rows load late, the highlight is on the row it was on once they arrive`() {
        // As a view model made anew does: no recordings at first, then the database's a moment later.
        val restoration = setRestorableApp(recordingsLoadLate = true)
        homeShowing()
        compose.runOnIdle { nav.selectShellTab(Tab.RECORDINGS) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(LOAD_MILLIS)
        compose.onAllNodes(hasText("Recording 1")).onFirst().assertExists()
        recordingRow("Recording 2").requestFocus()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        recordingRow("Recording 2").assertIsFocused()
        assertThat(railItemFocused("Recordings")).isFalse()
    }

    @Test
    fun `brought back on Recordings with none, the highlight is on the rail's Recordings item`() {
        restoreOn(Tab.RECORDINGS, shown = "No recordings yet", recordings = emptyList())

        assertThat(railItemFocused("Recordings")).isTrue()
    }

    @Test
    fun `brought back on Recordings, the highlight is on the row it was on`() {
        restoreOn(Tab.RECORDINGS, shown = "Recording 1", highlight = "Recording 2")

        recordingRow("Recording 2").assertIsFocused()
        assertThat(railItemFocused("Recordings")).isFalse()
    }

    @Test
    fun `brought back on Shows, the highlight is on a cover in Shows, not the rail`() {
        restoreOn(Tab.SHOWS, shown = "Show 1")

        assertThat(highlightedText()).contains("Show")
        assertThat(railItemFocused("Shows")).isFalse()
    }

    private fun recording(id: Long) = Recording(
        id = id,
        channelId = id,
        sourceId = 1,
        channelName = "Channel $id",
        title = "Recording $id",
        filePath = "/rec/$id.ts",
        streamUrl = "",
        startedAtMillis = NOW - id * HOUR,
        endedAtMillis = NOW - id * HOUR + HOUR / 2,
        status = RecordingStatus.COMPLETED,
    )

    private fun gridCovers(ids: LongRange) = ids.map {
        TitleCover(it, "Grid $it", "https://example.com/$it.jpg")
    }

    private fun covers(name: String, ids: LongRange) = ids.map { Cover(VodTitle.OfMovie(movie(it, "$name $it"))) }

    private fun movie(id: Long, name: String) = Movie(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = name,
        categoryId = null,
        posterUrl = "https://example.com/$id.jpg",
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mp4",
        streamUrl = "",
    )

    private companion object {
        /** More than the rail has, so walking Down through it always reaches the bottom. */
        const val RAIL_ITEMS = 10

        /** Frames enough for any screen change: a fade would take at least 18. */
        const val SWITCH_FRAMES = 6

        /** Longer than the tab is given to answer, as the database can take on a Stick. */
        const val LOAD_MILLIS = 400L

        const val NOW = 1_800_000_000_000L
        const val HOUR = 3_600_000L
    }
}
