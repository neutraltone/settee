/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.media3.common.MimeTypes
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.repo.MediaKey
import app.opentv.player.DecoderSize
import app.opentv.ui.vod.TitleHandover
import app.opentv.ui.vod.VodPlayerViewModel
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Leaving the film or episode player for Details hands over what it was playing, the film or the episode's
 * series, so Details draw its Hero on the first frame (#766): Back from an episode started from Continue
 * Watching makes a new Series Details with nothing kept.
 */
// Plain Application: OpenTvApp schedules WorkManager on start, which the view model doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VodPlayerHandoverTest {

    private val panel = FakePanel()

    // A 1080p device, so a 4K Version's episode waits on the provider for a Version it can play.
    @get:Rule
    val testGraph =
        TestGraph(http = panel.http, decoders = FakeDecoders(MimeTypes.VIDEO_H265 to DecoderSize(1920, 1088)))

    private val app = testGraph.app
    private val graph = testGraph.graph
    private val playback = FakePlayback()

    private fun testing(block: suspend CoroutineScope.() -> Unit) = testGraph.runOnMain(block)

    private val show = Series(
        id = 0,
        sourceId = 1,
        seriesId = "s",
        name = "The Long Way Round",
        categoryId = null,
        posterUrl = "https://example.com/round.jpg",
        rating = null,
        year = 2024,
        plot = null,
    )

    private val film = Movie(
        id = 0,
        sourceId = 1,
        streamId = "9",
        name = "The Quiet Road",
        categoryId = null,
        posterUrl = "https://example.com/road.jpg",
        rating = null,
        year = 2021,
        plot = null,
        durationSeconds = null,
        containerExtension = "mkv",
        streamUrl = "https://example.com/movie/u/p/9.mkv",
    )

    @Test
    fun `leaving an episode hands over its series`() = testing {
        graph.database.series().upsertAll(listOf(show))
        graph.database.episodes().upsertAll(listOf(testEpisode(1, 1)))
        val vm = testGraph.track(VodPlayerViewModel(app, graph))
        vm.attach(testEpisode(1, 1).key, playback)

        val handover = TitleHandover()
        vm.handOverTitle(handover)

        val seriesId = graph.database.series().byId(1)?.id ?: error("stored")
        assertThat(handover.series(seriesId)?.name).isEqualTo(show.name)
        assertThat(handover.series(seriesId)?.posterUrl).isEqualTo(show.posterUrl)
    }

    @Test
    fun `an episode's series is handed over while the player still waits on the provider for another Version`() {
        val fourK = show.copy(
            id = 7,
            sourceId = PANEL_SOURCE.id,
            seriesId = "7",
            name = "4K - The Long Way Round",
            tmdbId = "5",
        )
        val episode = testEpisode(1, 1).copy(sourceId = PANEL_SOURCE.id, seriesId = "7")
        runBlocking {
            graph.database.sources().insert(PANEL_SOURCE)
            graph.database.series().upsertAll(
                listOf(fourK, fourK.copy(id = 8, seriesId = "8", name = "The Long Way Round 1080p")),
            )
            graph.database.episodes().upsertAll(listOf(episode))
        }
        testGraph.firstWhenIdle(graph.titleIndex.series.filterNotNull()) { it.of(8) != null }
        val copy = panel.hold("get_series_info:8")
        val vm = testGraph.track(VodPlayerViewModel(app, graph))
        val handover = TitleHandover()
        try {
            testGraph.launch { vm.attach(episode.key, playback) }
            testGraph.awaitIdle()
            assertThat(copy.reached.count).isEqualTo(0L)

            vm.handOverTitle(handover)
        } finally {
            copy.release()
        }
        testGraph.awaitIdle()

        assertThat(handover.series(fourK.id)?.name).isEqualTo(fourK.name)
    }

    @Test
    fun `leaving a film hands it over`() = testing {
        graph.database.movies().upsertAll(listOf(film))
        val stored = graph.database.movies().byId(1) ?: error("stored")
        val vm = testGraph.track(VodPlayerViewModel(app, graph))
        vm.attach(MediaKey.Movie(stored.id), playback)

        val handover = TitleHandover()
        vm.handOverTitle(handover)

        assertThat(handover.movie(stored.id)?.name).isEqualTo(film.name)
    }
}
