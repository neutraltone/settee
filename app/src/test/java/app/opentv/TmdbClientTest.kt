/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.core.ServiceFailure
import app.opentv.data.remote.TmdbClient
import app.opentv.data.remote.trendingIds
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * TMDB takes Settee's built-in TMDB Key in either of the two forms its site hands out: the "API Key"
 * (v3), as an `api_key` parameter, or the "API Read Access Token" (v4), as a Bearer header. Every
 * kind of call has to send whichever the build has, the way TMDB wants it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TmdbClientTest {

    private val panel = FakePanel(
        "/3/search/movie" to """{"results": [{"id": 11}]}""",
        "/3/search/tv" to """{"results": [{"id": 22}]}""",
        "/3/movie/11" to """{"id": 11, "imdb_id": "tt0000011", "overview": "A film."}""",
        "/3/tv/22" to """{"id": 22, "overview": "A show."}""",
        "/3/tv/22/external_ids" to """{"imdb_id": "tt0000022"}""",
    )

    /** TMDB as a build with [key] built in has it. */
    private fun tmdbWith(key: String) = TmdbClient(panel.http, key)

    /** Every request that went to TMDB. */
    private fun toTmdb() = panel.requests.filter { it.url.host == "api.themoviedb.org" }

    private fun assertSentAsApiKey(key: String) {
        assertThat(toTmdb()).isNotEmpty()
        toTmdb().forEach {
            assertThat(it.url.queryParameter("api_key")).isEqualTo(key)
            assertThat(it.header("Authorization")).isNull()
        }
    }

    private fun assertSentAsBearer(token: String) {
        assertThat(toTmdb()).isNotEmpty()
        toTmdb().forEach {
            assertThat(it.header("Authorization")).isEqualTo("Bearer $token")
            assertThat(it.url.queryParameter("api_key")).isNull()
        }
    }

    @Test
    fun `an API Key fills in a film as an api_key parameter`() {
        val tmdb = tmdbWith(API_KEY)

        val meta = tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = null).getOrNull()

        assertThat(meta?.overview).isEqualTo("A film.")
        assertSentAsApiKey(API_KEY)
    }

    @Test
    fun `a Read Access Token fills in a film as a Bearer header`() {
        val tmdb = tmdbWith(READ_TOKEN)

        val meta = tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = null).getOrNull()

        assertThat(meta?.overview).isEqualTo("A film.")
        assertSentAsBearer(READ_TOKEN)
    }

    @Test
    fun `an API Key fills in a series as an api_key parameter`() {
        val tmdb = tmdbWith(API_KEY)

        val meta = tmdb.seriesMetaOrFailure("A Show", year = null, tmdbId = null).getOrNull()

        assertThat(meta?.overview).isEqualTo("A show.")
        assertSentAsApiKey(API_KEY)
    }

    @Test
    fun `a Read Access Token fills in a series as a Bearer header`() {
        val tmdb = tmdbWith(READ_TOKEN)

        val meta = tmdb.seriesMetaOrFailure("A Show", year = null, tmdbId = null).getOrNull()

        assertThat(meta?.overview).isEqualTo("A show.")
        assertSentAsBearer(READ_TOKEN)
    }

    @Test
    fun `an API Key finds a film's IMDb match as an api_key parameter`() {
        val tmdb = tmdbWith(API_KEY)

        assertThat(tmdb.imdbId("A Film", year = null, isMovie = true, tmdbId = null).getOrNull()).isEqualTo("tt0000011")
        assertSentAsApiKey(API_KEY)
    }

    @Test
    fun `a Read Access Token finds a series' IMDb match as a Bearer header`() {
        val tmdb = tmdbWith(READ_TOKEN)

        assertThat(
            tmdb.imdbId("A Show", year = null, isMovie = false, tmdbId = null).getOrNull(),
        ).isEqualTo("tt0000022")
        assertSentAsBearer(READ_TOKEN)
    }

    @Test
    fun `a build with no key never asks TMDB`() {
        for (tmdb in listOf(tmdbWith(""), tmdbWith("  "))) {
            assertThat(tmdb.isConfigured()).isFalse()
            tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = null).getOrNull()
            tmdb.seriesMetaOrFailure("A Show", year = null, tmdbId = null).getOrNull()
            tmdb.imdbId("A Film", year = null, isMovie = true, tmdbId = null)
        }

        assertThat(toTmdb()).isEmpty()
    }

    @Test
    fun `a build with a key is configured`() {
        assertThat(tmdbWith(API_KEY).isConfigured()).isTrue()
        assertThat(tmdbWith(READ_TOKEN).isConfigured()).isTrue()
    }

    /** The path of every request that went to TMDB, without the key. */
    private fun pathsAsked() = toTmdb().map { it.url.encodedPath }

    @Test
    fun `a film a panel gave TMDB id 0 is searched for by its title`() {
        val tmdb = tmdbWith(API_KEY)

        val meta = tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = "0").getOrNull()

        assertThat(meta?.overview).isEqualTo("A film.")
        assertThat(meta?.tmdbId).isEqualTo("11")
        assertThat(pathsAsked()).contains("/3/search/movie")
        assertThat(pathsAsked()).doesNotContain("/3/movie/0")
    }

    @Test
    fun `a series a panel gave TMDB id 0 is searched for by its title`() {
        val tmdb = tmdbWith(API_KEY)

        val meta = tmdb.seriesMetaOrFailure("A Show", year = null, tmdbId = "0").getOrNull()

        assertThat(meta?.overview).isEqualTo("A show.")
        assertThat(pathsAsked()).contains("/3/search/tv")
        assertThat(pathsAsked()).doesNotContain("/3/tv/0")
    }

    @Test
    fun `a film a panel gave TMDB id 0 finds its IMDb match by its title`() {
        val tmdb = tmdbWith(API_KEY)

        assertThat(tmdb.imdbId("A Film", year = null, isMovie = true, tmdbId = "0").getOrNull()).isEqualTo("tt0000011")
        assertThat(pathsAsked()).contains("/3/search/movie")
        assertThat(pathsAsked()).doesNotContain("/3/movie/0")
    }

    @Test
    fun `a TMDB id of 0 with spaces round it, or only spaces, is searched for like 0`() {
        val tmdb = tmdbWith(API_KEY)

        for (id in listOf(" 0 ", "  ")) {
            panel.requests.clear()

            val meta = tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = id).getOrNull()

            assertThat(meta?.tmdbId).isEqualTo("11")
            assertThat(pathsAsked()).contains("/3/search/movie")
            assertThat(pathsAsked().filter { it.startsWith("/3/movie/") }).containsExactly("/3/movie/11")
        }
    }

    @Test
    fun `a film with a real TMDB id is looked up by it, not searched for`() {
        val tmdb = tmdbWith(API_KEY)
        panel.replies["/3/movie/603"] = """{"id": 603, "overview": "The real one."}"""

        val meta = tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = "603").getOrNull()

        assertThat(meta?.overview).isEqualTo("The real one.")
        assertThat(pathsAsked()).containsExactly("/3/movie/603")
    }

    @Test
    fun `a title's recommendations come in TMDB's order with its details, in the one request`() {
        val tmdb = tmdbWith(API_KEY)
        panel.replies["/3/tv/603"] =
            """{"id": 603, "recommendations": {"results": [{"id": 9}, {"id": 4}, {"id": 12}]}}"""

        val meta = tmdb.seriesMetaOrFailure("A Show", year = null, tmdbId = "603").getOrNull()

        assertThat(meta?.recommendations).containsExactly("9", "4", "12").inOrder()
        assertThat(pathsAsked()).containsExactly("/3/tv/603")
        assertThat(toTmdb().single().url.queryParameter("append_to_response"))
            .isEqualTo("credits,recommendations,images")
    }

    @Test
    fun `a title's logos ride on its details request, asked in the language in use`() {
        val tmdb = TmdbClient(panel.http, API_KEY, imageLanguage = { "de" })

        tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = "603")

        val asked = toTmdb().single().url
        assertThat(asked.encodedPath).isEqualTo("/3/movie/603")
        assertThat(asked.queryParameter("append_to_response")).isEqualTo("credits,recommendations,images")
        assertThat(asked.queryParameter("include_image_language")).isEqualTo("de")
    }

    @Test
    fun `a title keeps at most three logos in the language in use, in TMDB's order`() {
        val tmdb = TmdbClient(panel.http, API_KEY, imageLanguage = { "en" })
        panel.replies["/3/tv/603"] =
            """
            {"id": 603, "images": {"logos": [
                {"file_path": "/fr.svg", "iso_639_1": "fr"},
                {"file_path": "/one.svg", "iso_639_1": "en"},
                {"file_path": "/none.png", "iso_639_1": null},
                {"file_path": "/two.png", "iso_639_1": "en"},
                {"file_path": "/bare.png"},
                {"file_path": "/three.svg", "iso_639_1": "en"},
                {"file_path": "/four.svg", "iso_639_1": "en"}
            ]}}
            """.trimIndent()

        val meta = tmdb.seriesMetaOrFailure("A Show", year = null, tmdbId = "603").getOrNull()

        assertThat(meta?.logos).containsExactly("/one.svg", "/two.png", "/three.svg").inOrder()
    }

    @Test
    fun `a title TMDB has no logos for in the language in use has none`() {
        val tmdb = TmdbClient(panel.http, API_KEY, imageLanguage = { "ja" })
        panel.replies["/3/movie/603"] =
            """{"id": 603, "images": {"logos": [{"file_path": "/en.svg", "iso_639_1": "en"}]}}"""

        val meta = tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = "603").getOrNull()

        assertThat(meta?.logos).isEmpty()
    }

    @Test
    fun `a real TMDB id TMDB doesn't know is no match, not searched for`() {
        val tmdb = tmdbWith(API_KEY)
        panel.replies["/3/movie/603"] = "!404"

        val answer = tmdb.movieMetaOrFailure("A Film", year = null, tmdbId = "603")

        assertThat(answer.isSuccess).isTrue()
        assertThat(answer.getOrNull()).isNull()
        assertThat(pathsAsked()).containsExactly("/3/movie/603")
    }

    @Test
    fun `a TMDB request that fails logs nothing of the key`() {
        val tmdb = tmdbWith(API_KEY)
        // As a client whose exception message holds the request's URL, api_key and all.
        panel.replies["/3/search/movie"] = "!host"

        tmdb.imdbId("A Film", year = null, isMovie = true, tmdbId = null)

        val logged = ShadowLog.getLogsForTag("TmdbClient")
        assertThat(logged).isNotEmpty()
        logged.forEach {
            assertThat(it.msg).doesNotContain(API_KEY)
            assertThat(it.throwable?.message.orEmpty()).doesNotContain(API_KEY)
        }
    }

    @Test
    fun `a show whose search with its year fails is still found by its name alone`() {
        val network = FakeJsonHttp { request ->
            val withYear = request.url.queryParameter("first_air_date_year") != null
            if (withYear) "503" else """{"results": [{"id": 22}]}"""
        }
        val tmdb = TmdbClient(network.http, API_KEY)

        assertThat(tmdb.seriesId("A Show", year = 2001)).isEqualTo("22")
    }

    /** TMDB's weekly trending [kind] ("movie" or "tv"), [perPage] ids a page, numbered from 1 overall. */
    private fun trendingPages(kind: String, perPage: Int = 20, failPage: Int? = null, failWith: String = "503") =
        FakeJsonHttp { request ->
            val page = request.url.queryParameter("page")?.toInt() ?: 1
            when {
                request.url.encodedPath != "/3/trending/$kind/week" -> "404"
                page == failPage -> failWith
                else -> {
                    val ids = ((page - 1) * perPage + 1..page * perPage).joinToString(",") { """{"id": $it}""" }
                    """{"page": $page, "results": [$ids], "total_pages": 500}"""
                }
            }
        }

    @Test
    fun `this week's trending films are TMDB's top 100, in its order`() {
        val network = trendingPages("movie")

        val ids = TmdbClient(network.http, API_KEY).trendingIds(isMovie = true).getOrThrow()

        assertThat(ids).containsExactlyElementsIn((1..100).map { "$it" }).inOrder()
        assertThat(network.asked.map { it.url.queryParameter("page") })
            .containsExactly("1", "2", "3", "4", "5").inOrder()
        network.asked.forEach { assertThat(it.url.queryParameter("api_key")).isEqualTo(API_KEY) }
    }

    @Test
    fun `this week's trending shows come from TMDB's TV list`() {
        val network = trendingPages("tv")

        val ids = TmdbClient(network.http, READ_TOKEN).trendingIds(isMovie = false).getOrThrow()

        assertThat(ids?.take(3)).containsExactly("1", "2", "3").inOrder()
        network.asked.forEach { assertThat(it.header("Authorization")).isEqualTo("Bearer $READ_TOKEN") }
    }

    @Test
    fun `trending that TMDB stops answering part way through is a failure, not a shorter list`() {
        val network = trendingPages("movie", failPage = 3)

        assertThat(TmdbClient(network.http, API_KEY).trendingIds(isMovie = true).isFailure).isTrue()
    }

    @Test
    fun `a 404 to trending, an address TMDB always has, is a failure that's reported, not a shorter list`() {
        val network = trendingPages("movie", failPage = 2, failWith = "404")
        val reported = mutableListOf<ServiceFailure>()

        val result = TmdbClient(network.http, API_KEY, reportFailure = { reported += it }).trendingIds(isMovie = true)

        assertThat(result.isFailure).isTrue()
        assertThat(reported.map { it.message }).containsExactly("TMDB trending http-404")
    }

    @Test
    fun `a build with no key never asks TMDB what's trending`() {
        val network = trendingPages("movie")

        val ids = TmdbClient(network.http, "").trendingIds(isMovie = true).getOrThrow()

        assertThat(ids).isNull()
        assertThat(network.asked).isEmpty()
    }

    /** The query of the film search TMDB was sent for [title], with [year] as the provider's year field. */
    private fun movieQueryFor(title: String, year: Int? = null): String? {
        tmdbWith(API_KEY).movieMetaOrFailure(title, year, tmdbId = null)
        return toTmdb().first { it.url.encodedPath == "/3/search/movie" }.url.queryParameter("query")
    }

    @Test
    fun `a film whose name ends in a year that isn't its year is searched for by its whole name`() {
        assertThat(movieQueryFor("Blade Runner 2049")).isEqualTo("Blade Runner 2049")
        panel.requests.clear()
        assertThat(movieQueryFor("Blade Runner 2049", year = 2017)).isEqualTo("Blade Runner 2049")
    }

    @Test
    fun `a film named after a year is searched for by that year`() {
        assertThat(movieQueryFor("1917")).isEqualTo("1917")
        panel.requests.clear()
        assertThat(movieQueryFor("1917", year = 2019)).isEqualTo("1917")
    }

    @Test
    fun `a film named after its own year is still searched for by that name`() {
        assertThat(movieQueryFor("1917", year = 1917)).isEqualTo("1917")
        panel.requests.clear()
        assertThat(movieQueryFor("(2012)")).isEqualTo("(2012)")
    }

    @Test
    fun `a year in brackets after a film's name is left out of the search`() {
        assertThat(movieQueryFor("Heat (1995)")).isEqualTo("Heat")
        panel.requests.clear()
        assertThat(movieQueryFor("Heat  (1995) ", year = 1995)).isEqualTo("Heat")
    }

    @Test
    fun `a bare year after a film's name that is its year is left out of the search`() {
        assertThat(movieQueryFor("Heat 1995", year = 1995)).isEqualTo("Heat")
    }

    private companion object {
        /**
         * Placeholders in the shape of each (a v3 key is 32 hex digits, a v4 token a JWT), built so
         * gitleaks sees no secret.
         */
        val API_KEY = "f".repeat(32)
        val READ_TOKEN = listOf("eyJhbGci", "eyJzdWIi", "c2lnbmF0").joinToString(".")
    }
}
