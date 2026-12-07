/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.repo.HomeArrangement
import app.opentv.data.repo.HomeRowKind
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.VodTitle
import app.opentv.ui.BecauseYouWatched
import app.opentv.ui.Cover
import app.opentv.ui.HomeContent
import app.opentv.ui.ResumeItem
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home's Trending shows and Trending movies rows: where they sit, and when they're there at all. */
// Plain Application: OpenTvApp schedules WorkManager on start, which lone composables don't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeTrendingTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val artwork = PlaceholderArtwork()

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

    private fun series(id: Long, name: String) = Series(
        id = id,
        sourceId = 1,
        seriesId = "$id",
        name = name,
        categoryId = null,
        posterUrl = "https://example.com/$id.jpg",
        rating = null,
        year = null,
        plot = null,
    )

    private val resume =
        listOf(ResumeItem(MediaKey.Movie(9), "Collateral", posterUrl = null, progress = 0.4f, titleKey = "movie:1:9"))

    private val trendingShows = listOf(series(31, "Shogun"), series(32, "The Bear"), series(33, "Slow Horses"))
        .map { Cover(VodTitle.OfSeries(it)) }
    private val trendingMovies = listOf(movie(41, "Dune"), movie(42, "Alien"), movie(43, "Brazil"))
        .map { Cover(VodTitle.OfMovie(it)) }
    private val likeHeat = BecauseYouWatched("Heat", listOf(Cover(VodTitle.OfMovie(movie(21, "Ronin")))))

    /** The movie a test's Home last opened. */
    private var opened: Movie? = null

    private fun setHome(
        arrangement: HomeArrangement = HomeArrangement.USUAL,
        shows: List<Cover> = trendingShows,
        movies: List<Cover> = trendingMovies,
    ) = compose.setTvContent {
        HomeContent(
            continueWatching = resume,
            favouriteShows = emptyList(),
            favouriteMovies = emptyList(),
            favouriteChannels = emptyList(),
            onResume = {},
            onOpenSeries = {},
            onOpenMovie = { opened = it },
            onPlayChannel = {},
            takeFocus = true,
            recentMovies = listOf(Cover(VodTitle.OfMovie(movie(11, "Drive")))),
            arrangement = arrangement,
            becauseYouWatched = likeHeat,
            trendingShows = shows,
            trendingMovies = movies,
        )
    }

    private fun topOf(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top

    private fun leftOf(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().left

    /** Brings [text] fully onto the screen, as HomeContentTest does. */
    private fun scrollTo(text: String) {
        val list = compose.onAllNodes(hasScrollToNodeAction())[0]
        list.performScrollToNode(hasText(text))
        val below =
            compose.onNodeWithText(text).getUnclippedBoundsInRoot().bottom - list.getUnclippedBoundsInRoot().bottom
        if (below > 0.dp) {
            val by = with(compose.density) { below.toPx() }
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) }
        }
    }

    @Test
    fun `Trending shows and Trending movies come after Continue Watching and above Because you watched`() {
        setHome()

        captureScreen("home_trending")
        assertThat(leftOf("Shogun")).isLessThan(leftOf("The Bear"))
        assertThat(leftOf("Dune")).isLessThan(leftOf("Alien"))
        val order = listOf("Continue watching", "Trending shows", "Trending movies", "Because you watched Heat")
        order.zipWithNext { above, below ->
            scrollTo(below)
            assertThat(topOf(above)).isLessThan(topOf(below))
        }
        scrollTo("Dune")
        compose.onNodeWithText("Dune").performClick()
        assertThat(opened).isEqualTo(movie(41, "Dune"))
    }

    @Test
    fun `a Trending row with nothing in it, too few matches, is left off Home`() {
        setHome(movies = emptyList())

        compose.onNodeWithText("Trending shows").assertExists()
        compose.onNodeWithText("Trending movies").assertDoesNotExist()
    }

    @Test
    fun `a Profile that hid Trending shows doesn't get it, and keeps Trending movies`() {
        setHome(HomeArrangement.USUAL.withShown(HomeRowKind.TRENDING_SHOWS, false))

        compose.onNodeWithText("Trending shows").assertDoesNotExist()
        compose.onNodeWithText("Shogun").assertDoesNotExist()
        compose.onNodeWithText("Trending movies").assertExists()
    }
}
