/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.model.Episode
import app.opentv.data.repo.WatchStatus
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.vod.EpisodeRow
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Arabic lays lines out right to left, while a provider's titles are often Latin and every code and
 * time has digits. Each run must keep its own order, and the line its Arabic order: what's first is
 * at the right (#681).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArabicMixedTextTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val app: Application = ApplicationProvider.getApplicationContext()

    /** Where each character of a text node is drawn, by its place in the string. */
    private fun SemanticsNodeInteraction.boxes(): (Int) -> Rect {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        return layouts.single()::getBoundingBox
    }

    @Test
    @Config(qualifiers = ARABIC)
    fun `an episode's code reads right to left, and its Latin title left to right on the start side`() {
        compose.setTvContent {
            EpisodeRow(EPISODE, WatchStatus.Unwatched, seriesArt = emptyList(), onPlay = {})
        }
        val code = app.getString(R.string.common_season_episode, 2, 5)

        val at = compose.onNodeWithText(code, useUnmergedTree = true).boxes()
        // م 2 ح 5: the season's letter, then its number, then the episode's, from the right.
        assertThat(at(0).left).isGreaterThan(at(1).left)
        assertThat(at(1).left).isGreaterThan(at(3).left)
        assertThat(at(3).left).isGreaterThan(at(4).left)
        val title = compose.onNodeWithText(EPISODE.title, useUnmergedTree = true)
        val letters = title.boxes()
        assertThat(letters(0).left).isLessThan(letters(4).left)
        val codeRight = compose.onNodeWithText(code, useUnmergedTree = true).getUnclippedBoundsInRoot().right
        assertThat(title.getUnclippedBoundsInRoot().right).isEqualTo(codeRight)
        captureScreen("episode_row_rtl")
    }

    @Test
    @Config(qualifiers = ARABIC)
    fun `a time before a Latin programme title comes first, at the right, and keeps its digits in order`() {
        compose.setTvContent {
            Column(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.common_time_and_title, "21:30", "The News"), SetteeType.Body)
            }
        }
        val line = app.getString(R.string.common_time_and_title, "21:30", "The News")
        val time = line.indexOf("21:30")
        val title = line.indexOf("The News")

        val at = compose.onNodeWithText(line, useUnmergedTree = true).boxes()

        assertThat(at(time).left).isGreaterThan(at(title).left)
        assertThat(at(time).left).isLessThan(at(time + 1).left)
        assertThat(at(title).left).isLessThan(at(title + 1).left)
    }

    private companion object {
        val EPISODE = Episode(
            id = 7,
            sourceId = 1,
            seriesId = "s",
            episodeId = "e",
            season = 2,
            episodeNumber = 5,
            title = "The Night Shift",
            plot = null,
            durationSeconds = 2_400,
            stillUrl = null,
            streamUrl = "https://example.com/e.mkv",
        )
    }
}
