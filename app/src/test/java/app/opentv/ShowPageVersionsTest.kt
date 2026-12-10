/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.media3.common.MimeTypes
import app.opentv.data.model.Series
import app.opentv.player.DecoderSize
import app.opentv.ui.VodViewModel
import app.opentv.ui.vod.SeriesDetailScreen
import app.opentv.ui.vod.SeriesPageViewModel
import app.opentv.ui.vod.seriesPageViewModel
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A show watched in 4K on a 1080p device, with 1080p and 720p copies: its page draws from what's stored, never
 * waiting on the provider for a copy's episodes, and its Quality pill, which needs two it can play, fills in
 * once opening the page has stored them (#769).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShowPageVersionsTest {

    private val compose = createComposeRule()

    private val panel = FakePanel()

    @get:Rule
    val testGraph = TestGraph(
        compose,
        http = panel.http,
        decoders = FakeDecoders(MimeTypes.VIDEO_H265 to DecoderSize(1920, 1088)),
    )

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val app = testGraph.app
    private val graph = testGraph.graph

    private fun series(id: Long, name: String) = Series(
        id = id,
        sourceId = PANEL_SOURCE.id,
        seriesId = "$id",
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = 2024,
        plot = null,
        genre = "Drama",
        tmdbId = "94997",
    )

    private val episodesReply = """
        {"info": {}, "episodes": {"1": [{"id": "%s", "season": 1, "episode_num": 1, "title": "Episode 1"}]}}
    """.trimIndent()

    @Before
    fun catalogue() = runBlocking {
        graph.database.sources().insert(PANEL_SOURCE)
        graph.database.series().upsertAll(
            listOf(
                series(7, "4K - The Long Way Round"),
                series(8, "The Long Way Round 1080p"),
                series(9, "The Long Way Round 720p"),
            ),
        )
        store(seriesId = "7", episodeId = "a1")
        panel.replies["get_series_info:7"] = episodesReply.format("a1")
        panel.replies["get_series_info:8"] = episodesReply.format("b1")
        panel.replies["get_series_info:9"] = episodesReply.format("c1")
    }

    private suspend fun store(seriesId: String, episodeId: String) = graph.database.episodes().upsertAll(
        listOf(testEpisode(1, 1).copy(id = 0, sourceId = PANEL_SOURCE.id, seriesId = seriesId, episodeId = episodeId)),
    )

    private fun openPage() = compose.setTvContent {
        SeriesDetailScreen(
            seriesId = 7,
            onPlayEpisode = {},
            onOpenPerson = {},
            onBack = {},
            viewModel = testGraph.viewModel { VodViewModel(app, graph) },
        )
    }

    // By its label or, where the buttons don't fit, its icon's.
    private val quality get() =
        compose.onAllNodes(hasText(QUALITY) or hasContentDescription(QUALITY), useUnmergedTree = true)
            .fetchSemanticsNodes()

    private fun assertNotLoading() =
        compose.onNodeWithContentDescription(app.getString(R.string.vod_detail_loading)).assertDoesNotExist()

    @Test
    fun `the page draws without waiting on a copy's episodes, and its Quality pill fills in once they're stored`() {
        val copy = panel.hold("get_series_info:8")
        openPage()
        try {
            compose.waitForIdle()
            assertThat(copy.reached.count).isEqualTo(0L)

            compose.onAllNodes(hasText("Episode 1")).onFirst().assertExists()
            assertNotLoading()
            assertThat(quality).isEmpty()
        } finally {
            copy.release()
        }

        compose.waitUntil(WAIT_MILLIS) { quality.isNotEmpty() }
        assertNotLoading()
        compose.onAllNodes(hasText("Episode 1")).onFirst().assertExists()
    }

    @Test
    fun `a show whose copies' episodes are all stored shows its Quality pill on first draw`() {
        runBlocking {
            store(seriesId = "8", episodeId = "b1")
            store(seriesId = "9", episodeId = "c1")
        }
        val copy = panel.hold("get_series_info:8")
        openPage()
        try {
            compose.waitForIdle()

            assertNotLoading()
            assertThat(quality).isNotEmpty()
        } finally {
            copy.release()
        }
        compose.waitForIdle()
    }

    @Test
    fun `Try again waits for every Version's fetch again, so the Versions are read once more when it ends`() {
        val vod = testGraph.viewModel { VodViewModel(app, graph) }
        lateinit var page: SeriesPageViewModel
        compose.setTvContent {
            SeriesDetailScreen(seriesId = 7, onPlayEpisode = {}, onOpenPerson = {}, onBack = {}, viewModel = vod)
            page = seriesPageViewModel(7, vod)
        }
        compose.waitUntil(WAIT_MILLIS) { page.page.value.fetched }

        val copy = panel.hold("get_series_info:8")
        try {
            // At once, before asking again: the Versions read after a retry waits for this retry's fetches.
            compose.runOnIdle {
                page.tryAgain()
                assertThat(page.page.value.fetched).isFalse()
            }
            compose.waitForIdle()
            assertThat(copy.reached.count).isEqualTo(0L)
            assertThat(page.page.value.fetched).isFalse()
        } finally {
            copy.release()
        }
        testGraph.awaitIdle()
        compose.waitForIdle()
        assertThat(page.page.value.fetched).isTrue()
    }

    private companion object {
        const val QUALITY = "Quality"
        const val WAIT_MILLIS = 5_000L
    }
}
