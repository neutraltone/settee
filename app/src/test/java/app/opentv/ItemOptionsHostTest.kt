/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.StreamKind
import app.opentv.data.repo.ContinueWatchingCard
import app.opentv.data.repo.MediaKey
import app.opentv.ui.ResumeItem
import app.opentv.ui.options.ItemOptionsHost
import app.opentv.ui.options.OptionsDestination
import app.opentv.ui.options.OptionsNavigator
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The options panel over a Continue Watching card, with its real view model and database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ItemOptionsHostTest {

    private val compose = createComposeRule()

    @get:Rule
    val testGraph = TestGraph(compose)

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val graph = testGraph.graph
    private val events = mutableListOf<Any>()

    private val movie = Movie(
        id = 41,
        sourceId = 1,
        streamId = "41",
        name = "Heat",
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mp4",
        streamUrl = "",
    )
    private val series = Series(
        id = 42,
        sourceId = 1,
        seriesId = "s",
        name = "The Show",
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        backdropUrl = null,
    )
    private val episode = testEpisode(1, 1)

    private val movieCard = ResumeItem(
        MediaKey.Movie(movie.id),
        movie.name,
        posterUrl = null,
        progress = 0.5f,
        card = ContinueWatchingCard.Movie(movie.id, 0.5f),
        titleKey = "movie:${movie.id}",
    )
    private val upNextCard = ResumeItem(
        MediaKey.Episode(episode.id),
        series.name,
        posterUrl = null,
        progress = null,
        card = ContinueWatchingCard.Series(episode, progress = null),
        titleKey = "series:${series.id}",
    )

    @Before
    fun catalogue(): Unit = runBlocking {
        graph.database.sources().insert(
            Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"),
        )
        graph.database.movies().upsertAll(listOf(movie))
        graph.database.series().upsertAll(listOf(series))
        graph.database.episodes().upsertAll(listOf(episode))
        graph.viewerLibrary.recordProgress("movie:${movie.id}", positionMillis = 600_000, durationMillis = 1_200_000)
    }

    /** The screens whose cards opened a panel, as the navigator was told them. */
    private val screensAsked = mutableListOf<LifecycleOwner>()

    /** The screen [openOptionsOn]'s card is on, apart from the host's own. */
    private val cardScreen = TestLifecycle()

    private fun openOptionsOn(card: ResumeItem) {
        compose.setTvContent {
            val navigator = OptionsNavigator { screen ->
                screensAsked += screen
                val go: (OptionsDestination) -> Unit = { events += it }
                go
            }
            ItemOptionsHost(navigator = navigator) {
                CompositionLocalProvider(LocalLifecycleOwner provides cardScreen) {
                    ContinueWatching(
                        listOf(card),
                        onResume = { events += "resume" },
                        onLeave = {
                            { go ->
                                events += "before leaving"
                                go()
                            }
                        },
                    )
                }
            }
        }
        waitFor(card.title).requestFocus().performKeyInput { pressKey(Key.Menu) }
    }

    private fun waitFor(text: String): SemanticsNodeInteraction {
        compose.onAllNodes(hasText(text)).onFirst().assertExists()
        return compose.onNodeWithText(text)
    }

    /** Whether [movie] is a Favourite once the panel's write has settled. */
    private fun becameFavourite(movie: Movie): Boolean {
        compose.waitForIdle()
        return runBlocking { graph.viewerLibrary.favourites.contains(StreamKind.MOVIE, movie.sourceId, movie.streamId) }
    }

    @Test
    fun `Play from start comes first on a card In Progress, and opens the player from the start`() {
        openOptionsOn(movieCard)

        waitFor("Play from start").assertIsFocused()
        waitFor("Show info").assertExists()
        captureScreen("options_panel_continue_watching")
        waitFor("Play from start").performClick()

        assertThat(events)
            .containsExactly("before leaving", OptionsDestination.PlayFromStart(MediaKey.Movie(movie.id)))
            .inOrder()
    }

    @Test
    fun `an option that leaves goes from the card's own screen`() {
        openOptionsOn(movieCard)

        waitFor("Show info").performClick()

        assertThat(screensAsked).containsExactly(cardScreen)
    }

    @Test
    fun `Show info on a movie's card opens the movie's page`() {
        openOptionsOn(movieCard)

        waitFor("Show info").performClick()

        assertThat(events).containsExactly("before leaving", OptionsDestination.MoviePage(movie.id)).inOrder()
    }

    @Test
    fun `Show info on a series' card opens the series' page, not the episode's player`() {
        openOptionsOn(upNextCard)

        waitFor("Show info").performClick()

        assertThat(events).containsExactly("before leaving", OptionsDestination.SeriesPage(series.id)).inOrder()
    }

    @Test
    fun `an Up Next never played has nothing to play from the start, so Show info comes first`() {
        openOptionsOn(upNextCard)

        waitFor("Show info").assertIsFocused()
        compose.onNodeWithText("Play from start").assertDoesNotExist()
    }

    @Test
    fun `a card whose title has left the catalogue offers neither action`() {
        val gone = 999L
        runBlocking { graph.viewerLibrary.recordProgress("movie:$gone", 600_000, 1_200_000) }

        openOptionsOn(
            ResumeItem(
                MediaKey.Movie(gone),
                "Gone",
                posterUrl = null,
                progress = 0.5f,
                card = ContinueWatchingCard.Movie(gone, 0.5f),
                titleKey = "movie:$gone",
            ),
        )

        waitFor("Mark watched").assertExists()
        compose.onNodeWithText("Show info").assertDoesNotExist()
        compose.onNodeWithText("Play from start").assertDoesNotExist()
    }

    @Test
    fun `a card from the Home saved last time offers its film's options, before Home's fresh rows come`() {
        // As read back after a cold start: no card from the Profile's watching, only the key (#595).
        openOptionsOn(movieCard.copy(card = null))

        waitFor("Show info").assertExists()
        waitFor("Add to Favourites").performClick()

        assertThat(becameFavourite(movie)).isTrue()
    }

    @Test
    fun `a show's card from the Home saved last time opens the show's page`() {
        openOptionsOn(upNextCard.copy(card = null))

        waitFor("Show info").performClick()

        assertThat(events).containsExactly("before leaving", OptionsDestination.SeriesPage(series.id)).inOrder()
    }

    @Test
    fun `the panel's other options stay on the screen`() {
        openOptionsOn(movieCard)

        waitFor("Add to Favourites").performClick()

        assertThat(becameFavourite(movie)).isTrue()
        assertThat(events).isEmpty()
    }
}
