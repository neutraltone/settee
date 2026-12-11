/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.test.core.app.ApplicationProvider
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.remote.TmdbMeta
import app.opentv.data.remote.XtreamApi
import app.opentv.data.repo.LookupPace
import app.opentv.data.repo.MovieGenres
import app.opentv.data.repo.MovieTmdb
import app.opentv.data.repo.NO_TITLE_LOGO
import app.opentv.data.repo.SeriesTmdb
import app.opentv.data.repo.SeriesTmdbPass
import app.opentv.data.repo.TitleLogoChoice
import app.opentv.data.repo.TitleLogoLanguage
import app.opentv.data.repo.titleLogoSubject
import app.opentv.data.repo.tmdbDue
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Where a title's Title Logos are kept: the TMDB pass stores the candidates, a catalogue refresh keeps them
 * and the Hero's choice, and changing the language in use clears both, so the next pass fetches logos in the
 * new one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TitleLogoStoreTest {

    private val test = TestCatalog(ApplicationProvider.getApplicationContext())
    private val panel = test.panel

    @After
    fun close() = test.close()

    private fun moviePass(logos: List<String>) = MovieGenres(
        test.db.movies(),
        XtreamApi(panel.http),
        tmdb = object : MovieTmdb {
            override val ready = true

            override suspend fun lookUp(movie: Movie) = Result.success<TmdbMeta?>(TmdbMeta(logos = logos))
        },
    )

    private fun seriesPass(logos: List<String>, now: Long = NOW) = SeriesTmdbPass(
        seriesDao = test.db.series(),
        tmdb = object : SeriesTmdb {
            override val ready = true

            override suspend fun lookUp(series: Series) = Result.success<TmdbMeta?>(TmdbMeta(logos = logos))
        },
        pace = LookupPace(pauseMillis = 0),
        clock = { now },
    )

    private suspend fun film(): Movie = test.db.movies().forSource(PANEL_SOURCE.id).single()

    private suspend fun show(): Series = test.db.series().forSource(PANEL_SOURCE.id).single()

    private suspend fun syncOneFilm() {
        panel.replies["get_vod_streams"] = """[{"stream_id": 1, "name": "Blades"}]"""
        test.syncVod()
    }

    private suspend fun saveShow() {
        test.db.sources().insert(PANEL_SOURCE)
        test.db.series().upsertAll(
            listOf(
                Series(
                    sourceId = PANEL_SOURCE.id,
                    seriesId = "7",
                    name = "Show",
                    categoryId = null,
                    posterUrl = null,
                    rating = null,
                    year = null,
                    plot = null,
                    genre = "Drama",
                ),
            ),
        )
    }

    @Test
    fun `the TMDB pass keeps a film's logos, and a refresh keeps them and the Hero's choice`() = testing {
        syncOneFilm()
        moviePass(listOf("/a.svg", "/b.png")).refresh(PANEL_SOURCE)
        test.catalog.saveTitleLogoChoice(film().titleLogoSubject, TitleLogoChoice.Chosen("/b.png"))

        test.syncVod()

        assertThat(film().titleLogos).isEqualTo("/a.svg,/b.png")
        assertThat(film().titleLogo).isEqualTo("/b.png")
    }

    @Test
    fun `a show's logos and the Hero's choice of none are kept the same way`() = testing {
        saveShow()
        seriesPass(listOf("/a.svg")).fillAll(PANEL_SOURCE)
        test.catalog.saveTitleLogoChoice(show().titleLogoSubject, TitleLogoChoice.NoneSuitable)

        assertThat(show().titleLogos).isEqualTo("/a.svg")
        assertThat(show().titleLogo).isEqualTo(NO_TITLE_LOGO)
    }

    @Test
    fun `TMDB answering with the same logos keeps the choice, and with different ones looks again`() = testing {
        saveShow()
        seriesPass(listOf("/a.svg")).fillAll(PANEL_SOURCE)
        test.catalog.saveTitleLogoChoice(show().titleLogoSubject, TitleLogoChoice.Chosen("/a.svg"))

        seriesPass(listOf("/a.svg"), now = NOW + 7 * 31 * DAY).fillAll(PANEL_SOURCE)
        assertThat(show().titleLogo).isEqualTo("/a.svg")

        seriesPass(listOf("/c.svg"), now = NOW + 14 * 31 * DAY).fillAll(PANEL_SOURCE)
        assertThat(show().titleLogos).isEqualTo("/c.svg")
        assertThat(show().titleLogo).isNull()
    }

    @Test
    fun `a choice made for logos TMDB has since replaced isn't kept`() = testing {
        saveShow()
        seriesPass(listOf("/a.svg")).fillAll(PANEL_SOURCE)
        val looked = show()
        seriesPass(listOf("/c.svg"), now = NOW + 7 * 31 * DAY).fillAll(PANEL_SOURCE)

        test.catalog.saveTitleLogoChoice(looked.titleLogoSubject, TitleLogoChoice.Chosen("/a.svg"))

        assertThat(show().titleLogo).isNull()
    }

    @Test
    fun `an undecided look remembers nothing`() = testing {
        saveShow()
        seriesPass(listOf("/a.svg")).fillAll(PANEL_SOURCE)

        test.catalog.saveTitleLogoChoice(show().titleLogoSubject, TitleLogoChoice.Undecided)

        assertThat(show().titleLogo).isNull()
    }

    // ---- The language in use --------------------------------------------------------------------

    private var storedLanguage: String? = null

    private fun language(current: String) = TitleLogoLanguage(
        movieDao = test.db.movies(),
        seriesDao = test.db.series(),
        current = { current },
        stored = { storedLanguage },
        store = { storedLanguage = it },
    )

    @Test
    fun `changing the language in use clears the logos and choices and has TMDB asked again`() = testing {
        syncOneFilm()
        moviePass(listOf("/a.svg")).refresh(PANEL_SOURCE)
        test.catalog.saveTitleLogoChoice(film().titleLogoSubject, TitleLogoChoice.Chosen("/a.svg"))
        saveShow()
        seriesPass(listOf("/s.svg")).fillAll(PANEL_SOURCE)
        test.catalog.saveTitleLogoChoice(show().titleLogoSubject, TitleLogoChoice.NoneSuitable)
        language("en").check()

        language("de").check()

        assertThat(film().titleLogos).isNull()
        assertThat(film().titleLogo).isNull()
        assertThat(show().titleLogos).isNull()
        assertThat(show().titleLogo).isNull()
        assertThat(tmdbDue(film().tmdbAnsweredAt, NOW)).isTrue()
        assertThat(tmdbDue(show().tmdbAnsweredAt, NOW)).isTrue()
        // Still answered, so a refresh keeps TMDB's directors meanwhile.
        assertThat(film().tmdbAnsweredAt).isNotNull()
        assertThat(storedLanguage).isEqualTo("de")
    }

    @Test
    fun `the same language as before clears nothing`() = testing {
        saveShow()
        seriesPass(listOf("/s.svg")).fillAll(PANEL_SOURCE)
        language("en").check()

        language("en").check()

        assertThat(show().titleLogos).isEqualTo("/s.svg")
        assertThat(show().tmdbAnsweredAt).isEqualTo(NOW)
    }

    @Test
    fun `the first look at the language only notes it, as nothing was fetched in another`() = testing {
        saveShow()
        seriesPass(listOf("/s.svg")).fillAll(PANEL_SOURCE)

        language("fr").check()

        assertThat(show().titleLogos).isEqualTo("/s.svg")
        assertThat(storedLanguage).isEqualTo("fr")
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
        const val NOW = 1_800_000_000_000L
    }
}
