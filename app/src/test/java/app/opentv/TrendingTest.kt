/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.model.Category
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.StreamKind
import app.opentv.data.repo.Trending
import app.opentv.data.repo.TrendingSource
import app.opentv.data.repo.TrendingStore
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Movies' and Shows' Trending rows: what TMDB says is trending this week, among the titles the
 * Providers carry, and how often a device asks TMDB again.
 */
// Plain Application: OpenTvApp schedules WorkManager on start, which the database doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TrendingTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val test = TestCatalog(context)
    private val db = test.db
    private val tmdb = FakeTrendingSource()
    private val locked = MutableStateFlow(emptySet<String>())
    private var now = DAY * 100

    private val trending = Trending(
        db,
        tmdb,
        TrendingStore(context.getSharedPreferences("trending-test", Context.MODE_PRIVATE)),
        locked,
        clock = { now },
    )

    @After
    fun close() {
        context.getSharedPreferences("trending-test", Context.MODE_PRIVATE).edit().clear().commit()
        test.close()
    }

    private fun movie(name: String, tmdbId: String?, categoryId: String? = null, streamId: String = name) = Movie(
        sourceId = 1,
        streamId = streamId,
        name = name,
        categoryId = categoryId,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mp4",
        streamUrl = "",
        tmdbId = tmdbId,
    )

    private fun series(name: String, tmdbId: String?) = Series(
        sourceId = 1,
        seriesId = name,
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        tmdbId = tmdbId,
    )

    /** A film called "Film n" with TMDB id n for each of [ids]. */
    private fun films(vararg ids: Int) = ids.map { movie("Film $it", "$it") }

    private fun trendingFilms(): List<String> = runBlocking {
        trending.refreshIfDue()
        trending.movies().first().map { it.name }
    }

    @Test
    fun `Trending films come in TMDB's order, leaving out those the Providers don't carry`() = runBlocking {
        db.movies().upsertAll(films(1, 2, 4, 5, 6, 7, 9).shuffled())
        tmdb.films = listOf("7", "3", "1", "9", "8", "2", "5", "4", "6")

        assertThat(trendingFilms())
            .containsExactly("Film 7", "Film 1", "Film 9", "Film 2", "Film 5", "Film 4", "Film 6").inOrder()
    }

    @Test
    fun `a trending film with several Versions has one cover`() = runBlocking {
        db.movies().upsertAll(
            films(1, 2, 3, 4, 5) + movie("Film 2 4K", "2", streamId = "2-4k") +
                movie("Film 2 HD", "2", streamId = "2-hd"),
        )
        tmdb.films = listOf("1", "2", "3", "4", "5")

        val shown = trendingFilms()

        assertThat(shown).hasSize(5)
        assertThat(shown.count { it.startsWith("Film 2") }).isEqualTo(1)
    }

    @Test
    fun `a trending film in a locked category is left out`() = runBlocking {
        db.sources().insert(Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "https://example.com"))
        db.categories().upsertAll(listOf(Category("9", 1, "Adult", StreamKind.MOVIE)))
        db.movies().upsertAll(films(1, 2, 3, 4, 5, 6) + movie("Film 7", "7", categoryId = "9"))
        tmdb.films = listOf("7", "1", "2", "3", "4", "5", "6")
        locked.value = setOf("adult")

        assertThat(trendingFilms()).doesNotContain("Film 7")
        assertThat(trendingFilms()).hasSize(6)
    }

    @Test
    fun `a trending film locked in one Version shows by its other`() = runBlocking {
        db.sources().insert(Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "https://example.com"))
        db.categories().upsertAll(listOf(Category("9", 1, "Adult", StreamKind.MOVIE)))
        db.movies().upsertAll(
            films(1, 2, 3, 4, 5) + movie("Film 1 locked", "1", categoryId = "9", streamId = "1-locked"),
        )
        tmdb.films = listOf("1", "2", "3", "4", "5")
        locked.value = setOf("adult")

        assertThat(trendingFilms()).containsExactly("Film 1", "Film 2", "Film 3", "Film 4", "Film 5").inOrder()
    }

    @Test
    fun `Trending shows at most 20 films`() = runBlocking {
        db.movies().upsertAll(films(*(1..30).toList().toIntArray()))
        tmdb.films = (1..30).map { "$it" }

        assertThat(trendingFilms()).containsExactlyElementsIn((1..20).map { "Film $it" }).inOrder()
    }

    @Test
    fun `fewer than five trending films the Providers carry is no row`() = runBlocking {
        db.movies().upsertAll(films(1, 2, 3, 4))
        tmdb.films = (1..100).map { "$it" }

        assertThat(trendingFilms()).isEmpty()
    }

    @Test
    fun `Trending shows come from TMDB's trending TV, in its order`() = runBlocking {
        db.series().upsertAll((1..6).map { series("Show $it", "$it") })
        tmdb.shows = listOf("6", "5", "4", "3", "2", "1")
        tmdb.films = (1..6).map { "$it" }

        trending.refreshIfDue()

        assertThat(trending.shows().first().map { it.name })
            .containsExactly("Show 6", "Show 5", "Show 4", "Show 3", "Show 2", "Show 1").inOrder()
    }

    @Test
    fun `TMDB isn't asked again within a day, and is after one`() = runBlocking {
        db.movies().upsertAll(films(1, 2, 3, 4, 5, 6))
        tmdb.films = listOf("1", "2", "3", "4", "5")
        trending.refreshIfDue()

        tmdb.films = listOf("6", "5", "4", "3", "2")
        now += DAY - 1
        assertThat(trendingFilms()).containsExactly("Film 1", "Film 2", "Film 3", "Film 4", "Film 5").inOrder()

        now += 1
        assertThat(trendingFilms()).containsExactly("Film 6", "Film 5", "Film 4", "Film 3", "Film 2").inOrder()
    }

    @Test
    fun `when TMDB can't be reached, the last Trending list stays`() = runBlocking {
        db.movies().upsertAll(films(1, 2, 3, 4, 5))
        tmdb.films = listOf("1", "2", "3", "4", "5")
        trending.refreshIfDue()

        tmdb.failing = true
        now += DAY * 2

        assertThat(trendingFilms()).containsExactly("Film 1", "Film 2", "Film 3", "Film 4", "Film 5").inOrder()
    }

    /** Trending on a test's virtual clock, as a device left on Home with the app open keeps it. */
    private fun TestScope.keptFresh(): Trending {
        val kept = Trending(
            db,
            tmdb,
            TrendingStore(context.getSharedPreferences("trending-test", Context.MODE_PRIVATE)),
            locked,
            clock = { DAY * 100 + testScheduler.currentTime },
        )
        backgroundScope.launch { kept.keepFresh() }
        return kept
    }

    @Test
    fun `with the app left open, TMDB is asked again each day`() = runTest {
        tmdb.films = (1..5).map { "$it" }
        keptFresh()
        runCurrent()
        val first = tmdb.asked

        advanceTimeBy(DAY - 1)
        assertThat(tmdb.asked).isEqualTo(first)

        advanceTimeBy(2)
        assertThat(tmdb.asked).isEqualTo(first * 2)

        advanceTimeBy(DAY)
        assertThat(tmdb.asked).isEqualTo(first * 3)
    }

    @Test
    fun `with the app left open and TMDB not answering, it's asked again an hour later, not over and over`() =
        runTest {
            tmdb.failing = true
            keptFresh()
            runCurrent()
            val first = tmdb.asked

            advanceTimeBy(HOUR - 1)
            assertThat(tmdb.asked).isEqualTo(first)

            tmdb.failing = false
            advanceTimeBy(2)
            assertThat(tmdb.asked).isEqualTo(first * 2)

            advanceTimeBy(DAY - 1)
            assertThat(tmdb.asked).isEqualTo(first * 2)
        }

    @Test
    fun `a build with no TMDB Key never asks TMDB and shows no Trending`() = runBlocking {
        db.movies().upsertAll(films(1, 2, 3, 4, 5))
        tmdb.films = listOf("1", "2", "3", "4", "5")
        tmdb.configured = false

        assertThat(trendingFilms()).isEmpty()
        assertThat(trending.shows().first()).isEmpty()
        assertThat(tmdb.asked).isEqualTo(0)
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
        const val HOUR = 60 * 60 * 1000L
    }
}

/** TMDB's weekly trending, as a test sets it. */
class FakeTrendingSource : TrendingSource {
    var configured = true
    var failing = false
    var films: List<String> = emptyList()
    var shows: List<String> = emptyList()

    /** How many times trending was asked for. */
    var asked = 0

    override val isConfigured: Boolean get() = configured

    override suspend fun trendingIds(kind: StreamKind): Result<List<String>> {
        asked++
        if (failing) return Result.failure(IOException("TMDB didn't answer"))
        return Result.success(if (kind == StreamKind.SERIES) shows else films)
    }
}
