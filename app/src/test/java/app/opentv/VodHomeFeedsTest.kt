/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.db.MOVIE_PICKS_PAGE
import app.opentv.data.db.SERIES_PICKS_PAGE
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.StreamKind
import app.opentv.data.repo.ContinueWatchingCard
import app.opentv.ui.VodViewModel
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Plain Application: OpenTvApp schedules WorkManager on start, which the view model doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VodHomeFeedsTest {

    // Every statement the database runs, logged as it runs, from whichever thread runs it.
    private val statements: MutableList<String> = Collections.synchronizedList(mutableListOf())

    // And every query's cursor, with how many rows it returned.
    private val cursors = CursorRecorder()

    // Its own settings, so a Profile switched here isn't still active in the next test, and its own
    // database, so its statements can be counted. A small page, so a few hundred titles take several.
    @get:Rule
    val testGraph = TestGraph(
        name = "vod-home-feeds-test",
        statements = { sql ->
            statements += sql.trim()
            if (sql.trim() == bound(MOVIE_PICKS_PAGE)) heldFilms?.await(HELD_SECONDS)
        },
        cataloguePageSize = PAGE,
        openHelperFactory = cursors,
    )

    // Set to hold the films' build at its first page, on the thread reading it, until released.
    @Volatile private var heldFilms: TestGraph.Held? = null

    private val app = testGraph.app
    private val graph = testGraph.graph

    /** A test's steps on the main thread, as Movies and Shows take them; see [TestGraph.runOnMain]. */
    private fun testing(block: suspend CoroutineScope.() -> Unit) = testGraph.runOnMain(block)

    private fun movie(id: Long, rating: Double, genre: String? = null) = Movie(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = "Movie $id",
        categoryId = null,
        posterUrl = null,
        rating = rating,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mp4",
        streamUrl = "",
        genre = genre,
    )

    private fun series(id: Long, rating: Double, genre: String? = null) = Series(
        id = id,
        sourceId = 1,
        seriesId = "$id",
        name = "Series $id",
        categoryId = null,
        posterUrl = null,
        rating = rating,
        year = null,
        plot = null,
        genre = genre,
    )

    private fun episodeOf(seriesId: Long) =
        testEpisode(1, 1).copy(id = seriesId, seriesId = "$seriesId", episodeId = "$seriesId")

    private suspend fun openWithTwoMovies() = testGraph.track(VodViewModel(app, graph)).also {
        graph.database.movies().upsertAll(listOf(movie(1, rating = 9.0), movie(2, rating = 8.0)))
        it.loadHomeFeeds().join()
    }

    private suspend fun openWithTwoSeries() = testGraph.track(VodViewModel(app, graph)).also {
        graph.database.series().upsertAll(listOf(series(1, rating = 9.0), series(2, rating = 8.0)))
        graph.database.episodes().upsertAll(listOf(episodeOf(1)))
        it.loadHomeFeeds().join()
    }

    private fun VodViewModel.recommendedMovieIds() = recommendedMovies.value.map { it.id }

    private fun VodViewModel.recommendedSeriesIds() = recommendedSeries.value.map { it.id }

    private suspend fun withTwoOfEach() {
        graph.database.movies().upsertAll(listOf(movie(1, rating = 9.0), movie(2, rating = 8.0)))
        graph.database.series().upsertAll(listOf(series(1, rating = 9.0), series(2, rating = 8.0)))
        graph.database.episodes().upsertAll(listOf(episodeOf(1)))
    }

    /**
     * How many pages of the movie library, and of the series library, have been read: as many as
     * times read, in a test whose library fits a page.
     */
    private fun libraryReads() =
        statements.count { it == bound(MOVIE_PICKS_PAGE) } to statements.count { it == bound(SERIES_PICKS_PAGE) }

    /** [sql] as the statement log hears it, its arguments bound. */
    private fun bound(sql: String) = sql.trim().replace(Regex(":\\w+"), "?")

    /** Waits until Recommended's movies are [ids]: a Profile switch rebuilds the rows on its own. */
    private suspend fun VodViewModel.awaitRecommendedMovies(vararg ids: Long) =
        recommendedMovies.first { row -> row.map { it.id } == ids.toList() }

    // Home is still drawing when the app's one model is built, and Movies and Shows may be off. Each
    // kind's rows are built one build at a time, so once Movies' own build of both has finished, any
    // read that building the model or switching Profile started has finished too.
    @Test
    fun `nothing reads either library until Movies or Shows opens, whatever Profile is switched to`() = testing {
        withTwoOfEach()
        graph.viewerLibrary.recordProgress("movie:1", positionMillis = 600_000, durationMillis = 2_400_000)
        val vod = testGraph.track(VodViewModel(app, graph))
        graph.settings.setActiveProfile(OTHER_PROFILE)
        assertThat(vod.recommendingMovies.value).isTrue()
        assertThat(vod.recommendingSeries.value).isTrue()

        vod.loadHomeFeeds().join()

        assertThat(libraryReads()).isEqualTo(1 to 1)
        // Built for the Profile active by then, who hasn't started movie 1.
        assertThat(vod.recommendedMovieIds()).containsExactly(1L, 2L).inOrder()
    }

    // On a big provider the films take seconds to rank, and Shows waited for them before working
    // out its own rows, however few shows there were (#506).
    @Test
    fun `Shows fills its rows while Movies' are still being worked out`() = testing {
        withTwoOfEach()
        val vod = testGraph.track(VodViewModel(app, graph))
        val films = TestGraph.Held().also { heldFilms = it }
        val movies = vod.loadHomeFeeds()

        try {
            vod.loadHomeFeeds(StreamKind.SERIES)
            vod.recommendingSeries.first { !it }

            assertThat(vod.recommendedSeriesIds()).containsExactly(1L, 2L).inOrder()
            assertThat(vod.recommendingMovies.value).isTrue()
        } finally {
            films.release()
        }
        movies.join()
        assertThat(vod.recommendedMovieIds()).containsExactly(1L, 2L).inOrder()
    }

    // The rows rebuilt for another Profile, or after a first-open download, come in the open tab's
    // order too, or Shows would again wait behind the films.
    @Test
    fun `switching Profile on Shows rebuilds its rows while Movies' are still being worked out`() = testing {
        withTwoOfEach()
        graph.viewerLibrary.recordProgress("ep:1", positionMillis = 600_000, durationMillis = 2_400_000)
        val vod = testGraph.track(VodViewModel(app, graph))
        vod.loadHomeFeeds(StreamKind.SERIES).join()
        assertThat(vod.recommendedSeriesIds()).containsExactly(2L)
        val films = TestGraph.Held().also { heldFilms = it }

        try {
            graph.settings.setActiveProfile(OTHER_PROFILE)
            vod.recommendedSeries.first { row -> row.map { it.id } == listOf(1L, 2L) }
        } finally {
            films.release()
        }
        vod.awaitRecommendedMovies(1L, 2L)
    }

    @Test
    fun `switching Profile once Movies has opened rebuilds the rows for the new Profile`() = testing {
        withTwoOfEach()
        graph.viewerLibrary.recordProgress("movie:1", positionMillis = 600_000, durationMillis = 2_400_000)
        val vod = testGraph.track(VodViewModel(app, graph))
        vod.loadHomeFeeds().join()
        assertThat(vod.recommendedMovieIds()).containsExactly(2L)

        graph.settings.setActiveProfile(OTHER_PROFILE)

        vod.awaitRecommendedMovies(1L, 2L)
    }

    @Test
    fun `a movie the Profile has started is gone from Recommended the next time Movies opens`() = testing {
        val vod = openWithTwoMovies()
        assertThat(vod.recommendedMovieIds()).containsExactly(1L, 2L).inOrder()

        graph.viewerLibrary.recordProgress("movie:1", positionMillis = 600_000, durationMillis = 2_400_000)
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedMovieIds()).containsExactly(2L)
    }

    @Test
    fun `Recommended lists a film once, and one started in any Version is gone in all of them`() = testing {
        graph.database.movies().upsertAll(
            listOf(movie(1, 9.0).copy(tmdbId = "8363"), movie(2, 9.0).copy(tmdbId = "8363"), movie(3, 8.0)),
        )
        val vod = testGraph.track(VodViewModel(app, graph))
        vod.loadHomeFeeds().join()
        assertThat(vod.recommendedMovieIds()).hasSize(2)

        graph.viewerLibrary.recordProgress("movie:2", positionMillis = 600_000, durationMillis = 2_400_000)
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedMovieIds()).containsExactly(3L)
    }

    @Test
    fun `a series the Profile has started is gone from Recommended the next time Shows opens`() = testing {
        val vod = openWithTwoSeries()
        assertThat(vod.recommendedSeriesIds()).containsExactly(1L, 2L).inOrder()

        graph.viewerLibrary.recordProgress("ep:1", positionMillis = 600_000, durationMillis = 2_400_000)
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedSeriesIds()).containsExactly(2L)
    }

    @Test
    fun `a series removed from Continue Watching with no progress left is gone the next time Shows opens`() = testing {
        val vod = openWithTwoSeries()
        graph.viewerLibrary.recordProgress("ep:1", positionMillis = 600_000, durationMillis = 2_400_000)
        graph.viewerLibrary.marks.markUnwatched("ep:1")
        vod.loadHomeFeeds().join()
        assertThat(vod.recommendedSeriesIds()).containsExactly(1L, 2L).inOrder()

        graph.viewerLibrary.marks.removeFromContinueWatching(
            ContinueWatchingCard.Series(episodeOf(1), progress = null),
        )
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedSeriesIds()).containsExactly(2L)
    }

    // A new name isn't something the rows are ranked by, so it only shows if the library was read again.
    @Test
    fun `reopening with nothing changed doesn't read the library again`() = testing {
        val vod = openWithTwoSeries()
        graph.database.movies().upsertAll(listOf(movie(1, rating = 9.0), movie(2, rating = 8.0)))
        vod.loadHomeFeeds().join()

        graph.database.movies().upsertAll(listOf(movie(1, rating = 9.0).copy(name = "Renamed")))
        graph.database.series().upsertAll(listOf(series(1, rating = 9.0).copy(name = "Renamed")))
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedMovies.value.map { it.name }).containsExactly("Movie 1", "Movie 2").inOrder()
        assertThat(vod.recommendedSeries.value.map { it.name }).containsExactly("Series 1", "Series 2").inOrder()
    }

    @Test
    fun `Recommended follows a refresh that swaps titles and leaves the catalogue the same size`() = testing {
        val vod = openWithTwoSeries()

        graph.database.series().deleteForSource(1)
        graph.database.series().upsertAll(listOf(series(3, rating = 9.0), series(4, rating = 8.0)))
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedSeriesIds()).containsExactly(3L, 4L).inOrder()
    }

    @Test
    fun `Recommended follows a rating filled in later`() = testing {
        val vod = openWithTwoSeries()

        graph.database.series().upsertAll(listOf(series(2, rating = 9.4)))
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedSeriesIds()).containsExactly(2L, 1L).inOrder()
    }

    @Test
    fun `the genre rows follow a genre filled in later`() = testing {
        val vod = openWithTwoSeries()

        graph.database.series().upsertAll((3L..10L).map { series(it, rating = 8.0, genre = "Drama") })
        vod.loadHomeFeeds().join()

        assertThat(vod.seriesGenreRows.value.map { it.genre }).containsExactly("Drama")
    }

    @Test
    fun `starting a movie doesn't read the series library again`() = testing {
        val vod = openWithTwoSeries()
        graph.database.movies().upsertAll(listOf(movie(1, rating = 9.0), movie(2, rating = 8.0)))
        vod.loadHomeFeeds().join()

        graph.database.series().upsertAll(listOf(series(1, rating = 9.0).copy(name = "Renamed")))
        graph.viewerLibrary.recordProgress("movie:1", positionMillis = 600_000, durationMillis = 2_400_000)
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedMovieIds()).containsExactly(2L)
        assertThat(vod.recommendedSeries.value.map { it.name }).containsExactly("Series 1", "Series 2").inOrder()
    }

    /** [count] movies of [genre], their ids from [from]. */
    private fun movies(genre: String, from: Long, count: Int = 9) =
        (from until from + count).map { movie(it, rating = 7.0, genre = genre) }

    @Test
    fun `a movie the Profile has started is gone from its genre row the next time Movies opens`() = testing {
        val vod = testGraph.track(VodViewModel(app, graph))
        graph.database.movies().upsertAll(movies("Drama", from = 1))
        vod.loadHomeFeeds().join()

        graph.viewerLibrary.recordProgress("movie:1", positionMillis = 600_000, durationMillis = 2_400_000)
        vod.loadHomeFeeds().join()

        assertThat(vod.movieGenreRows.value.single().items.map { it.id }).doesNotContain(1L)
    }

    @Test
    fun `the genre of the movie watched last moves to the top of the genre rows`() = testing {
        val vod = testGraph.track(VodViewModel(app, graph))
        graph.database.movies().upsertAll(movies("Drama", from = 100, count = 10) + movies("Comedy", from = 1))
        vod.loadHomeFeeds().join()
        assertThat(vod.movieGenreRows.value.map { it.genre }).containsExactly("Drama", "Comedy").inOrder()

        graph.viewerLibrary.recordProgress("movie:1", positionMillis = 600_000, durationMillis = 2_400_000)
        vod.loadHomeFeeds().join()

        assertThat(vod.movieGenreRows.value.map { it.genre }).containsExactly("Comedy", "Drama").inOrder()
    }

    @Test
    fun `the genre of the show watched last moves to the top of the genre rows`() = testing {
        val vod = testGraph.track(VodViewModel(app, graph))
        graph.database.series().upsertAll(
            (100L..109L).map { series(it, rating = 7.0, genre = "Drama") } +
                (1L..9L).map { series(it, rating = 7.0, genre = "Comedy") },
        )
        graph.database.episodes().upsertAll(listOf(episodeOf(1)))
        vod.loadHomeFeeds().join()

        graph.viewerLibrary.recordProgress("ep:1", positionMillis = 600_000, durationMillis = 2_400_000)
        vod.loadHomeFeeds().join()

        assertThat(vod.seriesGenreRows.value.map { it.genre }).containsExactly("Comedy", "Drama").inOrder()
    }

    // The new rating only arrives with the scan, so the row seen without the title and in its old
    // order can only have been drawn before the scan finished.
    @Test
    fun `a started series leaves Recommended before the library has been read again`() = testing {
        val vod = openWithTwoSeries()
        graph.database.series().upsertAll(listOf(series(3, rating = 7.0)))
        vod.loadHomeFeeds().join()
        val seen = mutableListOf<List<Long>>()
        // Unconfined, so it hears every value as it's set, as the screen's frames would.
        testGraph.launch {
            withContext(Dispatchers.Unconfined) { vod.recommendedSeries.collect { row -> seen += row.map { it.id } } }
        }

        graph.database.series().upsertAll(listOf(series(3, rating = 9.4)))
        graph.viewerLibrary.recordProgress("ep:1", positionMillis = 600_000, durationMillis = 2_400_000)
        vod.loadHomeFeeds().join()

        assertThat(seen).containsExactly(listOf(1L, 2L, 3L), listOf(2L, 3L), listOf(3L, 2L)).inOrder()
    }

    @Test
    fun `Recommended follows the catalogue when its size changes`() = testing {
        val vod = openWithTwoSeries()

        graph.database.series().upsertAll(listOf(series(3, rating = 9.4)))
        vod.loadHomeFeeds().join()

        assertThat(vod.recommendedSeriesIds()).containsExactly(3L, 1L, 2L).inOrder()
    }

    // ---- A catalogue of several pages (#693) ----------------------------------------------------

    /**
     * [films] films and [shows] shows over several pages, with what makes ranking them interesting:
     * genres written either way, missing and repeated, ratings that don't count and ratings that tie,
     * import dates shared by a batch, a genre too small for a row, and titles in two or three Versions.
     * All added long enough ago that how new they are doesn't count.
     */
    private suspend fun seedCatalogue(films: Int = 300, shows: Int = 200) {
        val random = java.util.Random(693)
        val genres = listOf("Drama", "Comedy", "Crime", "Thriller", "Horror", "Western", "Documentary", "Romance")
        val ratings = listOf(null, 0.0, 5.5, 6.0, 7.0, 7.0, 7.5, 8.0, 8.0, 9.6, 10.0)
        fun genreOf(i: Int): String? = when {
            i % 37 == 0 -> null
            i % 41 == 0 -> " , "
            i % 53 == 0 -> "Musical"
            else -> List(1 + random.nextInt(3)) { genres[random.nextInt(genres.size)] }
                .joinToString(if (random.nextBoolean()) ", " else "|")
        }
        fun versionOf(i: Int): String? = if (i % 10 < 3) "t${i / 10}" else null
        graph.database.movies().upsertAll(
            (1..films).map { i ->
                movie(i.toLong(), rating = 0.0, genre = genreOf(i)).copy(
                    rating = ratings[random.nextInt(ratings.size)],
                    addedMillis = OLD + DAY * random.nextInt(6),
                    tmdbId = versionOf(i),
                )
            },
        )
        graph.database.series().upsertAll(
            (1..shows).map { i ->
                series(i.toLong(), rating = 0.0, genre = genreOf(i)).copy(
                    rating = ratings[random.nextInt(ratings.size)],
                    addedMillis = OLD + DAY * random.nextInt(6),
                    tmdbId = versionOf(i),
                )
            },
        )
    }

    /**
     * Movies and Shows opened over [seedCatalogue], once the Profile has started a few of each, some
     * in a Version older than its title's newest, and taken one show out of Continue Watching.
     */
    private suspend fun openOverSeveralPages(): VodViewModel {
        seedCatalogue()
        listOf(4L, 12L, 77L, 150L).forEach { start("movie:$it") }
        graph.database.episodes().upsertAll(listOf(5L, 21L, 88L, 160L).map(::episodeOf))
        listOf(5L, 21L, 88L, 160L).forEach { start("ep:$it") }
        graph.viewerLibrary.marks.markUnwatched("ep:160")
        graph.viewerLibrary.marks.removeFromContinueWatching(
            ContinueWatchingCard.Series(episodeOf(160), progress = null),
        )
        graph.titleIndex.movies.filterNotNull().first()
        graph.titleIndex.series.filterNotNull().first()
        val vod = testGraph.track(VodViewModel(app, graph))
        cursors.clear()
        vod.loadHomeFeeds().join()
        return vod
    }

    private suspend fun start(mediaKey: String) =
        graph.viewerLibrary.recordProgress(mediaKey, positionMillis = 600_000, durationMillis = 2_400_000)

    @Test
    fun `building the rows never reads more than a page of titles at once`() = testing {
        openOverSeveralPages()

        val biggest = cursors.reads().maxBy { it.rows }
        assertWithMessage(biggest.sql).that(biggest.rows).isAtMost(PAGE)
    }

    @Test
    fun `the rows built a page at a time are the ones the whole catalogue gives`() = testing {
        val vod = openOverSeveralPages()
        val history = graph.viewerLibrary.history

        val films = graph.database.everyMovie(graph.dispatchers.io).map {
            Ranked(it.id, it.tmdbId ?: "row ${it.id}", it.genre, it.rating, it.addedMillis)
        }
        val movies = expectedFeeds(
            films,
            started = history.startedMovieIds(1),
            dismissed = emptySet(),
            recent = history.recentMovieIds(1),
        )
        assertThat(vod.recommendedMovieIds()).containsExactlyElementsIn(movies.recommended).inOrder()
        assertThat(vod.movieGenreRows.value.map { row -> row.genre to row.items.map { it.id } })
            .containsExactlyElementsIn(movies.genreRows).inOrder()

        val shows = graph.database.everySeries(graph.dispatchers.io).map {
            Ranked(it.id, it.tmdbId ?: "row ${it.id}", it.genre, it.rating, it.addedMillis)
        }
        val series = expectedFeeds(
            shows,
            started = history.startedSeries(1).map { it.seriesId.toLong() }.toSet(),
            dismissed = history.dismissedSeries(1).map { it.seriesId.toLong() }.toSet(),
            recent = history.recentSeries(1).map { it.seriesId.toLong() },
        )
        assertThat(vod.recommendedSeriesIds()).containsExactlyElementsIn(series.recommended).inOrder()
        assertThat(vod.seriesGenreRows.value.map { row -> row.genre to row.items.map { it.id } })
            .containsExactlyElementsIn(series.genreRows).inOrder()
        // Not equal by being empty: the catalogue fills the rows.
        assertThat(movies.recommended).hasSize(30)
        assertThat(series.genreRows.size).isAtLeast(5)
    }

    /** What ranking reads of a row; [title] is the same for each of a title's Versions. */
    private class Ranked(val id: Long, val title: String, val genre: String?, val rating: Double?, val added: Long)

    private class Expected(val recommended: List<Long>, val genreRows: List<Pair<String, List<Long>>>)

    /**
     * For you's rows as #181 and ADR 0007 describe them, worked out the slow way from every row at once.
     * A show's provider id is its row id here, so ids stand in for the shows' refs.
     *
     * A reference written here, as the code it mirrors is gone: `recommendFrom` and `genreRowsFrom` in
     * `Ranking.kt`, which ranked every row read at once, until #693 deleted them for
     * [app.opentv.data.repo.ForYouFold]. Checked against those on origin/main when #693 was written:
     * the same rows from the same seeded catalogue. Keep it the slow, obvious way, rather than sharing
     * code with the fold it checks.
     */
    private fun expectedFeeds(
        rows: List<Ranked>,
        started: Set<Long>,
        dismissed: Set<Long>,
        recent: List<Long>,
    ): Expected {
        fun genresOf(title: Ranked) =
            title.genre.orEmpty().split(',', '|').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        fun scoreOf(title: Ranked) = title.rating?.takeIf { it > 0.0 && it < 9.5 } ?: 6.0

        // A Version started or dismissed counts for every Version of its title.
        fun acrossVersions(ids: Set<Long>): Set<Long> {
            val marked = rows.filter { it.id in ids }.map { it.title }.toSet()
            return ids + rows.filter { it.title in marked }.map { it.id }
        }
        val startedAll = acrossVersions(started)
        val dismissedAll = acrossVersions(dismissed)
        // Each title once: its newest Version, the first saved of those added together.
        val titles = rows.sortedWith(compareByDescending<Ranked> { it.added }.thenBy { it.id }).distinctBy { it.title }
        val best = compareByDescending<Ranked> { scoreOf(it) }.thenByDescending { it.added }.thenBy { it.id }
        val candidates = titles.filterNot { it.id in startedAll || it.id in dismissedAll }

        val affinity = titles.filter { it.id in startedAll && it.id !in dismissedAll }
            .flatMap(::genresOf)
            .groupingBy { it }
            .eachCount()
        val topRated = candidates.sortedWith(best).take(30)
        val recommended = if (affinity.isEmpty()) {
            topRated
        } else {
            candidates.map { it to genresOf(it).sumOf { genre -> affinity[genre] ?: 0 } }
                .filter { it.second > 0 }
                .sortedWith(compareByDescending<Pair<Ranked, Int>> { it.second }.thenBy(best) { it.first })
                .take(30)
                .map { it.first }
                .ifEmpty { topRated }
        }

        val byGenre = candidates.flatMap { title -> genresOf(title).map { it to title } }
            .groupBy({ it.first }, { it.second })
            .filterValues { it.size >= 8 }
        val leading = recent.filterNot { it in dismissedAll }
            .mapNotNull { id -> titles.find { it.id == id } }
            .flatMap(::genresOf)
            .filter { it in byGenre }
        val others = byGenre.entries
            .sortedWith(compareByDescending<Map.Entry<String, List<Ranked>>> { it.value.size }.thenBy { it.key })
            .map { it.key }
        val genreRows = (leading + others).distinct()
            .map { genre -> genre to byGenre.getValue(genre).sortedWith(best).take(20).map { it.id } }
        return Expected(recommended.map { it.id }, genreRows)
    }

    private companion object {
        const val OTHER_PROFILE = 2L

        /** How many titles a read returns at most here, so a few hundred take several pages. */
        const val PAGE = 50

        /** Longer than a test's checks take; a films' build held this long was never released. */
        const val HELD_SECONDS = 10L

        /** Long enough ago that no title counts as new. */
        const val OLD = 1_000_000_000L

        const val DAY = 86_400_000L
    }
}
