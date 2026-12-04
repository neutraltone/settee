/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.media3.common.MimeTypes
import app.opentv.data.model.Episode
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.repo.ContinueWatchingCard
import app.opentv.data.repo.CoverStatus
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.SeriesMainAction
import app.opentv.data.repo.ShowEpisodes
import app.opentv.data.repo.WatchStatus
import app.opentv.data.repo.mediaKey
import app.opentv.player.DecoderSize
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A mark made by hand covers a title's Versions, and never changes which of them plays next (#725). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VersionMarksTest {

    private var now = 1_000_000L

    @get:Rule
    val testGraph = TestGraph(
        clock = { now },
        decoders = FakeDecoders(MimeTypes.VIDEO_H265 to DecoderSize(3840, 2160)),
    )

    private val graph = testGraph.graph
    private val db = graph.database
    private val library = graph.viewerLibrary

    private val hd = movie(1, "EN - Superbad HD (2007)")
    private val fourK = movie(2, "4K-EN - Superbad (2007)")

    /** Season 1 of three, in HD (series `s1`) and in 4K (`s2`). */
    private val hdEpisodes = (1..3).map { episode(it, "s1", 100L + it) }
    private val fourKEpisodes = (1..3).map { episode(it, "s2", 200L + it) }

    @Before
    fun catalogue(): Unit = runBlocking {
        db.sources().insert(Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"))
        db.movies().upsertAll(listOf(hd, fourK))
        db.series().upsertAll(listOf(series(1, "EN - Dragons HD"), series(2, "4K-EN - Dragons")))
        db.episodes().upsertAll(hdEpisodes + fourKEpisodes)
    }

    private fun testing(block: suspend CoroutineScope.() -> Unit) = runBlocking(block = block)

    private fun movie(id: Long, name: String, tmdbId: String? = "8363") = Movie(
        id = id, sourceId = 1, streamId = "$id", name = name, categoryId = null, posterUrl = null, rating = null,
        year = null, plot = null, durationSeconds = null, containerExtension = "mkv",
        streamUrl = "https://example.com/$id", tmdbId = tmdbId,
    )

    private fun series(id: Long, name: String) = Series(
        id = id, sourceId = 1, seriesId = "s$id", name = name, categoryId = null, posterUrl = null, rating = null,
        year = null, plot = null, tmdbId = "94997",
    )

    private fun episode(number: Int, series: String, id: Long) =
        testEpisode(1, number).copy(id = id, seriesId = series, episodeId = "$id")

    private suspend fun play(key: String, fraction: Double) {
        now += 60_000
        library.recordProgress(key, (2_400_000 * fraction).toLong(), 2_400_000)
    }

    private suspend fun watch(key: String) = play(key, 1.0)

    private suspend fun start(key: String) = play(key, 0.5)

    private fun later() {
        now += 60_000
    }

    private suspend fun choose(key: MediaKey) {
        later()
        graph.vodQualities.choose(key)
        later()
    }

    private suspend fun filmPlays() = graph.vodQualities.planFor(MediaKey.Movie(hd.id)).start.key

    private suspend fun plays(episode: Episode) =
        graph.vodQualities.planFor(MediaKey.Episode(episode.id)).start.key.stored

    private suspend fun own(key: String): WatchStatus = when {
        key.startsWith("ep:") -> library.episodeStatuses().first()[key.removePrefix("ep:").toLong()]
        else -> when (val cover = library.home().first().covers.ofMovie(key.removePrefix("movie:").toLong())) {
            CoverStatus.Watched -> WatchStatus.Watched
            is CoverStatus.InProgress -> WatchStatus.InProgress(cover.progress, cover.remainingMillis)
            else -> WatchStatus.Unwatched
        }
    }

    private suspend fun filmStatus() = library.titleStatus.movie(hd.id).first()

    private suspend fun upNext() = library.seriesMainAction(hdEpisodes + fourKEpisodes).first()?.episode?.episodeNumber

    @Test
    fun `marking a film unwatched covers every Version played`() = testing {
        watch(hd.mediaKey)
        watch(fourK.mediaKey)

        later()
        library.marks.markUnwatched(hd.mediaKey)

        assertThat(filmStatus()).isNull()
        assertThat(own(fourK.mediaKey)).isEqualTo(WatchStatus.Unwatched)
    }

    @Test
    fun `marking a film watched finishes its other In Progress Versions, and leaves Continue Watching`() = testing {
        start(hd.mediaKey)
        start(fourK.mediaKey)

        later()
        library.marks.markWatched(hd.mediaKey)

        assertThat(own(hd.mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(own(fourK.mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(library.continueWatchingMovies().first()).isEmpty()
    }

    @Test
    fun `marking a cover watched marks the Version Play would start, and no other never played`() = testing {
        library.marks.markWatched(hd.mediaKey)

        assertThat(own(fourK.mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(own(hd.mediaKey)).isEqualTo(WatchStatus.Unwatched)
        assertThat(library.marks.statusOf(hd.mediaKey)).isEqualTo(WatchStatus.Watched)
    }

    @Test
    fun `the player marks the Version it's playing`() = testing {
        start(fourK.mediaKey)
        later()

        library.marks.markWatchedPlaying(hd.mediaKey)

        assertThat(own(hd.mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(own(fourK.mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(filmPlays()).isEqualTo(MediaKey.Movie(fourK.id))
    }

    @Test
    fun `unmarking a film leaves Play on a Version chosen but never played, which gets no position`() = testing {
        watch(hd.mediaKey)
        choose(MediaKey.Movie(fourK.id))

        library.marks.markUnwatched(hd.mediaKey)

        assertThat(filmPlays()).isEqualTo(MediaKey.Movie(fourK.id))
        assertThat(db.positions().get(1, fourK.mediaKey)).isNull()
    }

    @Test
    fun `unmarking a film whose Play Version is already Unwatched leaves Play on it`() = testing {
        start(hd.mediaKey)
        later()
        library.marks.markUnwatched(hd.mediaKey)
        // Progress from another device, on the other Version, older than that mark.
        db.positions().upsert(
            checkNotNull(db.positions().get(1, hd.mediaKey)).copy(
                mediaKey = fourK.mediaKey,
                positionMillis = 2_400_000,
                mark = null,
                updatedAtMillis = now - 10_000,
            ),
        )
        assertThat(filmPlays()).isEqualTo(MediaKey.Movie(hd.id))

        later()
        library.marks.markUnwatched(fourK.mediaKey)

        assertThat(filmPlays()).isEqualTo(MediaKey.Movie(hd.id))
        assertThat(filmStatus()).isNull()
    }

    @Test
    fun `marking watched leaves Play where it was`() = testing {
        start(fourK.mediaKey)
        start(hd.mediaKey)
        later()

        library.marks.markWatched(fourK.mediaKey)

        assertThat(filmPlays()).isEqualTo(MediaKey.Movie(hd.id))
    }

    @Test
    fun `marking a film watched that only plays in another language still asks before playing it`() = testing {
        db.movies().upsertAll(listOf(movie(9, "DE - Das Boot HD", tmdbId = "387")))

        library.marks.markWatched("movie:9")

        assertThat(library.marks.statusOf("movie:9")).isEqualTo(WatchStatus.Watched)
        assertThat(graph.vodQualities.planFor(MediaKey.Movie(9)).otherLanguages).isNotEmpty()
    }

    @Test
    fun `removing a rewatch from Continue Watching leaves every Version Unwatched`() = testing {
        watch(hd.mediaKey)
        start(fourK.mediaKey)
        later()

        library.marks.removeFromContinueWatching(library.continueWatchingMovies().first().single())

        assertThat(filmStatus()).isNull()
        assertThat(own(hd.mediaKey)).isEqualTo(WatchStatus.Unwatched)
        assertThat(own(fourK.mediaKey)).isEqualTo(WatchStatus.Unwatched)
        assertThat(filmPlays()).isEqualTo(MediaKey.Movie(fourK.id))
    }

    @Test
    fun `marking an episode unwatched covers every Version, as its page reads them`() = testing {
        watch(hdEpisodes[0].mediaKey)
        watch(fourKEpisodes[0].mediaKey)
        later()

        library.marks.markUnwatched(hdEpisodes[0].mediaKey)

        val page = ShowEpisodes.of(hdEpisodes, listOf(fourKEpisodes))
        assertThat(page.statusesFrom(library.episodeStatuses().first())[hdEpisodes[0].id])
            .isEqualTo(WatchStatus.Unwatched)
        assertThat(library.marks.statusOf(hdEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Unwatched)
    }

    @Test
    fun `marking an episode watched marks the Version Play would start`() = testing {
        library.marks.markWatched(hdEpisodes[0].mediaKey)

        assertThat(own(fourKEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(own(hdEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Unwatched)
    }

    @Test
    fun `marking an episode watched finishes its other In Progress Versions and keeps the Version that plays`() =
        testing {
            start(fourKEpisodes[0].mediaKey)
            start(hdEpisodes[0].mediaKey)
            later()

            library.marks.markWatched(fourKEpisodes[0].mediaKey)

            assertThat(own(fourKEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Watched)
            assertThat(own(hdEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Watched)
            assertThat(plays(hdEpisodes[1])).isEqualTo(hdEpisodes[1].mediaKey)
            assertThat(upNext()).isEqualTo(2)
        }

    @Test
    fun `unmarking an episode of another Version leaves Play and Up Next where they were`() = testing {
        watch(fourKEpisodes[2].mediaKey)
        watch(hdEpisodes[0].mediaKey)
        assertThat(upNext()).isEqualTo(2)
        later()

        library.marks.markUnwatched(hdEpisodes[2].mediaKey)

        assertThat(own(fourKEpisodes[2].mediaKey)).isEqualTo(WatchStatus.Unwatched)
        assertThat(plays(fourKEpisodes[1])).isEqualTo(hdEpisodes[1].mediaKey)
        assertThat(upNext()).isEqualTo(2)
        // What keeps Play there leaves the rows Up Next reads alone.
        assertThat(library.seriesMainAction(hdEpisodes + fourKEpisodes).first())
            .isInstanceOf(SeriesMainAction.Play::class.java)
    }

    @Test
    fun `the same for a show with no TMDB id, whose Versions lists group by name`() = testing {
        db.series().upsertAll(
            listOf(series(1, "EN - Dragons HD"), series(2, "4K-EN - Dragons")).map { it.copy(tmdbId = null) },
        )
        testGraph.graph.titleIndex.series.first { it != null }
        watch(fourKEpisodes[2].mediaKey)
        watch(hdEpisodes[0].mediaKey)
        later()

        library.marks.markUnwatched(hdEpisodes[2].mediaKey)

        assertThat(own(fourKEpisodes[2].mediaKey)).isEqualTo(WatchStatus.Unwatched)
        assertThat(plays(fourKEpisodes[1])).isEqualTo(hdEpisodes[1].mediaKey)
        assertThat(upNext()).isEqualTo(2)
    }

    @Test
    fun `unmarking an episode leaves Play on a Version chosen but never played`() = testing {
        watch(hdEpisodes[0].mediaKey)
        choose(MediaKey.Episode(fourKEpisodes[0].id))

        library.marks.markUnwatched(hdEpisodes[0].mediaKey)

        assertThat(plays(hdEpisodes[0])).isEqualTo(fourKEpisodes[0].mediaKey)
        assertThat(db.positions().get(1, fourKEpisodes[0].mediaKey)).isNull()
    }

    @Test
    fun `unmarking an episode whose Play Version is already Unwatched leaves Play on it`() = testing {
        watch(fourKEpisodes[0].mediaKey)
        start(hdEpisodes[0].mediaKey)
        later()
        db.positions().upsert(
            checkNotNull(db.positions().get(1, hdEpisodes[0].mediaKey))
                .copy(mark = app.opentv.data.model.HandMark.UNWATCHED, updatedAtMillis = now),
        )
        later()

        library.marks.markUnwatched(hdEpisodes[0].mediaKey)

        assertThat(plays(hdEpisodes[0])).isEqualTo(hdEpisodes[0].mediaKey)
        assertThat(library.marks.statusOf(hdEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Unwatched)
    }

    @Test
    fun `marking a season watched finishes other Versions' In Progress episodes, and Up Next follows its last`() =
        testing {
            start(fourKEpisodes[1].mediaKey)
            start(hdEpisodes[0].mediaKey)
            later()

            library.catchUp.markSeasonWatched(hdEpisodes.take(2))

            assertThat(own(fourKEpisodes[1].mediaKey)).isEqualTo(WatchStatus.Watched)
            assertThat(own(hdEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Watched)
            assertThat(own(hdEpisodes[1].mediaKey)).isEqualTo(WatchStatus.Watched)
            assertThat(own(fourKEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Unwatched)
            assertThat(plays(fourKEpisodes[2])).isEqualTo(hdEpisodes[2].mediaKey)
            assertThat(upNext()).isEqualTo(3)
            val stamps = hdEpisodes.take(2).map { db.positions().get(1, it.mediaKey)!!.updatedAtMillis }
            assertThat(stamps).isInStrictOrder()
        }

    @Test
    fun `marking a season whose last episode the Version that plays lacks leaves Play on that Version`() = testing {
        val fourth = episode(4, "s2", 204)
        db.episodes().upsertAll(listOf(fourth))
        start(hdEpisodes[0].mediaKey)
        later()

        library.catchUp.markSeasonWatched(hdEpisodes + fourth)

        assertThat(own(fourth.mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(plays(hdEpisodes[2])).isEqualTo(hdEpisodes[2].mediaKey)
    }

    @Test
    fun `marking a season unwatched covers every Version and leaves Play where it was`() = testing {
        watch(fourKEpisodes[2].mediaKey)
        watch(hdEpisodes[0].mediaKey)
        later()

        library.catchUp.markSeasonUnwatched(hdEpisodes)

        assertThat(library.catchUp.statusesOf(hdEpisodes).toSet()).containsExactly(WatchStatus.Unwatched)
        assertThat(own(fourKEpisodes[2].mediaKey)).isEqualTo(WatchStatus.Unwatched)
        assertThat(plays(fourKEpisodes[1])).isEqualTo(hdEpisodes[1].mediaKey)
        assertThat(upNext()).isEqualTo(1)
    }

    @Test
    fun `marking up to here finishes another Version's In Progress episode and leaves Play where it was`() = testing {
        start(fourKEpisodes[0].mediaKey)
        watch(hdEpisodes[0].mediaKey)
        later()

        library.catchUp.markWatchedUpTo(hdEpisodes[1])

        assertThat(own(fourKEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(own(hdEpisodes[1].mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(plays(hdEpisodes[2])).isEqualTo(hdEpisodes[2].mediaKey)
        assertThat(upNext()).isEqualTo(3)
    }

    @Test
    fun `marking a show's card watched finishes every Version In Progress, and the card moves to Up Next`() = testing {
        start(hdEpisodes[0].mediaKey)
        start(fourKEpisodes[0].mediaKey)
        later()
        val card = library.continueWatching().first().single() as ContinueWatchingCard.Series

        library.marks.markWatched(card.episode.mediaKey)

        assertThat(own(hdEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(own(fourKEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Watched)
        val next = library.continueWatching().first().single() as ContinueWatchingCard.Series
        assertThat(next.episode.episodeNumber).isEqualTo(2)
        assertThat(next.progress).isNull()
    }

    @Test
    fun `marking up to here reads every Version, and isn't offered when they leave nothing earlier to mark`() =
        testing {
            watch(fourKEpisodes[0].mediaKey)

            assertThat(library.catchUp.hasEarlierToMark(hdEpisodes[1])).isFalse()
            assertThat(library.catchUp.hasEarlierToMark(hdEpisodes[2])).isTrue()

            later()
            library.catchUp.markWatchedUpTo(hdEpisodes[1])

            assertThat(own(hdEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Unwatched)
            assertThat(own(fourKEpisodes[1].mediaKey)).isEqualTo(WatchStatus.Watched)
            assertThat(upNext()).isEqualTo(3)
        }

    @Test
    fun `marking up to here marks an earlier episode only another Version has`() = testing {
        val first = episode(0, "s2", 200)
        db.episodes().upsertAll(listOf(first))

        library.catchUp.markWatchedUpTo(hdEpisodes[0])

        assertThat(own(first.mediaKey)).isEqualTo(WatchStatus.Watched)
    }

    @Test
    fun `marking the last episode watched in another Version takes the show off Continue Watching`() = testing {
        watch(hdEpisodes[0].mediaKey)
        choose(MediaKey.Episode(fourKEpisodes[1].id))
        assertThat(library.continueWatching().first()).hasSize(1)

        library.marks.markWatched(hdEpisodes[2].mediaKey)

        assertThat(own(fourKEpisodes[2].mediaKey)).isEqualTo(WatchStatus.Watched)
        assertThat(library.continueWatching().first()).isEmpty()
    }

    @Test
    fun `marking the season watched in another Version takes the show off Continue Watching`() = testing {
        watch(hdEpisodes[0].mediaKey)
        choose(MediaKey.Episode(fourKEpisodes[1].id))

        library.catchUp.markSeasonWatched(hdEpisodes)

        assertThat(library.continueWatching().first()).isEmpty()
    }

    @Test
    fun `removing a show's rewatch from Continue Watching takes its other Versions' cards too`() = testing {
        watch(hdEpisodes[0].mediaKey)
        start(fourKEpisodes[0].mediaKey)
        later()
        val card = library.continueWatchingSeries().first().single() as ContinueWatchingCard.Series
        assertThat(card.episode.id).isEqualTo(fourKEpisodes[0].id)

        library.marks.removeFromContinueWatching(card)

        assertThat(library.continueWatchingSeries().first()).isEmpty()
        assertThat(library.marks.statusOf(hdEpisodes[0].mediaKey)).isEqualTo(WatchStatus.Unwatched)
    }
}
