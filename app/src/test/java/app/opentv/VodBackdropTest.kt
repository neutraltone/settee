/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.repo.CoverStatus
import app.opentv.data.repo.TitleKind
import app.opentv.data.repo.TitleLogoSubject
import app.opentv.ui.Backdrop
import app.opentv.ui.VodViewModel
import app.opentv.ui.vod.BackdropText
import app.opentv.ui.vod.LocalTitleLogos
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What Movies' and Shows' backdrop shows for a title (#161), and that its text fits (#507). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VodBackdropTest {

    @get:Rule
    val testGraph = TestGraph()

    @get:Rule
    val compose = createComposeRule()

    private val app = testGraph.app
    private val graph = testGraph.graph
    private val viewModel by lazy { testGraph.track(VodViewModel(app, graph)) }

    private fun movie(backdrop: String?) = Movie(
        id = 1,
        sourceId = 1,
        streamId = "1",
        name = "Heat",
        categoryId = "c",
        posterUrl = "https://example.com/poster.jpg",
        rating = null,
        year = null,
        plot = "A heist.",
        durationSeconds = null,
        containerExtension = "mkv",
        streamUrl = "https://example.com/1",
        backdropUrl = backdrop,
    )

    @Test
    fun `a film with only a cover has no backdrop art, rather than its cover across the screen`() = runBlocking {
        graph.database.movies().upsertAll(listOf(movie(backdrop = null)))

        val shown = viewModel.movieBackdrop(1).toList().last()

        assertThat(shown?.title).isEqualTo("Heat")
        assertThat(shown?.imageUrl).isNull()
    }

    @Test
    fun `a film's backdrop is its wide art`() = runBlocking {
        graph.database.movies().upsertAll(listOf(movie(backdrop = "https://example.com/wide.jpg")))

        assertThat(viewModel.movieBackdrop(1).toList().last()?.imageUrl).isEqualTo("https://example.com/wide.jpg")
    }

    @Test
    fun `a show part way through an episode says so`() = runBlocking {
        graph.database.series().upsertAll(
            listOf(Series(7, 1, "s", "The Show", "c", null, null, null, "A show.")),
        )
        graph.database.episodes().upsertAll(listOf(testEpisode(2, 4)))
        graph.viewerLibrary.recordProgress("ep:24", positionMillis = 600_000, durationMillis = 2_400_000)

        val status = viewModel.seriesBackdrop(7).toList().last()?.status

        assertThat(status).isInstanceOf(CoverStatus.InProgress::class.java)
    }

    @Test
    fun `a film's backdrop carries its year, its first two genres and its running time`() = runBlocking {
        graph.database.movies().upsertAll(
            listOf(
                movie(backdrop = null).copy(year = 1995, genre = "Crime, Drama, Thriller", durationSeconds = 10_200),
            ),
        )

        val shown = viewModel.movieBackdrop(1).toList().last()

        assertThat(shown?.year).isEqualTo(1995)
        assertThat(shown?.genres).containsExactly("Crime", "Drama").inOrder()
        assertThat(shown?.runtimeSeconds).isEqualTo(10_200)
    }

    @Test
    @Config(qualifiers = TV_1080P)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `at a larger font size the backdrop's synopsis shows all three of its lines`() {
        val backdrop = Backdrop(
            title = "Heat",
            imageUrl = null,
            status = null,
            synopsis = SYNOPSIS,
            year = 1995,
            genres = listOf("Crime", "Drama"),
            runtimeSeconds = 10_200,
        )
        compose.setTvContent { AtFontScale(1.3f) { BackdropText(backdrop) } }
        compose.mainClock.advanceTimeBy(FADE_MILLIS)

        // All three of the synopsis's lines: squeezed for height, it ends its last whole line early.
        val synopsis = compose.onNodeWithText(SYNOPSIS, useUnmergedTree = true).assertNoLineCut()
        assertThat(synopsis.textLayout().lineCount).isEqualTo(SYNOPSIS_LINES)
        captureScreen("resting_backdrop_font_1_3")
    }

    private fun heat(logo: TitleLogoSubject?, id: Long = 1, title: String = "Heat") = Backdrop(
        title = title,
        imageUrl = null,
        status = null,
        synopsis = "A heist.",
        year = 1995,
        genres = listOf("Crime"),
        runtimeSeconds = 10_200,
        logo = logo ?: TitleLogoSubject(TitleKind.MOVIE, id, logos = "/heat.svg", chosen = "/heat.svg"),
    )

    @Test
    @Config(qualifiers = TV_1080P)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a title whose Title Logo is ready shows it on the Listings' Hero, labelled with its title`() {
        compose.setTvContent {
            CompositionLocalProvider(LocalTitleLogos provides FakeTitleLogos(1)) { BackdropText(heat(logo = null)) }
        }
        compose.mainClock.advanceTimeBy(FADE_MILLIS)

        compose.onNodeWithContentDescription("Heat").assertIsDisplayed()
        compose.onNodeWithText("Heat").assertDoesNotExist()
        captureScreen("resting_backdrop_title_logo")
    }

    @Test
    @Config(qualifiers = TV_1080P)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a title whose logo isn't ready keeps its written title while shown, and has it from the next time`() {
        val logos = FakeTitleLogos(readyOnceLookedAt = true)
        var shown by mutableStateOf(heat(logo = null))
        compose.setTvContent { CompositionLocalProvider(LocalTitleLogos provides logos) { BackdropText(shown) } }
        compose.mainClock.advanceTimeBy(FADE_MILLIS)

        // Ready now, and the stored row says so, but this title's written title is on screen.
        assertThat(logos.ready).contains(1L)
        compose.runOnIdle { shown = shown.copy(synopsis = "A heist, in full.") }
        compose.mainClock.advanceTimeBy(FADE_MILLIS)
        compose.onNodeWithText("Heat").assertIsDisplayed()
        compose.onNodeWithContentDescription("Heat").assertDoesNotExist()
        captureScreen("resting_backdrop_written_title")

        compose.runOnIdle { shown = heat(logo = null, id = 2, title = "Ronin") }
        compose.mainClock.advanceTimeBy(FADE_MILLIS)
        compose.onNodeWithText("Ronin").assertIsDisplayed()
        compose.runOnIdle { shown = heat(logo = null) }
        compose.mainClock.advanceTimeBy(FADE_MILLIS)

        compose.onNodeWithContentDescription("Heat").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = TV_1080P)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a logo ready while the last title fades out is the next title's, as its name is drawn`() {
        val logos = FakeTitleLogos()
        var shown by mutableStateOf(heat(logo = null, id = 2, title = "Ronin"))
        compose.setTvContent { CompositionLocalProvider(LocalTitleLogos provides logos) { BackdropText(shown) } }
        compose.mainClock.advanceTimeBy(FADE_MILLIS)
        compose.mainClock.autoAdvance = false

        compose.runOnIdle { shown = heat(logo = null) }
        // Part way through Ronin fading out, Heat's logo comes into memory, promoted from its card.
        stepFrames(HALF_A_FADE_MILLIS)
        logos.ready += 1L
        stepFrames(FADE_MILLIS)

        compose.onNodeWithContentDescription("Heat").assertIsDisplayed()
        compose.onNodeWithText("Heat").assertDoesNotExist()
        captureScreen("resting_backdrop_logo_ready_in_fade")
    }

    @Test
    @Config(qualifiers = TV_1080P)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a logo ready only once the title's name has started to show waits for its next visit`() {
        val logos = FakeTitleLogos()
        var shown by mutableStateOf(heat(logo = null, id = 2, title = "Ronin"))
        compose.setTvContent { CompositionLocalProvider(LocalTitleLogos provides logos) { BackdropText(shown) } }
        compose.mainClock.advanceTimeBy(FADE_MILLIS)
        compose.mainClock.autoAdvance = false

        compose.runOnIdle { shown = heat(logo = null) }
        // Ronin has faded out and Heat's name has started fading in.
        stepFrames(FADE_OUT_AND_A_BIT_MILLIS)
        logos.ready += 1L
        stepFrames(FADE_MILLIS)

        compose.onNodeWithText("Heat").assertIsDisplayed()
        compose.onNodeWithContentDescription("Heat").assertDoesNotExist()
    }

    /** Moves the clock on [millis] a frame at a time, letting each frame's work finish, as on a screen. */
    private fun stepFrames(millis: Long) {
        repeat((millis / FRAME_MILLIS).toInt()) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
    }

    private companion object {
        const val SYNOPSIS_LINES = 3
        const val FADE_MILLIS = 1_000L
        const val HALF_A_FADE_MILLIS = 100L
        const val FRAME_MILLIS = 16L
        const val FADE_OUT_AND_A_BIT_MILLIS = 300L
        const val SYNOPSIS = "A group of professional bank robbers start to feel the heat from police when they " +
            "unknowingly leave a clue at their latest heist, and a detective who has given everything to the " +
            "job sets out to catch the one man as driven as he is, across a long summer in Los Angeles."
    }
}
