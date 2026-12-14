/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.media3.common.util.UnstableApi
import app.opentv.core.SleepTimer
import app.opentv.data.model.Movie
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.repo.MediaKey
import app.opentv.ui.player.SubtitlePicks
import app.opentv.ui.vod.VodPlayerContent
import app.opentv.ui.vod.VodPlayerViewModel
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The film player's pills where their labels don't all fit: no label is ever cut, the highlighted pill
 * keeps its whole label and the longest others show their icon alone. Its own class, beside
 * VodPlayerContentTest, which is already as long as a class may be.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class, UnstableApi::class)
class VodPlayerPillsTest {

    private val compose = createComposeRule()

    @get:Rule
    val testGraph = TestGraph(compose)

    private val app = testGraph.app
    private val players = TestPlayers(app)
    private val controller = players.controller()
    private val graph = testGraph.graph
    private val viewModel = testGraph.track(VodPlayerViewModel(app, graph))

    @After
    fun release() {
        SleepTimer.clear()
        controller.release()
        players.close()
    }

    @Test
    @Config(qualifiers = "+de")
    fun `in German every film pill shows its whole label, in one row on the screen`() {
        showPills()

        assertFit(GERMAN)
        assertThat(GERMAN.filterNot { compose.showsLabel(it) }).isEmpty()
        captureScreen("vod_player_pills_de")
    }

    @Test
    @Config(qualifiers = "+ru")
    fun `in Russian every film pill shows its whole label, in one row on the screen`() {
        showPills()

        assertFit(PILLS)
        assertThat(PILLS.filterNot { compose.showsLabel(it) }).isEmpty()
        captureScreen("vod_player_pills_ru")
    }

    @Test
    @Config(qualifiers = "ru-$SIDEWAYS_PHONE")
    fun `in Russian on a phone no film pill's label is cut, and they're all in one row on the screen`() {
        showPills()

        assertFit(PILLS)
        captureScreen("vod_player_pills_ru_phone")
    }

    @Test
    @Config(qualifiers = "+ru")
    fun `in Russian at a larger font size the highlighted pill keeps its label, all others go to icons`() {
        showPills(fontScale = 2f)

        assertFit()
        captureScreen("vod_player_pills_ru_font_2")

        // Down to Quality, then along past Sleep timer to Mark watched, the longest.
        press(Key.DirectionDown)
        repeat(2) { press(Key.DirectionRight) }

        compose.assertHighlightKeepsLabel(MARK_WATCHED, PILLS)
        assertFit()
        assertThat(compose.showsLabel(SLEEP_TIMER)).isFalse()
        captureScreen("vod_player_pills_ru_font_2_mark_watched")

        // Back to Sleep timer, which gets its label back.
        press(Key.DirectionLeft)

        compose.assertHighlightKeepsLabel(SLEEP_TIMER, PILLS)
        assertFit()
    }

    /** A movie with two Versions, so it has every film pill: Quality, Sleep timer, Mark watched and Options. */
    private fun showPills(fontScale: Float = 1f) {
        runBlocking {
            graph.database.sources().insert(
                Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"),
            )
            graph.database.movies().upsertAll(
                listOf(film(1, "EN - Superbad (2007)"), film(2, "DE - Superbad HD (2007)")),
            )
            viewModel.attach(MediaKey.Movie(1), FakePlayback())
        }
        compose.setTvContent {
            AtFontScale(fontScale) {
                VodPlayerContent(controller, viewModel, false, SubtitlePicks(onOff = {}, onPicked = {}), onBack = {})
            }
        }
        players.play(controller)
        compose.waitForIdle()
        settle()
        // The controls open on the seek bar, and Down to Subtitles brings the pills up.
        press(Key.DirectionDown)
    }

    private fun film(id: Long, name: String) = Movie(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mkv",
        streamUrl = "https://example.com/$id",
        tmdbId = "8363",
    )

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
        compose.waitForIdle()
    }

    private fun assertFit(labels: List<String> = PILLS) {
        compose.assertInOneRow(labels, screenRight = compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
        compose.assertNoLabelCut(labels)
    }

    private companion object {
        const val SETTLE_MILLIS = 600L
        const val MARK_WATCHED = "Отметить как просмотренное"
        const val SLEEP_TIMER = "Таймер сна"

        val PILLS = listOf("Качество", SLEEP_TIMER, MARK_WATCHED, "Параметры")
        val GERMAN = listOf("Qualität", "Sleep-Timer", "Als gesehen markieren", "Optionen")
    }
}
