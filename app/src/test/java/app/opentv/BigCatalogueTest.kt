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
     * time, 40,000 rows took six of the drain's ten seconds on a laptop and over ten on a slow CI runner.
     */
    private fun seed() {
        val db = graph.database.openHelper.writableDatabase
        db.execSQL(
            """
            WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $FILMS)
            INSERT INTO movies (id, sourceId, streamId, name, categoryId, posterUrl, rating, year, plot,
                durationSeconds, containerExtension, streamUrl, addedMillis, backdropUrl, `cast`, genre,
                tmdbId, director)
            SELECT i, 1, i, 'The Long Night of Film ' || i || ' (' || (1950 + i % 75) || ')', i % $CATEGORIES,
                'https://image.example.com/t/p/w600_and_h900_bestv2/poster' || i || '.jpg', (i % 100) / 10.0,
                1950 + i % 75, ?1, 5400 + i % 3600, 'mkv', 'http://example.com:8080/movie/u/p/' || i || '.mkv',
                $ADDED + i * $MINUTE, 'https://image.example.com/t/p/w1280/backdrop' || i || '.jpg', ?2,
                $GENRE_OF_I, $TMDB_FROM + i, 'Director ' || (i % 997)
            FROM n
            """,
            arrayOf<Any>(PLOT, CAST, *GENRES.toTypedArray()),
        )
        db.execSQL(
            """
            WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $SHOWS)
            INSERT INTO series (id, sourceId, seriesId, name, categoryId, posterUrl, rating, year, plot,
                addedMillis, backdropUrl, `cast`, genre, tmdbId)
            SELECT i, 1, i, 'Harbour Lights ' || i, i % $CATEGORIES,
                'https://image.example.com/t/p/w600_and_h900_bestv2/series' || i || '.jpg', (i % 100) / 10.0,
                1990 + i % 35, ?1, $ADDED + i * $MINUTE,
                'https://image.example.com/t/p/w1280/series-backdrop' || i || '.jpg', ?2, $GENRE_OF_I,
                $TMDB_FROM + i
            FROM n
            """,
            arrayOf<Any>(PLOT, CAST, *GENRES.toTypedArray()),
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

        // Row i takes GENRES[i % 5], bound as ?3 to ?7.
        val GENRE_OF_I = "CASE i % ${GENRES.size} " +
            GENRES.indices.joinToString(" ") { "WHEN $it THEN ?${it + 3}" } + " END"

        const val CAST = "Olivia Hartley, Marcus Delaney, Priya Raman, Tom Okafor, Elena Sorensen, James Whitlock"

        // 400 characters, as a provider's plot runs.
        val PLOT = (
            "A retired lighthouse keeper returns to the island town he left thirty years ago, where a " +
                "series of disappearances has the fishing community on edge. As winter storms cut the " +
                "island off from the mainland, he must confront the secrets of his own past and the " +
                "family he abandoned, while a young detective from the city tries to separate local " +
                "legend from the truth before the tide turns again. "
            ).padEnd(400, '.').take(400)
    }
}
