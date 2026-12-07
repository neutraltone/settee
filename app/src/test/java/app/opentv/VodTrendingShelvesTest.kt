/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.ui.ExpectedRows
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.vod.ForYouLoading
import app.opentv.ui.vod.MovieShelves
import app.opentv.ui.vod.SeriesShelves
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Movies' and Shows' Trending rows on For you: where they sit, and holding their places while they load. */
// Plain Application: OpenTvApp schedules WorkManager on start, which lone composables don't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VodTrendingShelvesTest {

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

    private fun topOf(text: String) = compose.onNodeWithText(text).getUnclippedBoundsInRoot().top

    @Test
    fun `Movies shows Trending between Favourites and Recommended, in TMDB's order`() {
        compose.setTvContent {
            ScreenFrame {
                MovieShelves(
                    resume = emptyList(),
                    favourites = listOf(movie(1, "Heat")),
                    recommended = listOf(movie(2, "Ronin")),
                    recentlyAdded = emptyList(),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenMovie = {},
                    trending = listOf(movie(5, "Dune"), movie(3, "Alien"), movie(4, "Brazil")),
                )
            }
        }

        assertThat(topOf("Trending")).isGreaterThan(topOf("Favourites"))
        assertThat(topOf("Trending")).isLessThan(topOf("Recommended for you"))
        val left = { name: String -> compose.onNodeWithText(name).getUnclippedBoundsInRoot().left }
        assertThat(left("Dune")).isLessThan(left("Alien"))
        assertThat(left("Alien")).isLessThan(left("Brazil"))
        captureScreen("movies_trending")
    }

    @Test
    fun `Trending on its way holds its place, so Recommended doesn't move when it lands`() {
        var trending by mutableStateOf(emptyList<Movie>())
        var loading by mutableStateOf(LOADING_TRENDING)
        compose.setTvContent {
            ScreenFrame {
                MovieShelves(
                    resume = emptyList(),
                    favourites = listOf(movie(1, "Heat")),
                    recommended = listOf(movie(2, "Ronin")),
                    recentlyAdded = emptyList(),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenMovie = {},
                    loading = loading,
                    trending = trending,
                )
            }
        }
        compose.onNodeWithText("Trending").assertExists()
        val recommendedBefore = topOf("Recommended for you")

        trending = listOf(movie(5, "Dune"), movie(3, "Alien"))
        loading = ForYouLoading.NONE
        compose.waitForIdle()

        compose.onNodeWithText("Dune").assertExists()
        assertThat(topOf("Recommended for you")).isEqualTo(recommendedBefore)
    }

    @Test
    fun `Shows holds Trending's place while it's on its way`() {
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = emptyList(),
                    favourites = listOf(series(1, "Severance")),
                    recommended = listOf(series(2, "Slow Horses")),
                    recentlyAdded = emptyList(),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                    loading = LOADING_TRENDING,
                )
            }
        }

        assertThat(topOf("Trending")).isGreaterThan(topOf("Favourites"))
        assertThat(topOf("Trending")).isLessThan(topOf("Recommended for you"))
        captureScreen("shows_trending_loading")
    }

    @Test
    fun `Trending is on its way only while a saved list says there'll be a row and its titles haven't come`() {
        val expected = ExpectedRows(continueWatching = false, favourites = false, trending = true)
        val of = { rows: ExpectedRows, trending: List<Movie>? ->
            ForYouLoading.NONE.holdingTrending(rows, trending).trending
        }

        assertThat(of(expected, null)).isTrue()
        assertThat(of(expected, emptyList())).isFalse()
        assertThat(of(expected.copy(trending = false), null)).isFalse()
    }

    @Test
    fun `Shows shows Trending between Favourites and Recommended`() {
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = emptyList(),
                    favourites = listOf(series(1, "Severance")),
                    recommended = listOf(series(2, "Slow Horses")),
                    recentlyAdded = emptyList(),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                    trending = listOf(series(3, "Shogun"), series(4, "The Bear")),
                )
            }
        }

        compose.onNodeWithText("Shogun").assertExists()
        assertThat(topOf("Trending")).isGreaterThan(topOf("Favourites"))
        assertThat(topOf("Trending")).isLessThan(topOf("Recommended for you"))
        captureScreen("shows_trending")
    }

    private companion object {
        /** Every row in but Trending, whose saved list says it'll have one. */
        val LOADING_TRENDING = ForYouLoading.NONE.copy(trending = true)
    }
}
