/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.model.Channel
import app.opentv.data.model.GuideProgramme
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.repo.LineupChannel
import app.opentv.ui.ChannelsViewModel
import app.opentv.ui.SearchAnswer
import app.opentv.ui.channels.SearchContent
import app.opentv.ui.options.LeaveScreen
import app.opentv.ui.options.LocalConfirmLive
import app.opentv.ui.options.LocalOpenOptions
import app.opentv.ui.options.OptionsSubject
import com.google.common.truth.Truth.assertThat
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Plain Application: OpenTvApp schedules WorkManager on start, which a lone composable doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class SearchContentTest {

    private val compose = createComposeRule()

    // The viewer's zone, fixed so the times on screen don't depend on the machine running the test.
    @get:Rule
    val testGraph = TestGraph(compose, zone = MutableStateFlow(ZoneId.of("Europe/London")))

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val query = TextFieldState()
    private lateinit var view: View
    private var recentSearches by mutableStateOf<List<String>?>(emptyList())
    private var liveChannels by mutableStateOf(emptyList<ChannelsViewModel.Row>())
    private var liveMovies by mutableStateOf(emptyList<Movie>())
    private val opened = mutableListOf<String>()
    private val optionsOpenedOn = mutableListOf<OptionsSubject>()
    private var leaveThroughOptions: LeaveScreen? = null
    private var cleared = false

    // Set, each search's answer, tagged with the words it answers; unset, each answers whatever is typed, at once.
    private var channelAnswer by mutableStateOf<SearchAnswer<ChannelsViewModel.Row>?>(null)
    private var movieAnswer by mutableStateOf<SearchAnswer<Movie>?>(null)
    private var seriesAnswer by mutableStateOf<SearchAnswer<Series>?>(null)

    /** While true, something covers Search, as a title page or the player does: it's disposed, its saved state kept. */
    private var covered by mutableStateOf(false)

    /** What asks before a channel plays; by default nothing asks. */
    private var confirmLive: (start: () -> Unit) -> Unit = { start -> start() }

    private fun show(
        channels: List<ChannelsViewModel.Row> = emptyList(),
        movies: List<Movie> = emptyList(),
        series: List<Series> = emptyList(),
    ) {
        compose.setTvContent {
            view = LocalView.current
            // As a NavHost keeps a destination's saved state while another covers it.
            val saved = rememberSaveableStateHolder()
            CompositionLocalProvider(
                LocalOpenOptions provides { subject, leave, _ ->
                    optionsOpenedOn += subject
                    leaveThroughOptions = leave
                },
                LocalConfirmLive provides confirmLive,
            ) {
                if (!covered) {
                    saved.SaveableStateProvider("search") {
                        val typed = query.text.trim().toString()
                        SearchContent(
                            query = query,
                            channelResults = channelAnswer ?: SearchAnswer(typed, channels + liveChannels),
                            movieResults = movieAnswer ?: SearchAnswer(typed, movies + liveMovies),
                            seriesResults = seriesAnswer ?: SearchAnswer(typed, series),
                            onPlayChannel = {},
                            onPlayMovie = {},
                            onOpenSeries = {},
                            onBack = {},
                            recentSearches = recentSearches,
                            onResultOpened = { opened += it },
                            onClearRecentSearches = { cleared = true },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private val device = DeviceKeyboard(compose) { view }

    /** Covers Search and uncovers it, as opening a result and pressing Back does, doing [whileCovered] meanwhile. */
    private fun comeBack(whileCovered: () -> Unit = {}) {
        covered = true
        compose.waitForIdle()
        whileCovered()
        covered = false
        compose.waitForIdle()
    }

    private fun resultRow(name: String) = compose.onNode(hasText(name) and hasClickAction())

    @Test
    fun `search opens with the highlight in the search box`() {
        show()

        assertThat(device.highlighted()).isTrue()
        captureScreen("search_empty")
    }

    @Test
    fun `what the device keyboard types becomes the search`() {
        show()

        device.type("bbc")

        assertThat(query.text.toString()).isEqualTo("bbc")
    }

    // The bug on a Fire TV: the box showed the Recent Search but the keyboard's own input stayed
    // empty, and later showed text the box no longer had.
    @Test
    fun `the keyboard reads the text a chosen Recent Search puts in the box`() {
        recentSearches = listOf("bbc")
        show()

        compose.onNodeWithText("bbc").requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }

        assertThat(device.textShownBy()).isEqualTo("bbc")
    }

    @Test
    fun `the keyboard sees the box emptied when the search is cleared`() {
        show()
        device.type("bbc")

        query.clearText()

        assertThat(device.textShownBy()).isEmpty()
    }

    @Test
    fun `a channel's programme time follows the device's 12-hour clock`() {
        Settings.System.putString(
            ApplicationProvider.getApplicationContext<Application>().contentResolver,
            Settings.System.TIME_12_24,
            "12",
        )
        // 8pm in London on Saturday 4 July 2026.
        val london = ZoneId.of("Europe/London")
        val start = LocalDateTime.parse("2026-07-04T20:00").atZone(london).toInstant().toEpochMilli()
        val bbc = channelRow("BBC One")
        query.setTextAndPlaceCursorAtEnd("bbc")

        show(channels = listOf(bbc.copy(now = GuideProgramme("bbc", start, start + HOUR_MILLIS, "Late Film"))))

        compose.onNodeWithText("8:00 PM  Late Film").assertIsDisplayed()
    }

    @Test
    fun `Down from the search box moves the highlight to the first result`() {
        query.setTextAndPlaceCursorAtEnd("bbc")
        show(channels = listOf(channelRow("BBC One"), channelRow("BBC Two")))

        device.remote(KeyEvent.KEYCODE_DPAD_DOWN)

        compose.onNodeWithText("BBC One").assertIsFocused()
        captureScreen("search_results")
    }

    @Test
    fun `the keyboard opens when the box is chosen, not when the highlight arrives`() {
        show()
        assertThat(device.showing).isFalse()

        device.remote(KeyEvent.KEYCODE_DPAD_CENTER)

        assertThat(device.showing).isTrue()
        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `OK from a remote that sends Enter opens the keyboard too`() {
        show()

        device.remote(KeyEvent.KEYCODE_ENTER)

        assertThat(device.showing).isTrue()
    }

    @Test
    fun `OK opens the keyboard again after Back closed it`() {
        show()
        device.remote(KeyEvent.KEYCODE_DPAD_CENTER)
        device.close()
        assertThat(device.showing).isFalse()

        device.remote(KeyEvent.KEYCODE_DPAD_CENTER)

        assertThat(device.showing).isTrue()
    }

    @Test
    fun `coming back to the box after using the keyboard leaves it shut`() {
        query.setTextAndPlaceCursorAtEnd("bbc")
        show(channels = listOf(channelRow("BBC One")))
        device.remote(KeyEvent.KEYCODE_DPAD_CENTER)
        device.pressAction()
        compose.onNodeWithText("BBC One").assertIsFocused()

        device.remote(KeyEvent.KEYCODE_DPAD_UP)

        assertThat(device.highlighted()).isTrue()
        assertThat(device.showing).isFalse()
    }

    @Test
    fun `the keyboard's action key is Search`() {
        show()

        val (info, _) = device.connection()

        assertThat(info.imeOptions and EditorInfo.IME_MASK_ACTION).isEqualTo(EditorInfo.IME_ACTION_SEARCH)
    }

    @Test
    fun `the keyboard's Search key closes it and highlights the first result`() {
        query.setTextAndPlaceCursorAtEnd("bbc")
        show(channels = listOf(channelRow("BBC One"), channelRow("BBC Two")))
        device.remote(KeyEvent.KEYCODE_DPAD_CENTER)

        device.pressAction()

        assertThat(device.showing).isFalse()
        compose.onNodeWithText("BBC One").assertIsFocused()
    }

    @Test
    fun `an empty box shows the Recent Searches`() {
        recentSearches = listOf("bbc", "news")
        show()

        compose.onNodeWithText("bbc").assertIsDisplayed()
        compose.onNodeWithText("news").assertIsDisplayed()
        compose.onNodeWithText(CLEAR).assertIsDisplayed()
        assertThat(device.highlighted()).isTrue()
        captureScreen("search_recent")

        device.remote(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText("bbc").assertIsFocused()
        captureScreen("search_recent_highlighted")
    }

    @Test
    fun `with no Recent Searches the hint shows and there is nothing to clear`() {
        show()

        compose.onNodeWithText(CLEAR).assertDoesNotExist()
        compose.onNodeWithText(HINT).assertIsDisplayed()
    }

    @Test
    fun `nothing shows until the Recent Searches have loaded`() {
        recentSearches = null
        show()

        compose.onNodeWithText(HINT).assertDoesNotExist()
        compose.onNodeWithText(CLEAR).assertDoesNotExist()

        recentSearches = listOf("bbc")

        compose.onNodeWithText("bbc").assertIsDisplayed()
    }

    @Test
    fun `typing hides the Recent Searches`() {
        recentSearches = listOf("bbc")
        show()

        device.type("n")

        compose.onNodeWithText("bbc").assertDoesNotExist()
    }

    @Test
    fun `choosing a Recent Search runs it and the highlight moves to its first result`() {
        recentSearches = listOf("bbc", "news")
        answerAll("")
        show()
        compose.onNodeWithText("bbc").requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }

        compose.waitForIdle()
        assertThat(query.text.toString()).isEqualTo("bbc")
        assertThat(device.highlighted()).isTrue()
        assertThat(opened).isEmpty()
        assertThat(device.showing).isFalse()

        channelAnswer = SearchAnswer("bbc", listOf(channelRow("BBC One")))

        waitForResultsToSettle()
        compose.onNodeWithText("BBC One").assertIsFocused()
    }

    @Test
    fun `the highlight stays in the box if the viewer opens the keyboard while results load`() {
        recentSearches = listOf("bbc")
        answerAll("")
        show()
        compose.onNodeWithText("bbc").requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        device.remote(KeyEvent.KEYCODE_DPAD_CENTER)

        channelAnswer = SearchAnswer("bbc", listOf(channelRow("BBC One")))

        waitForResultsToSettle()
        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `the highlight stays where the viewer moved it while results load`() {
        recentSearches = listOf("bbc")
        answerAll("")
        show()
        compose.onNodeWithText("bbc").requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        compose.onNodeWithText("Done").requestFocus()

        channelAnswer = SearchAnswer("bbc", listOf(channelRow("BBC One")))

        waitForResultsToSettle()
        compose.onNodeWithText("Done").assertIsFocused()
    }

    @Test
    fun `results arriving a section at a time still highlight the first`() {
        recentSearches = listOf("bbc")
        answerAll("")
        show()
        compose.onNodeWithText("bbc").requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        movieAnswer = SearchAnswer("bbc", listOf(movie("Film")))
        seriesAnswer = SearchAnswer("bbc", emptyList())
        advanceFramesBy(50)
        channelAnswer = SearchAnswer("bbc", listOf(channelRow("BBC One")))
        advanceFramesBy(500)
        compose.mainClock.autoAdvance = true

        compose.waitForIdle()
        compose.onNodeWithText("BBC One").assertIsFocused()
    }

    @Test
    fun `a Recent Search with no results leaves the highlight in the box`() {
        recentSearches = listOf("gone")
        show()
        compose.onNodeWithText("gone").requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }

        compose.waitForIdle()
        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `typing alone saves nothing, and opening a result saves what was typed`() {
        show(channels = listOf(channelRow("BBC One")))
        device.type("bbc")
        compose.waitForIdle()
        assertThat(opened).isEmpty()

        compose.onNodeWithText("BBC One").performClick()

        assertThat(opened).containsExactly("bbc")
    }

    @Test
    fun `opening a movie or a series result saves the search too`() {
        query.setTextAndPlaceCursorAtEnd("bbc")
        show(
            movies = listOf(movie("Film")),
            series = listOf(series("Show")),
        )

        compose.onNodeWithText("Film").performClick()
        compose.onNodeWithText("Show").performClick()

        assertThat(opened).containsExactly("bbc", "bbc")
    }

    @Test
    fun `Menu on a movie result opens its options`() {
        query.setTextAndPlaceCursorAtEnd("film")
        val film = movie("Film")
        show(movies = listOf(film))

        compose.onNodeWithText("Film").requestFocus().performKeyInput { pressKey(Key.Menu) }

        assertThat(optionsOpenedOn).containsExactly(OptionsSubject.OfMovie(film))
        captureScreen("search_results_movie")
    }

    @Test
    fun `holding Select on a series result opens its options without opening it`() {
        query.setTextAndPlaceCursorAtEnd("show")
        val show = series("Show")
        show(series = listOf(show))

        compose.onNodeWithText("Show").requestFocus().performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(1_000)
            keyUp(Key.DirectionCenter)
        }

        assertThat(optionsOpenedOn).containsExactly(OptionsSubject.OfSeries(show))
        assertThat(opened).isEmpty()
    }

    @Test
    fun `leaving through a result's options saves the search, as opening the result does`() {
        query.setTextAndPlaceCursorAtEnd("film")
        show(movies = listOf(movie("Film")))
        compose.onNodeWithText("Film").requestFocus().performKeyInput { pressKey(Key.Menu) }
        var left = false

        leaveThroughOptions!! { left = true }

        assertThat(opened).containsExactly("film")
        assertThat(left).isTrue()
    }

    // The return itself, for each kind of result, is in RecentSearchesScreenTest's NavHost (#431).
    @Test
    fun `back to Search after the opened result has gone, the highlight is in the box`() {
        query.setTextAndPlaceCursorAtEnd("film")
        liveMovies = listOf(movie("Film", id = 1), movie("Second Film", id = 2))
        show()
        resultRow("Second Film").performClick()

        comeBack { liveMovies = listOf(movie("Film", id = 1)) }

        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `back to Search, a result now out of sight is scrolled to and highlighted`() {
        query.setTextAndPlaceCursorAtEnd("film")
        liveMovies = (1..30L).map { movie("Film $it", id = it) }
        show()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Film 25"))
        resultRow("Film 25").performClick()

        // Channels arriving above push the film down past where the list was left.
        comeBack { liveChannels = (1..30).map { channelRow("Channel $it") } }

        resultRow("Film 25").assertIsFocused().assertIsDisplayed()
        assertThat(device.highlighted()).isFalse()
    }

    @Test
    fun `the result Search came back to doesn't take the highlight again when the search is retyped`() {
        query.setTextAndPlaceCursorAtEnd("film")
        liveMovies = listOf(movie("Film", id = 1))
        show()
        resultRow("Film").performClick()
        comeBack()
        resultRow("Film").assertIsFocused()
        device.remote(KeyEvent.KEYCODE_DPAD_UP)
        assertThat(device.highlighted()).isTrue()

        // Down to one letter the results give way to a hint, and come back as the rest is typed.
        query.setTextAndPlaceCursorAtEnd("f")
        compose.waitForIdle()
        query.setTextAndPlaceCursorAtEnd("film")
        compose.waitForIdle()

        resultRow("Film").assertExists()
        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `a channel whose play is cancelled isn't returned to`() {
        query.setTextAndPlaceCursorAtEnd("bbc")
        var asked = false
        // The viewer keeps the recording: the channel never starts.
        confirmLive = { asked = true }
        show(channels = listOf(channelRow("BBC One"), channelRow("BBC Two")))
        resultRow("BBC Two").performClick()
        assertThat(asked).isTrue()

        comeBack()

        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `a channel whose play is confirmed is returned to`() {
        query.setTextAndPlaceCursorAtEnd("bbc")
        var confirm: (() -> Unit)? = null
        confirmLive = { start -> confirm = start }
        show(channels = listOf(channelRow("BBC One"), channelRow("BBC Two")))
        resultRow("BBC Two").performClick()
        confirm!!()

        comeBack()

        resultRow("BBC Two").assertIsFocused()
        assertThat(device.highlighted()).isFalse()
    }

    @Test
    fun `back to Search after leaving through a result's options, the highlight is on that result`() {
        query.setTextAndPlaceCursorAtEnd("film")
        liveMovies = listOf(movie("Film", id = 1), movie("Second Film", id = 2))
        show()
        resultRow("Second Film").requestFocus().performKeyInput { pressKey(Key.Menu) }
        leaveThroughOptions!! {}

        comeBack()

        resultRow("Second Film").assertIsFocused()
    }

    @Test
    fun `Menu on a Recent Search opens its options`() {
        recentSearches = listOf("bbc")
        show()

        compose.onNodeWithText("bbc").requestFocus().performKeyInput { pressKey(Key.Menu) }

        assertThat(optionsOpenedOn).containsExactly(OptionsSubject.OfRecentSearch("bbc"))
    }

    @Test
    fun `removing a Recent Search highlights the one that took its place`() {
        recentSearches = listOf("bbc", "news", "film")
        show()
        compose.onNodeWithText("news").requestFocus()

        recentSearches = listOf("bbc", "film")

        compose.waitForIdle()
        compose.onNodeWithText("film").assertIsFocused()
    }

    @Test
    fun `removing the last in the list highlights the one above`() {
        recentSearches = listOf("bbc", "news")
        show()
        compose.onNodeWithText("news").requestFocus()

        recentSearches = listOf("bbc")

        compose.waitForIdle()
        compose.onNodeWithText("bbc").assertIsFocused()
    }

    @Test
    fun `removing a Recent Search leaves the highlight alone once it has moved off the list`() {
        recentSearches = listOf("bbc", "news")
        show()
        compose.onNodeWithText("news").requestFocus()
        device.remote(KeyEvent.KEYCODE_DPAD_UP)
        device.remote(KeyEvent.KEYCODE_DPAD_UP)
        assertThat(device.highlighted()).isTrue()

        recentSearches = listOf("bbc")

        compose.waitForIdle()
        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `removing the only Recent Search highlights the box`() {
        recentSearches = listOf("bbc")
        show()
        compose.onNodeWithText("bbc").requestFocus()

        recentSearches = emptyList()

        compose.waitForIdle()
        assertThat(device.highlighted()).isTrue()
        compose.onNodeWithText(HINT).assertIsDisplayed()
    }

    @Test
    fun `clearing the Recent Searches highlights the box`() {
        recentSearches = listOf("bbc", "news")
        show()

        compose.onNodeWithText(CLEAR).requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }
        assertThat(cleared).isTrue()
        recentSearches = emptyList()

        compose.waitForIdle()
        assertThat(device.highlighted()).isTrue()
    }

    @Test
    fun `"Nothing matches" waits until channels, films and shows have all answered what's typed`() {
        answerAll("b")
        query.setTextAndPlaceCursorAtEnd("b")
        show()

        query.setTextAndPlaceCursorAtEnd("bb")
        compose.waitForIdle()

        compose.onNodeWithText("Keep typing…").assertExists()
        compose.onNodeWithText(NOTHING_MATCHES, substring = true).assertDoesNotExist()

        channelAnswer = SearchAnswer("bb", emptyList())
        movieAnswer = SearchAnswer("bb", emptyList())
        compose.waitForIdle()
        compose.onNodeWithText(NOTHING_MATCHES, substring = true).assertDoesNotExist()

        seriesAnswer = SearchAnswer("bb", emptyList())
        compose.waitForIdle()
        compose.onNodeWithText("Nothing matches “bb”", substring = true).assertExists()
        captureScreen("search_nothing_matches")
    }

    @Test
    fun `the last results stay while the next letter is searched`() {
        answerAll("bbc", channels = listOf(channelRow("BBC One")))
        query.setTextAndPlaceCursorAtEnd("bbc")
        show()

        query.setTextAndPlaceCursorAtEnd("bbcx")
        channelAnswer = SearchAnswer("bbcx", emptyList())
        compose.waitForIdle()

        compose.onNodeWithText("BBC One").assertExists()
        compose.onNodeWithText(NOTHING_MATCHES, substring = true).assertDoesNotExist()
        captureScreen("search_searching_last_results_kept")

        answerAll("bbcx")
        compose.waitForIdle()
        compose.onNodeWithText("BBC One").assertDoesNotExist()
        compose.onNodeWithText(NOTHING_MATCHES, substring = true).assertExists()
    }

    @Test
    fun `a section that answers first shows its results while the others are still searching`() {
        answerAll("")
        show()

        query.setTextAndPlaceCursorAtEnd("film")
        movieAnswer = SearchAnswer("film", listOf(movie("Film")))
        compose.waitForIdle()

        compose.onNodeWithText("Film").assertExists()
        compose.onNodeWithText(NOTHING_MATCHES, substring = true).assertDoesNotExist()

        channelAnswer = SearchAnswer("film", listOf(channelRow("Film4")))
        compose.waitForIdle()
        compose.onNodeWithText("Film4").assertExists()
    }

    @Test
    fun `an older search's answer arriving late doesn't replace the newer one's`() {
        answerAll("bbc one", channels = listOf(channelRow("BBC One")))
        query.setTextAndPlaceCursorAtEnd("bbc one")
        show()

        channelAnswer = SearchAnswer("bbc", listOf(channelRow("BBC One"), channelRow("BBC Two")))
        compose.waitForIdle()

        compose.onNodeWithText("BBC One").assertExists()
        compose.onNodeWithText("BBC Two").assertDoesNotExist()
    }

    @Test
    fun `a chosen Recent Search says nothing matches only once it has been searched`() {
        recentSearches = listOf("gone", "news")
        answerAll("")
        show()
        compose.onNodeWithText("gone").requestFocus().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()

        compose.onNodeWithText(NOTHING_MATCHES, substring = true).assertDoesNotExist()

        answerAll("gone")
        compose.waitForIdle()
        compose.onNodeWithText("Nothing matches “gone”", substring = true).assertExists()
        assertThat(device.highlighted()).isTrue()
    }

    private fun answerAll(words: String, channels: List<ChannelsViewModel.Row> = emptyList()) {
        channelAnswer = SearchAnswer(words, channels)
        movieAnswer = SearchAnswer(words, emptyList())
        seriesAnswer = SearchAnswer(words, emptyList())
    }

    // With the clock stopped, the box's EditText holds frames back until Android's own main
    // looper has run, so a change wouldn't be composed by advancing the clock alone: settling runs
    // it, and with the clock stopped doesn't move it.
    private fun runMainLooper() = compose.waitForIdle()

    // Frame by frame, running the looper before each, so a change is drawn within a frame as on a
    // device. One advanceTimeBy(500) ran no looper: when the EditText held the channels' frame
    // back, the movies' settle delay ended first and moved the highlight to the film (flaky on CI).
    private fun advanceFramesBy(millis: Long) {
        var advanced = 0L
        while (advanced < millis) {
            runMainLooper()
            compose.mainClock.advanceTimeByFrame()
            advanced += FRAME_MILLIS
        }
        runMainLooper()
    }

    // waitForIdle doesn't wait out a delay with nothing else pending.
    private fun waitForResultsToSettle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun movie(name: String, id: Long = 0) = Movie(
        id = id,
        sourceId = 1,
        streamId = name,
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = null,
        streamUrl = "https://example.com/$name.mp4",
    )

    private fun series(name: String) = Series(
        sourceId = 1,
        seriesId = name,
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
    )

    private fun channelRow(name: String) = Channel(
        id = name.hashCode().toLong(),
        sourceId = 1,
        streamId = name,
        name = name,
        streamUrl = "https://example.com/$name.ts",
        categoryId = null,
        logoUrl = "https://example.com/$name.png",
        epgChannelId = null,
        number = null,
    ).let { ChannelsViewModel.Row(LineupChannel(it, listOf(it))) }
}

// What MainTestClock.advanceTimeByFrame moves the clock by.
private const val FRAME_MILLIS = 16L
private const val HOUR_MILLIS = 3_600_000L
private const val CLEAR = "Clear recent searches"
private const val NOTHING_MATCHES = "Nothing matches"
private const val HINT = "Start typing to search channels, movies and shows."
