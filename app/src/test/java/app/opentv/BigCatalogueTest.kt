/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.ui.VodViewModel
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.CoroutineScope
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A provider's catalogue at full size (#693): tens of thousands of films and shows with every field
 * filled as a big panel fills it. Read whole, a list of them overflowed the 2 MB cursor window many
 * times over on a Fire TV Stick, each overflow refilling the window from the start of the query. The
 * smaller tests count rows per query; only a catalogue this size shows whether a page really fits.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BigCatalogueTest {

    private val cursors = CursorRecorder()

    // At the app's own page size: what's checked is that the page the app reads fits a window.
    @get:Rule
    val testGraph = TestGraph(name = "big-catalogue-test", openHelperFactory = cursors)

    private val graph = testGraph.graph

    private fun testing(block: suspend CoroutineScope.() -> Unit) = testGraph.runOnMain(block)

    @Test
    fun `For you and More like this read a big catalogue without a cursor ever needing a second window`() = testing {
        seed()
        val drama = graph.database.movies().byId(DRAMA_FILM)!!
        val show = graph.database.series().byId(DRAMA_SHOW)!!
        cursors.clear()

        val vod = testGraph.track(VodViewModel(testGraph.app, graph))
        vod.loadHomeFeeds().join()
        val films = graph.catalogRepository.moreLikeThis(drama)
        val shows = graph.catalogRepository.moreLikeThis(show)

        // Not passing by reading nothing: the rows filled.
        assertThat(vod.recommendedMovies.value).isNotEmpty()
        assertThat(vod.recommendedSeries.value).isNotEmpty()
        assertThat(vod.movieGenreRows.value.map { it.genre }).contains("Drama")
        assertThat(vod.seriesGenreRows.value.map { it.genre }).contains("Drama")
        assertThat(films).isNotEmpty()
        assertThat(shows).isNotEmpty()

        val reads = cursors.reads()
        assertThat(reads).isNotEmpty()
        // Every cursor is windowed, so a null would be a read this check never looked at.
        val overflowed = reads.filter { it.oneWindow != true }
        assertWithMessage(overflowed.joinToString("\n") { "${it.rows} rows, oneWindow=${it.oneWindow}: ${it.sql}" })
            .that(overflowed)
            .isEmpty()
    }

    /**
     * [FILMS] films and [SHOWS] shows as a big Xtream panel lists them once their details are in: a
     * 400-character plot, stream and artwork URLs, a cast list, two or three genres, most of them
     * Drama. SQLite makes the rows itself, one statement a table: built in Kotlin and bound a row at a
     * time, 40,000 rows took six of the ten seconds [TestGraph] waits for a test's work on a laptop,
     * and over ten on a slow CI runner.
     *
     * Going round the DAOs leaves `movie_credits` and `series_credits` empty, which this test never
     * reads; a check of who's in what would need them filled.
     */
    private fun seed() {
        insertNumbered(
            "movies",
            FILMS,
            """id, sourceId, streamId, name, categoryId, posterUrl, rating, year, plot, durationSeconds,
                containerExtension, streamUrl, addedMillis, backdropUrl, `cast`, genre, tmdbId, director""",
            """i, 1, i, 'The Long Night of Film ' || i || ' (' || (1950 + i % 75) || ')', i % $CATEGORIES,
                'https://image.example.com/t/p/w600_and_h900_bestv2/poster' || i || '.jpg', (i % 100) / 10.0,
                1950 + i % 75, $PLOT_ARG, 5400 + i % 3600, 'mkv', 'http://example.com:8080/movie/u/p/' || i || '.mkv',
                $ADDED + i * $MINUTE, 'https://image.example.com/t/p/w1280/backdrop' || i || '.jpg', $CAST_ARG,
                $GENRE_CASE_SQL, $TMDB_FROM + i, 'Director ' || (i % 997)""",
        )
        insertNumbered(
            "series",
            SHOWS,
            """id, sourceId, seriesId, name, categoryId, posterUrl, rating, year, plot, addedMillis,
                backdropUrl, `cast`, genre, tmdbId""",
            """i, 1, i, 'Harbour Lights ' || i, i % $CATEGORIES,
                'https://image.example.com/t/p/w600_and_h900_bestv2/series' || i || '.jpg', (i % 100) / 10.0,
                1990 + i % 35, $PLOT_ARG, $ADDED + i * $MINUTE,
                'https://image.example.com/t/p/w1280/series-backdrop' || i || '.jpg', $CAST_ARG,
                $GENRE_CASE_SQL, $TMDB_FROM + i""",
        )
    }

    /** Rows 1 to [count] of [table], each [values] worked out for its number `i`. */
    private fun insertNumbered(table: String, count: Int, columns: String, values: String) {
        graph.database.openHelper.writableDatabase.execSQL(
            """
            WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $count)
            INSERT INTO $table ($columns)
            SELECT $values FROM n
            """,
            SEED_ARGS,
        )
    }

    private companion object {
        const val FILMS = 30_000
        const val SHOWS = 10_000
        const val CATEGORIES = 40
        const val DRAMA_FILM = 2L
        const val DRAMA_SHOW = 2L
        const val ADDED = 1_600_000_000_000L
        const val MINUTE = 60_000L
        const val TMDB_FROM = 100_000

        // Four in five share Drama, as on the owner's provider, so Drama's matches run to tens of thousands.
        val GENRES = listOf(
            "Comedy, Romance",
            "Drama, Crime",
            "Drama, Thriller, Mystery",
            "Drama|Romance",
            "Drama, History, War",
        )

        const val CAST = "Olivia Hartley, Marcus Delaney, Priya Raman, Tom Okafor, Elena Sorensen, James Whitlock"

        // 400 characters, as a provider's plot runs.
        val PLOT = (
            "A retired lighthouse keeper returns to the island town he left thirty years ago, where a " +
                "series of disappearances has the fishing community on edge. As winter storms cut the " +
                "island off from the mainland, he must confront the secrets of his own past and the " +
                "family he abandoned, while a young detective from the city tries to separate local " +
                "legend from the truth before the tide turns again. "
            ).padEnd(400, '.').take(400)

        // What both inserts bind, and where each value sits: the plot, the cast, then GENRES in order.
        val SEED_ARGS = arrayOf<Any>(PLOT, CAST, *GENRES.toTypedArray())
        const val PLOT_ARG = "?1"
        const val CAST_ARG = "?2"
        const val FIRST_GENRE_ARG = 3

        // Row i takes GENRES[i % GENRES.size].
        val GENRE_CASE_SQL = "CASE i % ${GENRES.size} " +
            GENRES.indices.joinToString(" ") { "WHEN $it THEN ?${FIRST_GENRE_ARG + it}" } + " END"
    }
}
