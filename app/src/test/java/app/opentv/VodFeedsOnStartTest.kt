/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.db.MOVIE_PICKS_PAGE
import app.opentv.data.db.SERIES_PICKS_PAGE
import app.opentv.data.model.Movie
import app.opentv.data.model.Profile
import app.opentv.data.model.Series
import app.opentv.data.model.SeriesRef
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.StreamKind
import app.opentv.data.repo.ContinueWatchingCard
import app.opentv.data.repo.GenreGroup
import app.opentv.data.repo.Profiles
import app.opentv.ui.SourcesViewModel
import app.opentv.ui.VodFeeds
import app.opentv.ui.VodFeedsKey
import app.opentv.ui.VodViewModel
import com.google.common.truth.Truth.assertThat
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * After a cold start Movies and Shows draw the suggestion rows the Profile last finished at once, and
 * the fresh rows take their places when they're worked out (#754). Each kind's build can be held at its
 * first page of picks, past the titles' grouping, the way a big provider is slow on a Stick.
 */
// Plain Application: OpenTvApp schedules WorkManager on start, which the view model doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VodFeedsOnStartTest {

    // Every statement the database runs, so a test can count the pages of picks read.
    private val statements: MutableList<String> = Collections.synchronizedList(mutableListOf())

    @get:Rule
    val testGraph = TestGraph(
        name = "vod-feeds-on-start-test",
        statements = { sql ->
            statements += sql.trim()
            if (sql.trim() == bound(MOVIE_PICKS_PAGE)) {
                filmsPicking.complete(Unit)
                heldFilms?.await(HELD_SECONDS)
            }
            if (sql.trim() == bound(SERIES_PICKS_PAGE)) {
                showsPicking.complete(Unit)
                heldShows?.await(HELD_SECONDS)
            }
        },
    )

    // Set to hold each kind's build at its first page, on the thread reading it, until released.
    @Volatile private var heldFilms: TestGraph.Held? = null

    @Volatile private var heldShows: TestGraph.Held? = null

    // Each completed when its kind's build first reads a page of picks, past the titles' grouping.
    private val filmsPicking = CompletableDeferred<Unit>()
    private val showsPicking = CompletableDeferred<Unit>()

    private val app = testGraph.app
    private val graph = testGraph.graph

    /** A test's steps on the main thread, as Movies and Shows take them; see [TestGraph.runOnMain]. */
    private fun testing(block: suspend CoroutineScope.() -> Unit) = testGraph.runOnMain(block)

    private fun movie(id: Long, rating: Double) = Movie(
        id = id, sourceId = 1, streamId = "$id", name = "Movie $id", categoryId = null, posterUrl = null,
        rating = rating, year = null, plot = null, durationSeconds = null, containerExtension = "mp4", streamUrl = "",
    )

    private fun series(id: Long, rating: Double) = Series(
        id = id, sourceId = 1, seriesId = "$id", name = "Series $id", categoryId = null, posterUrl = null,
        rating = rating, year = null, plot = null,
    )

    private fun episodeOf(seriesId: Long) =
        testEpisode(1, 1).copy(id = seriesId, seriesId = "$seriesId", episodeId = "$seriesId")

    private suspend fun withTwoOfEach() {
        graph.database.movies().upsertAll(listOf(movie(1, rating = 9.0), movie(2, rating = 8.0)))
        graph.database.series().upsertAll(listOf(series(1, rating = 9.0), series(2, rating = 8.0)))
        graph.database.episodes().upsertAll(listOf(episodeOf(1)))
    }

    private suspend fun openWithTwoMovies() = testGraph.track(VodViewModel(app, graph)).also {
        graph.database.movies().upsertAll(listOf(movie(1, rating = 9.0), movie(2, rating = 8.0)))
        it.loadHomeFeeds().join()
    }

    private suspend fun start(mediaKey: String) =
        graph.viewerLibrary.recordProgress(mediaKey, positionMillis = 600_000, durationMillis = 2_400_000)

    private fun VodViewModel.recommendedMovieIds() = recommendedMovies.value.map { it.id }

    private fun VodViewModel.recommendedSeriesIds() = recommendedSeries.value.map { it.id }

    /** How many pages of the movie library, and of the series library, have been read. */
    private fun libraryReads() =
        statements.count { it == bound(MOVIE_PICKS_PAGE) } to statements.count { it == bound(SERIES_PICKS_PAGE) }

    /** [sql] as the statement log hears it, its arguments bound. */
    private fun bound(sql: String) = sql.trim().replace(Regex(":\\w+"), "?")

    private val profile = Profiles.BASE_PROFILE_ID

    /** Films' rows as a run before this one finished them, built from a catalogue since refreshed. */
    private fun savedFilms(vararg ids: Long, forProfile: Long = profile) = VodFeeds(
        VodFeedsKey(forProfile, catalogue = "before", started = emptySet<Long>(), recent = emptyList()),
        recommended = ids.map { movie(it, rating = 7.0).copy(name = "Kept $it") },
        genreRows = listOf(GenreGroup("Drama", ids.map { movie(it, rating = 7.0).copy(name = "Kept $it") })),
    )

    private fun savedShows(vararg ids: Long) = VodFeeds(
        VodFeedsKey(profile, catalogue = "before", started = emptySet<SeriesRef>(), recent = emptyList()),
        recommended = ids.map { series(it, rating = 7.0).copy(name = "Kept $it") },
        genreRows = listOf(GenreGroup("Drama", ids.map { series(it, rating = 7.0).copy(name = "Kept $it") })),
    )

    private fun VodViewModel.movieGenreIds() = movieGenreRows.value.map { row -> row.genre to row.items.map { it.id } }

    private fun VodViewModel.seriesGenreIds() = seriesGenreRows.value.map { row ->
        row.genre to row.items.map { it.id }
    }

    @Test
    fun `after a restart Movies draws the rows it last finished while it works them out again`() = testing {
        withTwoOfEach()
        graph.vodFeedSnapshots.saveMovies(profile, savedFilms(2, 3))
        val films = TestGraph.Held().also { heldFilms = it }
        val vod = testGraph.track(VodViewModel(app, graph))
        val built = vod.loadHomeFeeds()

        try {
            filmsPicking.await()
            assertThat(vod.recommendedMovies.value.map { it.name }).containsExactly("Kept 2", "Kept 3").inOrder()
            assertThat(vod.movieGenreIds()).containsExactly("Drama" to listOf(2L, 3L))
            // Not a placeholder: the rows are there to move through.
            assertThat(vod.recommendingMovies.value).isFalse()
        } finally {
            films.release()
        }
        built.join()

        assertThat(vod.recommendedMovies.value.map { it.name }).containsExactly("Movie 1", "Movie 2").inOrder()
        assertThat(vod.movieGenreRows.value).isEmpty()
    }

    @Test
    fun `after a restart Shows draws the rows it last finished while it works them out again`() = testing {
        withTwoOfEach()
        graph.vodFeedSnapshots.saveSeries(profile, savedShows(2, 3))
        val shows = TestGraph.Held().also { heldShows = it }
        val vod = testGraph.track(VodViewModel(app, graph))
        val built = vod.loadHomeFeeds(StreamKind.SERIES)

        try {
            showsPicking.await()
            assertThat(vod.recommendedSeries.value.map { it.name }).containsExactly("Kept 2", "Kept 3").inOrder()
            assertThat(vod.seriesGenreIds()).containsExactly("Drama" to listOf(2L, 3L))
            assertThat(vod.recommendingSeries.value).isFalse()
        } finally {
            shows.release()
        }
        built.join()

        assertThat(vod.recommendedSeries.value.map { it.name }).containsExactly("Series 1", "Series 2").inOrder()
    }

    @Test
    fun `a film started since the rows were kept isn't drawn in any of them`() = testing {
        withTwoOfEach()
        graph.vodFeedSnapshots.saveMovies(profile, savedFilms(1, 2))
        start("movie:1")
        val films = TestGraph.Held().also { heldFilms = it }
        val vod = testGraph.track(VodViewModel(app, graph))
        val built = vod.loadHomeFeeds()

        try {
            filmsPicking.await()
            assertThat(vod.recommendedMovieIds()).containsExactly(2L)
            assertThat(vod.movieGenreIds()).containsExactly("Drama" to listOf(2L))
        } finally {
            films.release()
        }
        built.join()
    }

    @Test
    fun `a show started or taken out of Continue Watching since the rows were kept isn't drawn`() = testing {
        withTwoOfEach()
        graph.database.series().upsertAll(listOf(series(3, rating = 7.0)))
        graph.database.episodes().upsertAll(listOf(episodeOf(2)))
        graph.vodFeedSnapshots.saveSeries(profile, savedShows(1, 2, 3))
        start("ep:1")
        start("ep:2")
        graph.viewerLibrary.marks.markUnwatched("ep:2")
        graph.viewerLibrary.marks.removeFromContinueWatching(ContinueWatchingCard.Series(episodeOf(2), progress = null))
        val shows = TestGraph.Held().also { heldShows = it }
        val vod = testGraph.track(VodViewModel(app, graph))
        val built = vod.loadHomeFeeds(StreamKind.SERIES)

        try {
            showsPicking.await()
            assertThat(vod.recommendedSeriesIds()).containsExactly(3L)
            assertThat(vod.seriesGenreIds()).containsExactly("Drama" to listOf(3L))
        } finally {
            shows.release()
        }
        built.join()
    }

    @Test
    fun `another Profile's kept rows are never drawn`() = testing {
        withTwoOfEach()
        graph.vodFeedSnapshots.saveMovies(OTHER_PROFILE, savedFilms(2, 3, forProfile = OTHER_PROFILE))
        val films = TestGraph.Held().also { heldFilms = it }
        val vod = testGraph.track(VodViewModel(app, graph))
        val built = vod.loadHomeFeeds()

        try {
            filmsPicking.await()
            assertThat(vod.recommendedMovies.value).isEmpty()
            assertThat(vod.recommendingMovies.value).isTrue()
        } finally {
            films.release()
        }
        built.join()
    }

    @Test
    fun `finished rows are kept for the next start`() = testing {
        val vod = openWithTwoMovies()

        val kept = checkNotNull(graph.vodFeedSnapshots.readMovies(profile))
        assertThat(kept.recommended.map { it.id }).isEqualTo(vod.recommendedMovieIds())
    }

    // Built from what they'd be built from now, so building them again would give the same rows.
    @Test
    fun `rows kept from what's unchanged since aren't worked out again`() = testing {
        withTwoOfEach()
        val unchanged = VodFeedsKey(
            profile,
            catalogue = graph.catalogRepository.movieFingerprint(),
            started = graph.viewerLibrary.history.startedMovieIds(profile),
            recent = graph.viewerLibrary.history.recentMovieIds(profile),
        )
        graph.vodFeedSnapshots.saveMovies(profile, savedFilms(2, 1).copy(key = unchanged))
        val vod = testGraph.track(VodViewModel(app, graph))

        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedMovies.value.map { it.name }).containsExactly("Kept 2", "Kept 1").inOrder()
        assertThat(vod.recommendingMovies.value).isFalse()
        assertThat(libraryReads().first).isEqualTo(0)
    }

    @Test
    fun `Shows' rows kept from what's unchanged since aren't worked out again`() = testing {
        withTwoOfEach()
        graph.database.episodes().upsertAll(listOf(episodeOf(2)))
        start("ep:1")
        start("ep:2")
        graph.viewerLibrary.marks.markUnwatched("ep:2")
        graph.viewerLibrary.marks.removeFromContinueWatching(ContinueWatchingCard.Series(episodeOf(2), progress = null))
        val history = graph.viewerLibrary.history
        val unchanged = VodFeedsKey(
            profile,
            catalogue = graph.catalogRepository.seriesFingerprint(),
            started = history.startedSeries(profile),
            recent = history.recentSeries(profile),
            dismissed = history.dismissedSeries(profile),
        )
        // Not empty, or the key wouldn't show it survives the file with each of its parts.
        assertThat(unchanged.started).isNotEmpty()
        assertThat(unchanged.dismissed).isNotEmpty()
        graph.vodFeedSnapshots.saveSeries(profile, savedShows(3).copy(key = unchanged))
        val vod = testGraph.track(VodViewModel(app, graph))

        vod.loadHomeFeeds(StreamKind.SERIES).join()

        assertThat(vod.recommendedSeries.value.map { it.name }).containsExactly("Kept 3")
        assertThat(libraryReads().second).isEqualTo(0)
    }

    // An update can change how titles are ranked, which nothing else the rows are kept with shows.
    @Test
    fun `rows kept by another version of Settee are worked out again`() = testing {
        withTwoOfEach()
        val unchanged = VodFeedsKey(
            profile,
            catalogue = graph.catalogRepository.movieFingerprint(),
            started = graph.viewerLibrary.history.startedMovieIds(profile),
            recent = graph.viewerLibrary.history.recentMovieIds(profile),
        )
        val before = unchanged.copy(appVersion = unchanged.appVersion - 1)
        graph.vodFeedSnapshots.saveMovies(profile, savedFilms(2).copy(key = before))
        val vod = testGraph.track(VodViewModel(app, graph))

        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedMovies.value.map { it.name }).containsExactly("Movie 1", "Movie 2").inOrder()
    }

    // Every film it held has been started since, and nothing will come to take Recommended's place.
    @Test
    fun `a kept Recommended emptied since isn't left loading when nothing is worked out again`() = testing {
        withTwoOfEach()
        start("movie:1")
        val unchanged = VodFeedsKey(
            profile,
            catalogue = graph.catalogRepository.movieFingerprint(),
            started = graph.viewerLibrary.history.startedMovieIds(profile),
            recent = graph.viewerLibrary.history.recentMovieIds(profile),
        )
        graph.vodFeedSnapshots.saveMovies(profile, savedFilms(1).copy(key = unchanged))
        val vod = testGraph.track(VodViewModel(app, graph))

        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedMovies.value).isEmpty()
        assertThat(vod.recommendingMovies.value).isFalse()
    }

    // Off the main thread, as [HomeSnapshotOnStartTest]'s are: removing a provider runs in Setup's
    // model, and [TestGraph.awaitIdle] drains the main thread, which [testing] would be holding.
    @Test
    fun `removing a Profile forgets its kept rows, so a new Profile given its id never draws them`(): Unit =
        runBlocking {
            graph.database.profiles().insert(Profile(id = OTHER_PROFILE, name = "Second", createdAtMillis = 1))
            graph.vodFeedSnapshots.saveMovies(OTHER_PROFILE, savedFilms(2, forProfile = OTHER_PROFILE))
            graph.vodFeedSnapshots.saveSeries(OTHER_PROFILE, savedShows(2))

            graph.profiles.remove(OTHER_PROFILE)

            assertThat(graph.vodFeedSnapshots.readMovies(OTHER_PROFILE)).isNull()
            assertThat(graph.vodFeedSnapshots.readSeries(OTHER_PROFILE)).isNull()
        }

    @Test
    fun `removing a provider forgets every Profile's kept rows, as another can be given its row ids`() {
        runBlocking {
            graph.database.sources().insert(
                Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"),
            )
            graph.vodFeedSnapshots.saveMovies(profile, savedFilms(2))
            graph.vodFeedSnapshots.saveSeries(OTHER_PROFILE, savedShows(2))
        }
        val providers = testGraph.viewModel { SourcesViewModel(app, graph) }

        providers.delete(runBlocking { graph.database.sources().all().single() })
        testGraph.awaitIdle()

        runBlocking {
            assertThat(graph.vodFeedSnapshots.readMovies(profile)).isNull()
            assertThat(graph.vodFeedSnapshots.readSeries(OTHER_PROFILE)).isNull()
        }
    }

    private companion object {
        const val OTHER_PROFILE = 2L

        /** Longer than a test's checks take; a build held this long was never released. */
        const val HELD_SECONDS = 10L
    }
}
