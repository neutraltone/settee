/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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
import com.google.common.truth.Truth.assertWithMessage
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
    @Config(qualifiers = "+ru")
    fun `in Russian at a larger font size the highlighted pill keeps its label, the longest others go to icons`() {
        showPills(fontScale = 2f)

        assertOneRow()
        assertNoLabelCut()
        captureScreen("vod_player_pills_ru_font_2")

        // Down to Quality, then along past Sleep timer to Mark watched, the longest.
        press(Key.DirectionDown)
        repeat(2) { press(Key.DirectionRight) }

        compose.onNode(hasText(MARK_WATCHED) and isFocused()).assertExists()
        compose.onNodeWithText(MARK_WATCHED, useUnmergedTree = true).assertShownWhole()
        assertOneRow()
        assertNoLabelCut()
        val iconsAlone = PILLS.filter { compose.onAllNodesWithText(it).fetchSemanticsNodes().isEmpty() }
        assertThat(iconsAlone).isNotEmpty()
        assertThat(iconsAlone).doesNotContain(MARK_WATCHED)
        // A pill shown as its icon alone is as tall as the labelled ones.
        assertThat(PILLS.map { pill(it).fetchSemanticsNode().boundsInRoot.height }.distinct()).hasSize(1)
        captureScreen("vod_player_pills_ru_font_2_mark_watched")
    }

    /** A movie with two Versions, so it has every film pill: Quality, Sleep timer, Mark watched and Options. */
    private fun showPills(fontScale: Float) {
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

    /** The pill [label] names, by its label or, shown as its icon alone, by the icon's description. */
    private fun pill(label: String) =
        compose.onNode((hasText(label) or hasContentDescription(label)) and hasClickAction())

    /** Every pill in one row, left to right, on the screen. */
    private fun assertOneRow() {
        val bounds = PILLS.map { pill(it).fetchSemanticsNode().boundsInRoot }
        assertThat(bounds.map { it.top }.distinct()).hasSize(1)
        assertWithMessage("$bounds").that(bounds.zipWithNext().all { (left, right) -> left.right <= right.left })
            .isTrue()
        assertThat(bounds.last().right).isAtMost(compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
    }

    /** No pill's label is cut: each is drawn whole, or not at all. */
    private fun assertNoLabelCut() {
        for (label in PILLS) {
            if (compose.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText(label, useUnmergedTree = true).assertShownWhole()
            }
        }
    }

    private companion object {
        const val SETTLE_MILLIS = 600L
        const val MARK_WATCHED = "Отметить как просмотренное"

        // Quality and Options aren't translated yet, so they're English in every language.
        val PILLS = listOf("Quality", "Таймер сна", MARK_WATCHED, "Options")
    }
}
