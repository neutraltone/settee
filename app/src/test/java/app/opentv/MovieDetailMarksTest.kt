/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.test.espresso.Espresso
import app.opentv.data.model.Movie
import app.opentv.data.repo.CoverStatus
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.VersionTraits
import app.opentv.data.repo.VodQualities
import app.opentv.data.repo.WatchStatus
import app.opentv.ui.VodViewModel
import app.opentv.ui.vod.MovieDetailContent
import app.opentv.ui.vod.MovieDetailScreen
import app.opentv.ui.vod.PageVersions
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Marking a film watched or unwatched from its page, and playing it from the start (#725). */
// Plain Application: OpenTvApp schedules WorkManager on start, which a lone composable doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class MovieDetailMarksTest {

    private val compose = createComposeRule()

    @get:Rule
    val testGraph = TestGraph(compose, http = FakePanel().http)

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val film = Movie(
        id = 7,
        sourceId = 1,
        streamId = "m",
        name = "The Quiet Road",
        categoryId = null,
        posterUrl = "https://example.com/poster.jpg",
        rating = 7.8,
        year = 2021,
        plot = "A long drive home, and everything said on the way.",
        durationSeconds = 112 * 60,
        containerExtension = "mkv",
        streamUrl = "https://example.com/m.mkv",
        backdropUrl = "https://example.com/backdrop.jpg",
        genre = "Drama, Road",
        cast = "Somebody Famous, Second Billing, Third Billing, Fourth Billing",
        director = "Someone Else",
        writer = "A Writer, Second Writer",
        studio = "Big Studio",
    )

    private fun choice(id: Long, traits: VersionTraits, playable: Boolean = true, playing: Boolean = false) =
        VodQualities.Choice(MediaKey.Movie(id), traits, playable, playing)

    private val fourVersions = PageVersions(
        choices = listOf(
            choice(1, VersionTraits(qualityRank = 400, qualityLabel = "4K"), playable = false),
            choice(2, VersionTraits(qualityRank = 200, qualityLabel = "HD", language = "de")),
            choice(3, VersionTraits(), playing = true),
            choice(4, VersionTraits(fromAddons = true)),
        ),
    )

    private var plays = 0
    private var playsFromStart = 0
    private val chosen = mutableListOf<MediaKey>()
    private val watchedRequests = mutableListOf<Boolean>()

    // Set before [show].
    private var versions = PageVersions()
    private var favourite = false
    private var fontScale = 1f

    private fun show(
        movie: Movie = film,
        resumes: Boolean = false,
        status: CoverStatus? = null,
        addons: Boolean = false,
    ) {
        compose.setTvContent {
            AtFontScale(fontScale) {
                MovieDetailContent(
                    movie = movie,
                    resumes = resumes,
                    status = status,
                    favourite = favourite,
                    findAddonStreams = if (addons) ({ emptyFlow() }) else null,
                    similar = emptyList(),
                    onOpenMovie = {},
                    onOpenPerson = {},
                    onPlay = { plays++ },
                    onPlayFromStart = { playsFromStart++ },
                    onPlayAddonStream = {},
                    onSetFavourite = {},
                    onSetWatched = { watchedRequests += it },
                    versions = versions,
                    onChooseVersion = { chosen += it },
                )
            }
        }
        settle()
    }

    // The page places its highlight a moment after it appears.
    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        settle()
    }

    private val partway = CoverStatus.InProgress(progress = 0.7f, remainingMillis = null)

    private fun holdOk() {
        compose.onNode(isFocused()).performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(1_000)
            keyUp(Key.DirectionCenter)
        }
        settle()
    }

    private val inPanel = isFocused() and hasAnyAncestor(isDialog())

    private fun pressInPanel(key: Key) {
        compose.onNode(inPanel).performKeyInput { pressKey(key) }
        settle()
    }

    private fun showScreen(movieId: Long) {
        val viewModel = testGraph.viewModel { VodViewModel(testGraph.app, testGraph.graph) }
        compose.setTvContent {
            MovieDetailScreen(
                movieId = movieId,
                onPlay = { plays++ },
                onPlayFromStart = { playsFromStart++ },
                onPlayAddonStream = {},
                onOpenMovie = {},
                onOpenPerson = {},
                onBack = {},
                viewModel = viewModel,
            )
        }
        settle()
    }

    @Test
    fun `Mark watched comes after Favourite, and marks at once`() {
        show()

        press(Key.DirectionRight)
        press(Key.DirectionRight)
        compose.onNodeWithText("Mark watched").assertIsFocused()
        press(Key.DirectionCenter)

        assertThat(watchedRequests).containsExactly(true)
    }

    @Test
    fun `a film part way through can be marked watched`() {
        show(resumes = true, status = CoverStatus.InProgress(progress = 0.7f, remainingMillis = null))

        compose.onNodeWithText("Mark watched").performClick()

        assertThat(watchedRequests).containsExactly(true)
    }

    @Test
    fun `a Watched film's button marks it unwatched`() {
        show(status = CoverStatus.Watched)

        compose.onNodeWithText("Mark unwatched").performClick()

        assertThat(watchedRequests).containsExactly(false)
    }

    @Test
    fun `where long labels don't fit, the highlighted button keeps its label and others show their icon`() {
        favourite = true
        versions = fourVersions
        fontScale = 1.5f
        show(resumes = true, status = CoverStatus.Watched, addons = true)

        val labels = listOf("Resume", "Quality", "Remove favourite", "Mark unwatched", "Add-on sources")
        fun row() = labels.map { label ->
            val named = hasText(label) or hasContentDescription(label)
            compose.onNode(named and hasClickAction()).fetchSemanticsNode().boundsInRoot
        }
        fun assertOneRow() {
            val bounds = row()
            assertThat(bounds.map { it.top }.distinct()).hasSize(1)
            assertThat(bounds.last().right).isAtMost(compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
            assertThat(bounds.zipWithNext().all { (left, right) -> left.right <= right.left }).isTrue()
        }
        assertOneRow()
        captureScreen("movie_detail_long_labels")
        compose.onNode(hasText("Resume") and isFocused()).assertExists()
        compose.onNode(hasText("Remove favourite")).assertDoesNotExist()
        compose.onNode(hasContentDescription("Remove favourite") and hasClickAction()).assertExists()
        // Every other button is its icon alone, not just the longest.
        assertThat(labels.drop(1).count { compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isEmpty() })
            .isEqualTo(labels.size - 1)

        repeat(2) { press(Key.DirectionRight) }

        assertOneRow()
        captureScreen("movie_detail_long_labels_favourite")
        compose.onNode(hasText("Remove favourite") and isFocused()).assertExists()
        // The others all make room: no label is ever cut.
        assertThat(labels.count { compose.onAllNodes(hasText(it)).fetchSemanticsNodes().isEmpty() })
            .isEqualTo(labels.size - 1)
    }

    @Test
    fun `Resume, the status and Continue Watching follow a mark made on the page, which keeps the Highlight`() {
        val graph = testGraph.graph
        runBlocking {
            graph.database.sources().insert(PANEL_SOURCE)
            graph.database.movies().upsertAll(listOf(film))
            graph.viewerLibrary.recordProgress("movie:7", positionMillis = 3_000_000, durationMillis = 6_000_000)
        }
        showScreen(film.id)
        compose.onNodeWithText("Resume").assertIsFocused()

        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)

        compose.onNodeWithText("Mark unwatched").assertIsFocused()
        compose.onNodeWithText("Play").assertExists()
        compose.onNode(hasText("Watched", substring = true) and hasText("Drama", substring = true)).assertExists()
        assertThat(runBlocking { graph.viewerLibrary.continueWatchingMovies().first() }).isEmpty()

        press(Key.DirectionCenter)

        compose.onNodeWithText("Mark watched").assertIsFocused()
        compose.onNodeWithText("Play").assertExists()
        assertThat(runBlocking { graph.viewerLibrary.marks.statusOf("movie:7") }).isEqualTo(WatchStatus.Unwatched)
    }

    @Test
    fun `holding OK on Resume asks whether to play from the start, and starts on Resume`() {
        show(resumes = true, status = partway)

        holdOk()

        compose.onNodeWithText("Play from start?").assertIsDisplayed()
        compose.onNode(hasText("Resume") and inPanel).assertExists()
        assertThat(plays + playsFromStart).isEqualTo(0)
        captureScreen("movie_detail_play_from_start")

        pressInPanel(Key.DirectionCenter)

        assertThat(plays to playsFromStart).isEqualTo(1 to 0)
        compose.onNodeWithText("Play from start?").assertDoesNotExist()
    }

    @Test
    fun `Menu on Resume asks too, and Play from start plays from the start`() {
        show(resumes = true, status = partway)

        press(Key.Menu)
        pressInPanel(Key.DirectionUp)
        pressInPanel(Key.DirectionCenter)

        assertThat(plays to playsFromStart).isEqualTo(0 to 1)
    }

    @Test
    fun `a long press on Resume asks too, and Back closes it with the Highlight on Resume`() {
        show(resumes = true, status = partway)

        compose.onNodeWithText("Resume").performTouchInput { longClick() }
        settle()
        compose.onNodeWithText("Play from start?").assertIsDisplayed()
        Espresso.pressBack()
        settle()

        compose.onNodeWithText("Play from start?").assertDoesNotExist()
        compose.onNodeWithText("Resume").assertIsFocused()
        assertThat(plays + playsFromStart).isEqualTo(0)
    }

    @Test
    fun `OK on Resume still resumes at once`() {
        show(resumes = true, status = partway)

        press(Key.DirectionCenter)

        assertThat(plays to playsFromStart).isEqualTo(1 to 0)
    }

    @Test
    fun `the panel leaves the saved position as it was, however it closes`() {
        val graph = testGraph.graph
        runBlocking {
            graph.database.sources().insert(PANEL_SOURCE)
            graph.database.movies().upsertAll(listOf(film))
            graph.viewerLibrary.recordProgress("movie:7", positionMillis = 3_000_000, durationMillis = 6_000_000)
        }
        val saved = { runBlocking { graph.database.positions().get(1, "movie:7") } }
        val before = saved()
        showScreen(film.id)

        holdOk()
        Espresso.pressBack()
        settle()
        assertThat(saved()).isEqualTo(before)

        holdOk()
        pressInPanel(Key.DirectionCenter)
        assertThat(saved()).isEqualTo(before)

        press(Key.Menu)
        pressInPanel(Key.DirectionUp)
        pressInPanel(Key.DirectionCenter)
        // The player starts from 0, and saves over the old point only once it has played a few seconds.
        assertThat(saved()).isEqualTo(before)
        assertThat(plays to playsFromStart).isEqualTo(1 to 1)
    }

    @Test
    fun `there's nothing to ask on Play, however it's pressed`() {
        show()

        press(Key.Menu)
        compose.onNodeWithText("Play from start?").assertDoesNotExist()

        holdOk()
        compose.onNodeWithText("Play from start?").assertDoesNotExist()

        compose.onNodeWithText("Play").performTouchInput { longClick() }
        settle()
        compose.onNodeWithText("Play from start?").assertDoesNotExist()
    }

    @Test
    fun `there's nothing to ask where Resume opens the add-on picker, however it's pressed`() {
        versions = PageVersions(playOpensPicker = true)
        show(movie = film.copy(streamUrl = ""), resumes = true, status = partway, addons = true)

        press(Key.Menu)
        compose.onNodeWithText("Play from start?").assertDoesNotExist()

        holdOk()
        compose.onNodeWithText("Play from start?").assertDoesNotExist()

        compose.onNodeWithText("Resume").performTouchInput { longClick() }
        settle()
        compose.onNodeWithText("Play from start?").assertDoesNotExist()
    }

    @Test
    fun `Play from start asks before another language, then plays it from the start`() {
        versions = PageVersions(otherLanguage = PageVersions.OtherLanguage(MediaKey.Movie(2), "de"))
        show(resumes = true, status = partway)

        press(Key.Menu)
        pressInPanel(Key.DirectionUp)
        pressInPanel(Key.DirectionCenter)
        assertThat(playsFromStart).isEqualTo(0)
        compose.onNodeWithText("Play in German").performClick()
        settle()

        assertThat(chosen).containsExactly(MediaKey.Movie(2))
        assertThat(plays to playsFromStart).isEqualTo(0 to 1)
    }

    @Test
    fun `the page's marks and Play from start are translated into every language`() {
        val keys = listOf(
            "options_mark_watched",
            "options_mark_unwatched",
            "options_play_from_start",
            "vod_play_from_start_title",
        )
        val translations = File("src/main/res").listFiles { f -> File(f, "strings.xml").exists() && "-" in f.name }!!
        assertThat(translations).hasLength(30)
        translations.forEach { folder ->
            val strings = File(folder, "strings.xml").readText()
            keys.forEach { assertWithMessage(folder.name).that(strings).contains("name=\"$it\"") }
        }
    }
}
