/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.repo.GenreGroup
import app.opentv.data.repo.MediaKey
import app.opentv.ui.ResumeItem
import app.opentv.ui.ExpectedRows
import app.opentv.ui.SeasonEpisode
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.vod.ForYouLoading
import app.opentv.ui.vod.MovieShelves
import app.opentv.ui.vod.SeriesShelves
import app.opentv.ui.vod.rememberHeldRow
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Plain Application: OpenTvApp schedules WorkManager on start, which lone composables don't need.
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VodShelvesTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val resume = listOf(
        ResumeItem(
            MediaKey.Movie(9),
            "Collateral",
            posterUrl = null,
            progress = 0.4f,
            titleKey = "movie:1:9",
        ),
    )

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
    fun `Movies shows Favourite movies in a row under Continue Watching`() {
        compose.setTvContent {
            ScreenFrame {
                MovieShelves(
                    resume = resume,
                    favourites = listOf(movie(1, "Heat")),
                    recommended = emptyList(),
                    recentlyAdded = listOf(movie(2, "Ronin")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenMovie = {},
                )
            }
        }

        compose.onNodeWithText("Heat").assertExists()
        assertThat(topOf("Favourites")).isGreaterThan(topOf("Continue watching"))
        assertThat(topOf("Favourites")).isLessThan(topOf("Recently added"))
        captureScreen("movies_favourites")
    }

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
            ForYouLoading.of(rows, emptyList<Any>(), emptyList<Any>(), emptyList<Any>(), emptyList(), trending).trending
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

    @Test
    fun `Movies has no Favourites row when the Profile has none`() {
        compose.setTvContent {
            ScreenFrame {
                MovieShelves(
                    resume = resume,
                    favourites = emptyList(),
                    recommended = emptyList(),
                    recentlyAdded = listOf(movie(2, "Ronin")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenMovie = {},
                )
            }
        }

        compose.onNodeWithText("Favourites").assertDoesNotExist()
    }

    @Test
    fun `Shows shows Favourite series in a row under Continue Watching`() {
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = resume,
                    favourites = listOf(series(1, "Severance")),
                    recommended = emptyList(),
                    recentlyAdded = listOf(series(2, "Slow Horses")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }

        compose.onNodeWithText("Severance").assertExists()
        assertThat(topOf("Favourites")).isGreaterThan(topOf("Continue watching"))
        assertThat(topOf("Favourites")).isLessThan(topOf("Recently added"))
        captureScreen("shows_favourites")
    }

    /** [show]'s Continue Watching card at its episode [id]. */
    private fun episodeCard(id: Long, show: String, episode: Int) = ResumeItem(
        MediaKey.Episode(id),
        show,
        posterUrl = null,
        progress = 0.4f,
        episode = SeasonEpisode(1, episode),
        titleKey = "series:1:$show",
    )

    // A position synced from another device moves the card on while the viewer is elsewhere on Shows.
    @Test
    fun `back into Shows' Continue Watching, the show last highlighted keeps the highlight once its card moves on`() {
        var resume by mutableStateOf(
            listOf(episodeCard(11, "Dark", 2), episodeCard(21, "Ozark", 5), episodeCard(43, "Pachinko", 3)),
        )
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = resume,
                    favourites = listOf(series(1, "Severance")),
                    recommended = emptyList(),
                    recentlyAdded = emptyList(),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }
        compose.onNode(hasText("Pachinko") and hasClickAction()).requestFocus()
        compose.onNodeWithText("Severance").requestFocus()

        resume = listOf(episodeCard(11, "Dark", 2), episodeCard(21, "Ozark", 5), episodeCard(44, "Pachinko", 4))
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()

        compose.onNode(hasText("Pachinko") and hasClickAction()).assertIsFocused()
    }

    @Test
    fun `Shows has no Favourites row when the Profile has none`() {
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = resume,
                    favourites = emptyList(),
                    recommended = emptyList(),
                    recentlyAdded = listOf(series(2, "Slow Horses")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }

        compose.onNodeWithText("Favourites").assertDoesNotExist()
    }

    @Test
    fun `Shows recommends series below Continue Watching and Favourites`() {
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = resume,
                    favourites = listOf(series(1, "Severance")),
                    recommended = listOf(series(3, "Ozark")),
                    recentlyAdded = emptyList(),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }

        assertThat(topOf("Favourites")).isGreaterThan(topOf("Continue watching"))
        assertThat(topOf("Recommended for you")).isGreaterThan(topOf("Favourites"))
    }

    // No Favourites: with them, Recently added is below the fold and never laid out.
    @Test
    fun `Shows recommends series above Recently added`() {
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = resume,
                    favourites = emptyList(),
                    recommended = listOf(series(3, "Ozark")),
                    recentlyAdded = listOf(series(2, "Slow Horses")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }

        assertThat(topOf("Recommended for you")).isLessThan(topOf("Recently added"))
        compose.onNodeWithText("Ozark").requestFocus()
        compose.waitForIdle()
        captureScreen("shows_recommended")
    }

    @Test
    fun `Shows has no Recommended row when there is nothing to recommend`() {
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = resume,
                    favourites = emptyList(),
                    recommended = emptyList(),
                    recentlyAdded = listOf(series(2, "Slow Horses")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }

        compose.onNodeWithText("Recommended for you").assertDoesNotExist()
    }

    @Test
    fun `pressing select on a recommended series opens it`() {
        var opened: Series? = null
        val ozark = series(3, "Ozark")
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = emptyList(),
                    favourites = emptyList(),
                    recommended = listOf(ozark),
                    recentlyAdded = emptyList(),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = { opened = it },
                )
            }
        }

        compose.onNodeWithText("Ozark").requestFocus()
        compose.onNodeWithText("Ozark").performKeyInput { pressKey(Key.DirectionCenter) }

        assertThat(opened).isEqualTo(ozark)
    }

    @Test
    fun `a recommended series the viewer is on stays under the highlight until they leave the row`() {
        var recommended by mutableStateOf(listOf(series(3, "Ozark"), series(4, "Dark")))
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = emptyList(),
                    favourites = emptyList(),
                    recommended = recommended,
                    recentlyAdded = listOf(series(2, "Slow Horses")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }
        compose.onNodeWithText("Ozark").requestFocus()

        recommended = listOf(series(4, "Dark"))
        compose.waitForIdle()

        compose.onNodeWithText("Ozark").assertIsFocused()

        compose.onNodeWithText("Slow Horses").requestFocus()
        compose.waitForIdle()
        // Back up, since the row below goes to the top and takes Recommended off the screen.
        backUpToRecommended("Slow Horses")

        compose.onNodeWithText("Ozark").assertDoesNotExist()
        compose.onNodeWithText("Dark").assertExists()
    }

    @Test
    fun `the highlight moving onto or off a held row doesn't recompose the shelves around it`() {
        val titles = listOf("Ozark")
        var compositions = 0
        compose.setTvContent {
            val held = rememberHeldRow(titles)
            compositions++
            Column {
                Box(held.modifier) { Box(Modifier.size(10.dp).focusable().testTag("held")) }
                Box(Modifier.size(10.dp).focusable().testTag("elsewhere"))
            }
        }
        compose.waitForIdle()
        val before = compositions

        compose.onNodeWithTag("held").requestFocus()
        compose.waitForIdle()
        compose.onNodeWithTag("elsewhere").requestFocus()
        compose.waitForIdle()

        assertThat(compositions).isEqualTo(before)
    }

    private fun backUpToRecommended(from: String) {
        compose.onNodeWithText(from).performKeyInput { pressKey(Key.DirectionUp) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }

    @Test
    fun `a Recommended row left with nothing stays until the viewer leaves it`() {
        var recommended by mutableStateOf(listOf(series(3, "Ozark")))
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = emptyList(),
                    favourites = emptyList(),
                    recommended = recommended,
                    recentlyAdded = listOf(series(2, "Slow Horses")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }
        compose.onNodeWithText("Ozark").requestFocus()

        recommended = emptyList()
        compose.waitForIdle()

        compose.onNodeWithText("Ozark").assertIsFocused()

        compose.onNodeWithText("Slow Horses").requestFocus()
        compose.waitForIdle()

        compose.onNodeWithText("Recommended for you").assertDoesNotExist()
    }

    @Test
    fun `a Recommended row without the highlight changes straight away`() {
        var recommended by mutableStateOf(listOf(series(3, "Ozark")))
        compose.setTvContent {
            ScreenFrame {
                SeriesShelves(
                    resume = emptyList(),
                    favourites = emptyList(),
                    recommended = recommended,
                    recentlyAdded = listOf(series(2, "Slow Horses")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenSeries = {},
                )
            }
        }
        compose.onNodeWithText("Slow Horses").requestFocus()

        recommended = listOf(series(4, "Dark"))
        compose.waitForIdle()
        backUpToRecommended("Slow Horses")

        compose.onNodeWithText("Ozark").assertDoesNotExist()
        compose.onNodeWithText("Dark").assertExists()
    }

    @Test
    fun `a recommended movie the viewer is on stays under the highlight until they leave the row`() {
        var recommended by mutableStateOf(listOf(movie(3, "Heat"), movie(4, "Ronin")))
        compose.setTvContent {
            ScreenFrame {
                MovieShelves(
                    resume = emptyList(),
                    favourites = emptyList(),
                    recommended = recommended,
                    recentlyAdded = listOf(movie(2, "Collateral")),
                    genreRows = emptyList(),
                    onResume = {},
                    onOpenMovie = {},
                )
            }
        }
        compose.onNodeWithText("Heat").requestFocus()

        recommended = listOf(movie(4, "Ronin"))
        compose.waitForIdle()

        compose.onNodeWithText("Heat").assertIsFocused()

        compose.onNodeWithText("Collateral").requestFocus()
        compose.waitForIdle()

        compose.onNodeWithText("Heat").assertDoesNotExist()
    }

    @Test
    fun `Down past Recommended's placeholder leaves nothing above the row showing, even once it lands`() {
        var recommended by mutableStateOf(emptyList<Movie>())
        var recommending by mutableStateOf(true)
        compose.setTvContent {
            ScreenFrame {
                MovieShelves(
                    resume = emptyList(),
                    favourites = listOf(movie(1, "Heat"), movie(2, "Ronin")),
                    recommended = recommended,
                    recentlyAdded = listOf(movie(3, "Alien"), movie(4, "Brazil")),
                    genreRows = listOf(GenreGroup("Comedy", listOf(movie(5, "Airplane")))),
                    onResume = {},
                    onOpenMovie = {},
                    recommending = recommending,
                )
            }
        }
        compose.onNodeWithText("Heat").requestFocus()
        compose.onNodeWithText("Heat").performKeyInput { pressKey(Key.DirectionDown) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertNothingAbove("Recently added")

        recommended = listOf(movie(6, "Casino"), movie(7, "Fargo"))
        recommending = false
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()

        compose.onNodeWithText("Alien").assertIsFocused()
        assertNothingAbove("Recently added")
    }

    @Test
    fun `with no Favourites, the row under Recommended's placeholder stays at the top once it lands`() {
        var recommended by mutableStateOf(emptyList<Movie>())
        var recommending by mutableStateOf(true)
        compose.setTvContent {
            ScreenFrame {
                MovieShelves(
                    resume = emptyList(),
                    favourites = emptyList(),
                    recommended = recommended,
                    recentlyAdded = listOf(movie(3, "Alien"), movie(4, "Brazil")),
                    genreRows = listOf(GenreGroup("Comedy", listOf(movie(5, "Airplane")))),
                    onResume = {},
                    onOpenMovie = {},
                    recommending = recommending,
                )
            }
        }
        compose.onNodeWithText("Alien").requestFocus()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertNothingAbove("Recently added")

        recommended = listOf(movie(6, "Casino"), movie(7, "Fargo"))
        recommending = false
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()

        compose.onNodeWithText("Alien").assertIsFocused()
        assertNothingAbove("Recently added")
    }

    @Test
    fun `Down to the last row brings it to the top, even when it started off the screen`() {
        compose.setTvContent {
            ScreenFrame {
                MovieShelves(
                    resume = emptyList(),
                    favourites = listOf(movie(1, "Heat")),
                    recommended = listOf(movie(2, "Ronin")),
                    recentlyAdded = listOf(movie(3, "Alien")),
                    genreRows = listOf(GenreGroup("Comedy", listOf(movie(5, "Airplane")))),
                    onResume = {},
                    onOpenMovie = {},
                )
            }
        }
        compose.onNodeWithText("Heat").requestFocus()
        repeat(3) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
        }

        compose.onNodeWithText("Airplane").assertIsFocused()
        assertNothingAbove("Comedy")
    }

    private fun assertNothingAbove(row: String) {
        val rowTop = compose.onNodeWithText(row).fetchSemanticsNode().boundsInRoot.top
        val above = compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()
            .map { it.boundsInRoot }
            .filter { it.height > 0f && it.top < rowTop }
        assertThat(above).isEmpty()
    }

    private val threeShows = listOf(series(1, "Severance"), series(5, "Andor"), series(6, "Slow Horses"))

    private fun setShows(
        resume: () -> List<ResumeItem> = { emptyList() },
        recommending: Boolean = false,
        favourites: () -> List<Series>,
    ) = compose.setTvContent {
        ScreenFrame {
            SeriesShelves(
                resume = resume(),
                favourites = favourites(),
                recommended = emptyList(),
                recentlyAdded = listOf(series(7, "Dark"), series(8, "Lost")),
                genreRows = emptyList(),
                onResume = {},
                onOpenSeries = {},
                recommending = recommending,
            )
        }
    }

    @Test
    fun `removing the highlighted last Favourite on For you highlights the row's new last card`() {
        var favourites by mutableStateOf(threeShows)
        setShows { favourites }
        compose.onNodeWithText("Slow Horses").requestFocus()

        favourites = threeShows.dropLast(1)

        compose.onNodeWithText("Andor").assertIsFocused()
        captureScreen("shows_for_you_card_removed")
    }

    @Test
    fun `removing a highlighted Favourite from the middle on For you highlights the one taking its place`() {
        var favourites by mutableStateOf(threeShows)
        setShows { favourites }
        compose.onNodeWithText("Andor").requestFocus()

        favourites = threeShows.filterNot { it.name == "Andor" }

        compose.onNodeWithText("Slow Horses").assertIsFocused()
    }

    @Test
    fun `removing the only Favourite on For you highlights the row now in its place`() {
        var favourites by mutableStateOf(listOf(series(1, "Severance")))
        setShows(resume = { resume }) { favourites }
        compose.onNodeWithText("Severance").requestFocus()

        favourites = emptyList()

        compose.onNode(isFocused()).assert(hasText("Dark") or hasText("Lost"))
    }

    @Test
    fun `removing the only Favourite while Recommended is still being worked out highlights the row under it`() {
        var favourites by mutableStateOf(listOf(series(1, "Severance")))
        setShows(resume = { resume }, recommending = true) { favourites }
        compose.onNodeWithText("Severance").requestFocus()

        favourites = emptyList()

        compose.onNodeWithText("Dark").assertIsFocused()
    }

    @Test
    fun `a card leaving a row the viewer isn't on leaves the Highlight where it is`() {
        var favourites by mutableStateOf(threeShows)
        setShows { favourites }
        compose.onNodeWithText("Lost").requestFocus()

        favourites = threeShows.filterNot { it.name == "Andor" }

        compose.onNodeWithText("Lost").assertIsFocused()
    }

    @Test
    fun `removing the highlighted Continue Watching card on For you highlights the one taking its place`() {
        val three = listOf("Collateral", "Insomnia", "Memento").mapIndexed { i, title ->
            ResumeItem(
                MediaKey.Movie(i + 20L),
                title,
                posterUrl = null,
                progress = 0.4f,
                titleKey = "movie:1:${i + 20}",
            )
        }
        var resume by mutableStateOf(three)
        setShows(resume = { resume }) { emptyList() }
        compose.onNodeWithText("Insomnia").requestFocus()

        resume = three.filterNot { it.title == "Insomnia" }

        compose.onNodeWithText("Memento").assertIsFocused()
    }

    private companion object {
        /** Every row in but Trending, whose saved list says it'll have one. */
        val LOADING_TRENDING = ForYouLoading.NONE.copy(trending = true)
    }
}
