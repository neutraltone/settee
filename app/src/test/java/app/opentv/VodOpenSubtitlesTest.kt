/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.test.espresso.Espresso
import app.opentv.data.model.Movie
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.SubtitleTitle
import app.opentv.ui.design.ERROR_DETAIL_TAG
import app.opentv.ui.player.SubtitlePicks
import app.opentv.ui.vod.DOWNLOADED_SUBTITLE_TAG
import app.opentv.ui.vod.LocalVodSubtitles
import app.opentv.ui.vod.OPENSUBTITLES_RESULTS_TAG
import app.opentv.ui.vod.VodPlayerContent
import app.opentv.ui.vod.VodPlayerViewModel
import app.opentv.ui.vod.VodSubtitles
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** OpenSubtitles in the film player's subtitle list, against [FakeOpenSubtitles]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class, UnstableApi::class)
class VodOpenSubtitlesTest {

    private val compose = createComposeRule()

    private val site = FakeOpenSubtitles().apply {
        replies["GET /subtitles"] = """
            {"data": [
              {"id": "1", "attributes": {"language": "fr", "release": "Heat.1995.FR", "download_count": 9000,
                "files": [{"file_id": 22}]}},
              {"id": "2", "attributes": {"language": "en", "release": "Heat.1995.1080p", "download_count": 50,
                "hearing_impaired": true, "files": [{"file_id": 11}]}}
            ]}
        """.trimIndent()
        replies["POST /download"] = """{"link": "https://dl.opensubtitles.example/f.srt", "remaining": 4}"""
        replies["GET /f.srt"] = "1\n00:00:00,000 --> 01:00:00,000\nHello\n"
    }

    @get:Rule
    val testGraph = TestGraph(compose, http = site.http)

    private val app = testGraph.app
    private val players = TestPlayers(app)
    private val controller = players.controller()
    private val graph = testGraph.graph.apply { openSubtitlesKey = "k" }
    private val viewModel = testGraph.track(VodPlayerViewModel(app, graph))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The film player's OpenSubtitles side, on a device in English. */
    private fun vodSubtitles() =
        VodSubtitles(graph.openSubtitles!!, graph.profileSettings, scope, controller::disableText, graph.dispatchers) {
            "en"
        }

    private val subtitles = vodSubtitles()
    private val noPicks = SubtitlePicks(onOff = {}, onPicked = {})
    private val heat = SubtitleTitle.film(source = "Provider", streamId = "1")

    // The OpenSubtitles entry and the Timing row, by what they say.
    private val entryRow = hasText("Find subtitles online")
    private val timingRow = hasText("Timing")

    @Before
    fun seed() = runBlocking {
        graph.database.sources().insert(
            Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"),
        )
        graph.database.movies().upsertAll(
            listOf(
                Movie(
                    id = 1, sourceId = 1, streamId = "1", name = "Heat", categoryId = null, posterUrl = null,
                    rating = null, year = 1995, plot = null, durationSeconds = null, containerExtension = "mkv",
                    streamUrl = "https://example.com/1",
                ),
            ),
        )
        viewModel.attach(MediaKey.Movie(1), FakePlayback())
    }

    @After
    fun release() {
        // What the subtitles launched finishes first. Cancelling doesn't stop a write already running on
        // Room's own thread (the Subtitle Preference, written after a pick is drawn), and closing the
        // database under it failed whichever test had just ended there. Skipped if the test failed
        // with something still held, so its own failure is the one reported.
        runCatching { settle() }
        scope.cancel()
        controller.release()
        players.close()
    }

    private fun showFilm(withOpenSubtitles: VodSubtitles? = subtitles) {
        compose.setTvContent {
            CompositionLocalProvider(LocalVodSubtitles provides withOpenSubtitles) {
                VodPlayerContent(controller, viewModel, false, noPicks, onBack = {})
            }
        }
        players.play(controller)
        controller.player.seekTo(TEN_MINUTES)
        players.untilReady(controller.player)
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    /** From the bar: Down to Subtitles, and open it. */
    /** From the seek bar, or from Subtitles itself, where a closed panel leaves the Highlight (#452). */
    private fun openSubtitleList() {
        val onSubtitles = hasContentDescription("Subtitles") and isFocused()
        if (compose.onAllNodes(onSubtitles).fetchSemanticsNodes().isEmpty()) press(Key.DirectionDown)
        press(Key.DirectionCenter)
    }

    // The subtitles' scope is on the main looper, so what they launch, and each answer they get back,
    // such as what they read about the film from the database, lands only when the looper runs:
    // settling runs it, and moves the screen's clock past what its frames wait out.
    private fun until(condition: () -> Boolean) {
        settle()
        assertThat(condition()).isTrue()
        settle()
    }

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun searchAndPickEnglish() {
        openSubtitleList()
        compose.onNode(entryRow).performClick()
        until { compose.onAllNodes(hasText("English")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("English").performClick()
        until { exists(DOWNLOADED_SUBTITLE_TAG) }
    }

    @Test
    fun `the film player's subtitle list starts with OpenSubtitles`() {
        showFilm()
        until { subtitles.subject.value != null }

        openSubtitleList()

        val entry = compose.onNode(entryRow).fetchSemanticsNode().boundsInRoot
        val off = compose.onNodeWithText("Off").fetchSemanticsNode().boundsInRoot
        assertThat(entry.top).isLessThan(off.top)
    }

    @Test
    fun `without OpenSubtitles the list is only the stream's`() {
        showFilm(withOpenSubtitles = null)

        openSubtitleList()

        compose.onNodeWithText("Off").assertIsDisplayed()
        assertThat(compose.onAllNodes(entryRow).fetchSemanticsNodes().isNotEmpty()).isFalse()
    }

    @Test
    fun `OpenSubtitles shows what it found with the Highlight on the first, and Back returns to the list`() {
        showFilm()
        until { subtitles.subject.value != null }
        openSubtitleList()

        compose.onNode(entryRow).performClick()
        until { compose.onAllNodes(hasText("English")).fetchSemanticsNodes().isNotEmpty() }

        // The device's language comes before the more downloaded French.
        compose.onNodeWithText("English").assertIsFocused()
        compose.onNodeWithText("Heat.1995.1080p · Hearing impaired").assertIsDisplayed()
        compose.onNodeWithText("Subtitles provided by OpenSubtitles.com").assertIsDisplayed()
        captureScreen("vod_player_opensubtitles_results")

        Espresso.pressBack()
        settle()
        assertThat(exists(OPENSUBTITLES_RESULTS_TAG)).isFalse()
        compose.onNode(entryRow).assertIsDisplayed()
    }

    @Test
    fun `a failed search says why above the credit line, one under the other`() {
        site.replies["GET /subtitles"] = "!503 {}"
        showFilm()
        until { subtitles.subject.value != null }
        openSubtitleList()

        compose.onNode(entryRow).performClick()
        until {
            compose.onAllNodes(hasTestTag(ERROR_DETAIL_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

        // The empty panel's footer holds the Highlight as one merged node, so its pieces are found unmerged.
        fun boundsOf(matcher: SemanticsMatcher) =
            compose.onNode(matcher, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val sentence = boundsOf(hasText(app.getString(R.string.error_opensubtitles_trouble)))
        val detail = boundsOf(hasTestTag(ERROR_DETAIL_TAG))
        val credit = boundsOf(hasText("Subtitles provided by OpenSubtitles.com"))
        assertThat(sentence.bottom).isAtMost(detail.top)
        assertThat(detail.bottom).isAtMost(credit.top)
        captureScreen("opensubtitles_results_failed")
        // Off the message, which has the Highlight, and onto its Help.
        compose.onNode(isFocused()).assert(hasText(app.getString(R.string.error_opensubtitles_trouble)))
        press(Key.DirectionDown)
        compose.assertHelpOpens("/docs/troubleshooting#B")
    }

    @Test
    fun `a subtitle this device can't keep says so, not that OpenSubtitles can't be reached`() {
        // Where the subtitles are kept is taken by a file, so the download can't be written. The disk
        // isn't full, so the viewer isn't sent to free up space.
        java.io.File(app.filesDir, "subtitles").apply { deleteRecursively() }.writeText("")
        showFilm()
        until { subtitles.subject.value != null }
        openSubtitleList()
        compose.onNode(entryRow).performClick()
        until { compose.onAllNodes(hasText("English")).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("English").performClick()

        until {
            compose.onAllNodes(hasTestTag(ERROR_DETAIL_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        // The graph's wording is a phone's in these tests, so "this device".
        compose.onNode(
            hasText("This device couldn't keep that subtitle. Try again, or pick a different one."),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        compose.onNode(hasText("B10 · NotSaved · FileNotFound"), useUnmergedTree = true).assertIsDisplayed()
        captureScreen("opensubtitles_results_not_saved")
    }

    @Test
    fun `a picked result shows over the film where it was, and is offered the next time with no new download`() {
        showFilm()
        until { subtitles.subject.value != null }

        searchAndPickEnglish()

        assertThat(controller.player.currentPosition).isAtLeast(TEN_MINUTES)
        // Drawn by Settee, so the stream's own text is off, or both would show at once.
        assertThat(controller.player.trackSelectionParameters.disabledTrackTypes).contains(C.TRACK_TYPE_TEXT)
        assertThat(runBlocking { graph.openSubtitles!!.store.forTitle(heat) }.map { it.language }).containsExactly("en")
        val downloads = site.requests.count { it.url.encodedPath.endsWith("/download") }
        assertThat(downloads).isEqualTo(1)

        // From then on it's one of the title's subtitles, in the list like a stream's own, with no new
        // download. Kept across a restart: DownloadedSubtitlesTest.
        openSubtitleList()
        compose.onNode(hasText("English") and hasText("Downloaded", substring = true)).assertExists()
        assertThat(site.requests.count { it.url.encodedPath.endsWith("/download") }).isEqualTo(downloads)
    }

    @Test
    fun `two lines showing at once are drawn one under the other`() {
        site.replies["GET /f.srt"] =
            "1\n00:00:00,000 --> 01:00:00,000\nWhere are you?\n\n2\n00:00:00,000 --> 01:00:00,000\nRight behind you.\n"
        showFilm()
        until { subtitles.subject.value != null }

        searchAndPickEnglish()

        assertThat(subtitles.cuesAt(TEN_MINUTES).map { it.text.toString() })
            .containsExactly("Where are you?\nRight behind you.")
        // The controls put themselves away, so nothing covers the lines.
        compose.mainClock.advanceTimeBy(CONTROLS_TIMEOUT_MILLIS)
        compose.waitForIdle()
        captureScreen("vod_player_subtitle_two_lines")
    }

    @Test
    fun `the result being downloaded waits with the small aerial TV on its row`() {
        showFilm()
        until { subtitles.subject.value != null }
        val held = TestGraph.Held()
        site.downloadsHeld = held
        openSubtitleList()
        compose.onNode(entryRow).performClick()
        until { compose.onAllNodes(hasText("English")).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("English").performClick()

        until { compose.onAllNodes(hasContentDescription("Downloading")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("English").assertIsFocused()
        captureScreen("vod_player_opensubtitles_downloading")
        held.release()
        until { exists(DOWNLOADED_SUBTITLE_TAG) }
    }

    @Test
    fun `a result already on the box says so, and picking it again shows it with no new download`() {
        showFilm()
        until { subtitles.subject.value != null }
        searchAndPickEnglish()
        val downloads = site.requests.count { it.url.encodedPath.endsWith("/download") }

        openSubtitleList()
        compose.onNode(entryRow).performClick()
        until { compose.onAllNodes(hasText("Heat.1995.FR")).fetchSemanticsNodes().isNotEmpty() }

        val english = hasText("English") and hasAnyAncestor(hasTestTag(OPENSUBTITLES_RESULTS_TAG))
        compose.onNode(english and hasText("Downloaded", substring = true)).assertExists()
        // Showing now, so ticked, as the chosen row of any list is.
        compose.onNode(english and hasContentDescription("Selected")).assertExists()
        captureScreen("vod_player_opensubtitles_downloaded")

        compose.onNode(english).performClick()
        until { !exists(OPENSUBTITLES_RESULTS_TAG) }
        assertThat(site.requests.count { it.url.encodedPath.endsWith("/download") }).isEqualTo(downloads)
        assertThat(exists(DOWNLOADED_SUBTITLE_TAG)).isTrue()
    }

    @Test
    fun `Timing moves a Downloaded Subtitle in tenths of a second, and keeps it for the next time`() {
        showFilm()
        until { subtitles.subject.value != null }
        searchAndPickEnglish()

        openSubtitleList()
        // At the top, under OpenSubtitles: Timing, then the Downloaded Subtitle, then the stream's own choices.
        fun top(of: androidx.compose.ui.test.SemanticsNodeInteraction) = of.fetchSemanticsNode().boundsInRoot.top
        val entry = top(compose.onNode(entryRow))
        val timing = top(compose.onNode(timingRow))
        val downloaded = top(compose.onNode(hasText("English") and hasText("Downloaded", substring = true)))
        val off = top(compose.onNodeWithText("Off"))
        assertThat(listOf(entry, timing, downloaded, off)).isInStrictOrder()
        compose.onNode(timingRow).requestFocus()
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionLeft)

        compose.onNode(hasText("+0.2 s", substring = true)).assertIsDisplayed()
        // Still showing while it's adjusted.
        assertThat(exists(DOWNLOADED_SUBTITLE_TAG)).isTrue()
        captureScreen("vod_player_subtitle_timing")
        until { runBlocking { graph.openSubtitles!!.store.forTitle(heat) }.single().offsetMillis == 200L }
    }

    private companion object {
        const val TEN_MINUTES = 600_000L
        const val SETTLE_MILLIS = 600L
        const val CONTROLS_TIMEOUT_MILLIS = 6_000L
    }
}
