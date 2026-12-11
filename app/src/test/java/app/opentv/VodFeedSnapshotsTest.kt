/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.SeriesRef
import app.opentv.data.repo.GenreGroup
import app.opentv.ui.VodFeedSnapshots
import app.opentv.ui.VodFeeds
import app.opentv.ui.VodFeedsKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VodFeedSnapshotsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var now = 1_000_000L
    private fun store(schema: Int = 22) = VodFeedSnapshots(folder.root, schemaVersion = schema, clock = { now })

    private val heat = Movie(
        id = 5, sourceId = 1, streamId = "101", name = "Heat", categoryId = null,
        posterUrl = "https://example.com/heat.jpg", rating = null, year = 1995, plot = null,
        durationSeconds = null, containerExtension = null, streamUrl = "", tmdbId = "949",
    )
    private val ronin = heat.copy(id = 6, streamId = "102", name = "Ronin", year = 1998, tmdbId = null).withSearchName()
    private val severance = Series(
        id = 7, sourceId = 1, seriesId = "202", name = "Severance", categoryId = null,
        posterUrl = "https://example.com/severance.jpg", rating = null, year = 2022, plot = null,
    )

    private val films = VodFeeds(
        VodFeedsKey(profileId = 1, catalogue = "2:6:0.0:5:0", started = setOf(9L), recent = listOf(9L)),
        recommended = listOf(heat, ronin),
        genreRows = listOf(GenreGroup("Crime", listOf(ronin, heat))),
    )
    private val shows = VodFeeds(
        VodFeedsKey(
            profileId = 1,
            catalogue = "1:7:0.0:5:0",
            started = setOf(SeriesRef(1, "300")),
            recent = listOf(SeriesRef(1, "300")),
            dismissed = setOf(SeriesRef(1, "301")),
        ),
        recommended = listOf(severance),
        genreRows = listOf(GenreGroup("Drama", listOf(severance))),
    )

    @Test
    fun `a Profile's rows come back as they were saved, with what they were built from, after Settee restarts`() =
        runTest {
            store().saveMovies(profileId = 1, films)
            store().saveSeries(profileId = 1, shows)

            // A new store, as after a cold start.
            assertThat(store().readMovies(profileId = 1)).isEqualTo(films)
            assertThat(store().readSeries(profileId = 1)).isEqualTo(shows)
        }

    @Test
    fun `the saved rows are drawn only for a Profile's first open since Settee started`() = runTest {
        store().saveMovies(profileId = 1, films)
        val started = store()

        assertThat(started.moviesOnStart(profileId = 1)).isEqualTo(films)
        assertThat(started.moviesOnStart(profileId = 1)).isNull()
    }

    @Test
    fun `another Profile never draws one Profile's rows`() = runTest {
        store().saveMovies(profileId = 1, films)

        assertThat(store().readMovies(profileId = 2)).isNull()
    }

    @Test
    fun `rows saved more than a week ago aren't drawn`() = runTest {
        store().saveMovies(profileId = 1, films)

        now += 7L * 24 * 60 * 60 * 1000 - 1
        assertThat(store().readMovies(profileId = 1)).isNotNull()
        now += 2
        assertThat(store().readMovies(profileId = 1)).isNull()
    }

    @Test
    fun `rows saved before the database changed shape aren't drawn`() = runTest {
        store(schema = 22).saveMovies(profileId = 1, films)

        assertThat(store(schema = 23).readMovies(profileId = 1)).isNull()
    }

    @Test
    fun `rows saved in another file format aren't drawn`() = runTest {
        store().saveMovies(profileId = 1, films)
        val file = folder.root.walk().single { it.isFile }
        assertThat(file.readText()).contains("\"format\":1")

        file.writeText(file.readText().replace("\"format\":1", "\"format\":0"))

        assertThat(store().readMovies(profileId = 1)).isNull()
    }

    // A provider removed while the rows were being worked out: their ids may soon mean another's titles.
    @Test
    fun `rows built before every Profile's rows were forgotten aren't saved after`() = runTest {
        val kept = store()
        val building = kept.generation

        kept.forgetAll()
        kept.saveMovies(profileId = 1, films, building)

        assertThat(kept.readMovies(profileId = 1)).isNull()
        kept.saveMovies(profileId = 1, films, kept.generation)
        assertThat(kept.readMovies(profileId = 1)).isEqualTo(films)
    }

    @Test
    fun `no stream URL is kept, as it can hold the provider's login`() = runTest {
        val playable = heat.copy(streamUrl = "http://example.com/movie/u/p/101.mkv")
        store().saveMovies(profileId = 1, films.copy(recommended = listOf(playable)))

        val kept = folder.root.walk().filter { it.isFile }.map { it.readText() }.toList()
        assertThat(kept).isNotEmpty()
        assertThat(kept.none { "/u/p/" in it }).isTrue()
        assertThat(store().readMovies(profileId = 1)!!.recommended.single().streamUrl).isEmpty()
    }

    @Test
    fun `a forgotten Profile's rows are gone, and only its`() = runTest {
        store().saveMovies(profileId = 1, films)
        store().saveMovies(profileId = 2, films)
        store().saveSeries(profileId = 2, shows)

        store().forget(profileId = 2)

        assertThat(store().readMovies(profileId = 2)).isNull()
        assertThat(store().readSeries(profileId = 2)).isNull()
        assertThat(store().readMovies(profileId = 1)).isNotNull()
    }

    @Test
    fun `forgetting every Profile's rows leaves none`() = runTest {
        store().saveMovies(profileId = 1, films)
        store().saveSeries(profileId = 2, shows)

        store().forgetAll()

        assertThat(store().readMovies(profileId = 1)).isNull()
        assertThat(store().readSeries(profileId = 2)).isNull()
    }
}
