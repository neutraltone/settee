/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The films a film's page offers under More like this, and the shows a show's page offers. */
// Plain Application: OpenTvApp schedules WorkManager on start, which the database doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MoreLikeThisTest {

    private val test = TestCatalog(ApplicationProvider.getApplicationContext())
    private val db = test.db

    @After
    fun close() {
        test.close()
    }

    private fun movie(
        name: String,
        genre: String? = null,
        rating: Double? = null,
        sourceId: Long = 1,
        tmdbId: String? = null,
    ) = Movie(
        sourceId = sourceId,
        streamId = name,
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = rating,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mp4",
        streamUrl = "",
        genre = genre,
        tmdbId = tmdbId,
    )

    /** [this], with the TMDB ids TMDB recommends for it stored, in its order. */
    private fun Movie.recommending(ids: String) = copy(tmdbRecommendations = ids)

    private fun Series.recommending(ids: String) = copy(tmdbRecommendations = ids)

    private suspend fun stored(name: String) = db.movies().all().single { it.name == name }

    @Test
    fun `films sharing the film's genre come first, best-rated first, and never the film itself`() = testing {
        db.movies().upsertAll(
            listOf(
                movie("The Quiet Road", genre = "Drama, Road", rating = 7.0),
                movie("Long Night", genre = "Drama", rating = 6.0),
                movie("Harbour Lights", genre = "Romance, Drama", rating = 8.5),
                movie("Laser Squad", genre = "Action", rating = 9.9),
            ),
        )

        val similar = test.catalog.moreLikeThis(stored("The Quiet Road"))

        assertThat(similar.map { it.name }).containsExactly("Harbour Lights", "Long Night").inOrder()
    }

    @Test
    fun `a film from the same provider comes before a better-rated one from another`() = testing {
        db.movies().upsertAll(
            listOf(
                movie("The Quiet Road", genre = "Drama"),
                movie("Elsewhere", genre = "Drama", rating = 9.0, sourceId = 2),
                movie("Here", genre = "Drama", rating = 5.0),
            ),
        )

        val similar = test.catalog.moreLikeThis(stored("The Quiet Road"))

        assertThat(similar.map { it.name }).containsExactly("Here", "Elsewhere").inOrder()
    }

    @Test
    fun `a film with no genre is offered others from its category, best-rated first`() = testing {
        db.movies().upsertAll(
            listOf(
                movie("Untitled").copy(categoryId = "7"),
                movie("Same shelf", rating = 6.0).copy(categoryId = "7"),
                movie("Same shelf, better", rating = 8.0).copy(categoryId = "7"),
                movie("Other shelf", rating = 9.0).copy(categoryId = "9"),
            ),
        )

        val similar = test.catalog.moreLikeThis(stored("Untitled"))

        assertThat(similar.map { it.name }).containsExactly("Same shelf, better", "Same shelf").inOrder()
    }

    @Test
    fun `a 10 out of 10 counts as average, since it's nearly always a handful of votes`() = testing {
        db.movies().upsertAll(
            listOf(
                movie("The Quiet Road", genre = "Drama"),
                movie("Perfect Ten", genre = "Drama", rating = 10.0),
                movie("Solid", genre = "Drama", rating = 7.5),
                movie("Unrated", genre = "Drama"),
            ),
        )

        val similar = test.catalog.moreLikeThis(stored("The Quiet Road"))

        assertThat(similar.first().name).isEqualTo("Solid")
    }

    @Test
    fun `a film the provider added lately gets a lift over an older, slightly better-rated one`() = testing {
        val now = 365 * 86_400_000L
        db.movies().upsertAll(
            listOf(
                movie("The Quiet Road", genre = "Drama"),
                movie("Older", genre = "Drama", rating = 7.5),
                movie("Fresh", genre = "Drama", rating = 6.5).copy(addedMillis = now),
            ),
        )

        val similar = test.catalog.moreLikeThis(stored("The Quiet Road"), now = now)

        assertThat(similar.map { it.name }).containsExactly("Fresh", "Older").inOrder()
    }

    @Test
    fun `a film sharing more of the film's genres comes before one sharing fewer`() = testing {
        db.movies().upsertAll(
            listOf(
                movie("The Quiet Road", genre = "Drama, Crime"),
                movie("Just drama", genre = "Drama", rating = 8.0),
                movie("Crime drama", genre = "Crime|Drama", rating = 6.0),
                movie("Just crime", genre = "Crime", rating = 9.0),
            ),
        )

        val similar = test.catalog.moreLikeThis(stored("The Quiet Road"))

        assertThat(similar.first().name).isEqualTo("Crime drama")
        assertThat(similar.map { it.name }).containsAtLeast("Just drama", "Just crime")
    }

    @Test
    fun `a genre only matches whole, so Drama doesn't bring in Melodrama`() = testing {
        db.movies().upsertAll(
            listOf(
                movie("The Quiet Road", genre = "Drama"),
                movie("Weepie", genre = "Melodrama", rating = 8.0),
                movie("Long Night", genre = "Drama", rating = 6.0),
            ),
        )

        val similar = test.catalog.moreLikeThis(stored("The Quiet Road"))

        assertThat(similar.map { it.name }).containsExactly("Long Night")
    }

    // ---- TMDB's recommendations -----------------------------------------------------------------

    @Test
    fun `with TMDB's recommendations, the films it recommends come first, its own provider's, then TMDB's order`() =
        testing {
            val catalog = test.catalogWithTmdb()
            db.movies().upsertAll(
                listOf(
                    movie("The Quiet Road", genre = "Drama", tmdbId = "1").recommending("30,10,20"),
                    movie("Ten", tmdbId = "10"),
                    movie("Twenty", tmdbId = "20", rating = 9.0),
                    movie("Thirty, elsewhere", tmdbId = "30", sourceId = 2),
                    movie("Long Night", genre = "Drama", rating = 9.5),
                ),
            )

            val similar = catalog.moreLikeThis(stored("The Quiet Road"))

            assertThat(similar.map { it.name })
                .containsExactly("Ten", "Twenty", "Thirty, elsewhere", "Long Night").inOrder()
        }

    @Test
    fun `when TMDB's recommendations match fewer films than the row holds, genre matches fill it, none twice`() =
        testing {
            val catalog = test.catalogWithTmdb()
            db.movies().upsertAll(
                listOf(
                    movie("The Quiet Road", genre = "Drama", tmdbId = "1").recommending("10,99"),
                    movie("Ten", genre = "Drama", tmdbId = "10"),
                    movie("Long Night", genre = "Drama", rating = 6.0),
                    movie("Harbour Lights", genre = "Drama", rating = 8.0),
                ),
            )

            val similar = catalog.moreLikeThis(stored("The Quiet Road"), limit = 2)

            assertThat(similar.map { it.name }).containsExactly("Ten", "Harbour Lights").inOrder()
        }

    @Test
    fun `a film TMDB recommends that the library has twice gets one cover, its own provider's`() = testing {
        val catalog = test.catalogWithTmdb()
        db.movies().upsertAll(
            listOf(
                movie("The Quiet Road", tmdbId = "1").recommending("10"),
                movie("Ten, elsewhere", tmdbId = "10", sourceId = 2),
                movie("Ten", tmdbId = "10"),
            ),
        )

        val similar = catalog.moreLikeThis(stored("The Quiet Road"))

        assertThat(similar.map { it.name }).containsExactly("Ten")
    }

    @Test
    fun `the film's own other Versions are never suggested, even when TMDB recommends them`() = testing {
        val catalog = test.catalogWithTmdb()
        db.movies().upsertAll(
            listOf(
                movie("The Quiet Road", genre = "Drama", tmdbId = "5").recommending("5,10"),
                movie("The Quiet Road 4K", genre = "Drama", tmdbId = "5", sourceId = 2),
                movie("Ten", tmdbId = "10"),
            ),
        )

        val similar = catalog.moreLikeThis(stored("The Quiet Road"))

        assertThat(similar.map { it.name }).containsExactly("Ten")
    }

    // ---- A show's page --------------------------------------------------------------------------

    private fun series(
        name: String,
        genre: String? = null,
        rating: Double? = null,
        sourceId: Long = 1,
        tmdbId: String? = null,
    ) = Series(
        sourceId = sourceId,
        seriesId = name,
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = rating,
        year = null,
        plot = null,
        genre = genre,
        tmdbId = tmdbId,
    )

    private suspend fun storedShow(name: String) = db.series().all().single { it.name == name }

    @Test
    fun `a show is offered shows sharing its genres, its provider's first, then most shared, never itself`() = testing {
        db.series().upsertAll(
            listOf(
                series("Harbour", genre = "Drama, Crime"),
                series("Elsewhere", genre = "Drama, Crime", rating = 9.0, sourceId = 2),
                series("Just drama", genre = "Drama", rating = 8.0),
                series("Crime drama", genre = "Crime|Drama", rating = 6.0),
                series("Cartoons", genre = "Animation", rating = 9.9),
            ),
        )

        val similar = test.catalog.moreLikeThis(storedShow("Harbour"))

        assertThat(similar.map { it.name }).containsExactly("Crime drama", "Just drama", "Elsewhere").inOrder()
    }

    @Test
    fun `a show with no genre is offered others from its category`() = testing {
        db.series().upsertAll(
            listOf(
                series("Untitled").copy(categoryId = "7"),
                series("Same shelf").copy(categoryId = "7"),
                series("Other shelf").copy(categoryId = "9"),
            ),
        )

        val similar = test.catalog.moreLikeThis(storedShow("Untitled"))

        assertThat(similar.map { it.name }).containsExactly("Same shelf")
    }

    @Test
    fun `with TMDB's recommendations, a show is offered the shows it recommends first, then genre matches`() = testing {
        val catalog = test.catalogWithTmdb()
        db.series().upsertAll(
            listOf(
                series("Harbour", genre = "Drama", tmdbId = "1").recommending("20,10"),
                series("Ten", tmdbId = "10"),
                series("Twenty", tmdbId = "20"),
                series("Just drama", genre = "Drama"),
            ),
        )

        val similar = catalog.moreLikeThis(storedShow("Harbour"))

        assertThat(similar.map { it.name }).containsExactly("Twenty", "Ten", "Just drama").inOrder()
    }

    @Test
    fun `without a TMDB Key, or for a film with no TMDB id, genres decide, as before TMDB was asked`() = testing {
        db.movies().upsertAll(
            listOf(
                movie("Keyless", genre = "Drama", tmdbId = "1").recommending("10"),
                movie("No id", genre = "Drama").recommending("10"),
                movie("Ten", tmdbId = "10"),
                movie("Long Night", genre = "Drama"),
            ),
        )

        val keyless = test.catalog.moreLikeThis(stored("Keyless"))
        val catalog = test.catalogWithTmdb()
        val noId = catalog.moreLikeThis(stored("No id"))

        assertThat(keyless.map { it.name }).containsExactly("No id", "Long Night")
        assertThat(noId.map { it.name }).containsExactly("Keyless", "Long Night")
    }

    // ---- Reading a page at a time ---------------------------------------------------------------

    @Test
    fun `More like this reads the candidates a page at a time, and still offers the best of them all`() = testing {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cursors = CursorRecorder()
        val paged = TestCatalog(
            context,
            db = Room.inMemoryDatabaseBuilder(context, OpenTvDatabase::class.java)
                .openHelperFactory(cursors)
                .allowMainThreadQueries()
                .build(),
            picksPageSize = 5,
        )
        try {
            val dramas = (1..30).map { movie("Drama $it", genre = "Drama", rating = 1.0 + it * 0.1) }
            paged.db.movies().upsertAll(
                listOf(movie("The Quiet Road", genre = "Drama, Crime")) +
                    dramas.take(12) + movie("Crime drama A", genre = "Crime|Drama", rating = 3.0, tmdbId = "40") +
                    dramas.slice(12..15) + movie("Drama, the best", genre = "Drama", rating = 9.3) +
                    dramas.slice(16..23) + movie("Crime drama B", genre = "Crime|Drama", rating = 5.0) +
                    dramas.drop(24) + movie("Just crime", genre = "Crime", rating = 9.2) +
                    // Another Version of A, on a later page: one cover, so it mustn't take a place.
                    movie("Crime drama A, SD", genre = "Crime|Drama", rating = 2.0, tmdbId = "40") +
                    movie("Untitled").copy(categoryId = "7") +
                    (1..12).map { movie("Shelf $it", rating = 1.0 + it * 0.3).copy(categoryId = "7") },
            )
            paged.db.series().upsertAll(
                listOf(series("Harbour", genre = "Drama")) +
                    (1..12).map { series("Show $it", genre = "Drama", rating = it * 0.5) },
            )
            val films = paged.db.movies().all().associateBy { it.name }
            val harbour = paged.db.series().all().single { it.name == "Harbour" }
            cursors.clear()

            val genreMatches = paged.catalog.moreLikeThis(films.getValue("The Quiet Road"), limit = 3)
            val sameShelf = paged.catalog.moreLikeThis(films.getValue("Untitled"), limit = 3)
            val shows = paged.catalog.moreLikeThis(harbour, limit = 3)

            assertThat(genreMatches.map { it.name })
                .containsExactly("Crime drama B", "Crime drama A", "Drama, the best").inOrder()
            assertThat(sameShelf.map { it.name }).containsExactly("Shelf 12", "Shelf 11", "Shelf 10").inOrder()
            assertThat(shows.map { it.name }).containsExactly("Show 12", "Show 11", "Show 10").inOrder()
            val biggest = cursors.reads().maxBy { it.rows }
            assertWithMessage(biggest.sql).that(biggest.rows).isAtMost(5)
        } finally {
            paged.close()
        }
    }
}
