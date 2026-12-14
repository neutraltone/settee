/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.remote

import app.opentv.core.AppDispatchers
import app.opentv.data.model.Category
import app.opentv.data.model.Channel
import app.opentv.data.model.Episode
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.StreamKind
import app.opentv.data.model.providerDirector
import app.opentv.data.parser.GuideAddresses
import app.opentv.data.parser.parseReleaseDate
import app.opentv.data.remote.ProviderException.Problem
import java.io.Closeable
import java.io.File
import java.io.Reader
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeToSequence
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.buffer
import okio.source

/**
 * Client for the Xtream Codes "player API".
 *
 * ## Why this is hand-rolled instead of using typed `@Serializable` models
 *
 * Xtream panels are not a standard. Different builds return the same field as a number, a
 * quoted number, an empty string, `null`, or omit it entirely — and `stream_id` in particular
 * flips between `12345` and `"12345"` depending on the panel. Strict deserialisation into a
 * data class means one unusual field aborts the parse of the *entire* catalogue, which the
 * user experiences as "the app won't load my channels" with no way to diagnose it.
 *
 * So we read [JsonElement] defensively and coerce. Every accessor below tolerates the wrong
 * type and returns null rather than throwing. Ugly; correct.
 */
class XtreamApi(
    private val http: OkHttpClient,
    /**
     * Where [liveStreams], [movies] and [series] download to; null is the JVM's temp folder, the app's
     * cache on Android.
     */
    private val downloads: File? = null,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    },
    private val dispatchers: AppDispatchers = AppDispatchers(),
    /**
     * Told of a reply that is whole JSON but couldn't be read, which may be Settee's parsing at
     * fault, so Crash Reports can send it (#576). Never of a web page, a reply cut short or an HTTP
     * error: those are the Provider's, and never leave the device.
     */
    private val reportParseFailure: (Throwable) -> Unit = {},
    /**
     * For the requests a page waits on as it opens, [movieInfo] and [seriesInfo]: [http] with tighter
     * limits, so one the page stopped waiting for still finishes for an ordinary slow panel, and is
     * saved for the next visit, but a stalled one can't hold a connection for the catalogue's minutes.
     */
    private val pageHttp: OkHttpClient = pageOpening(http),
) {

    class XtreamException(
        message: String,
        cause: Throwable? = null,
        problem: Problem = Problem.BAD_REPLY,
        status: Int? = null,
    ) : ProviderException(message, cause, problem, status)

    companion object {
        /**
         * Titles saved at a time while a list downloads: few enough to hold on a 1 GB stick, and
         * under SQLite's 999 bound variables for looking up the rows they replace.
         */
        const val CATALOGUE_BATCH = 500

        private const val HTTP_NOT_FOUND = 404

        private val CATCHUP_STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm", Locale.US)

        private const val PAGE_CALL_SECONDS = 30L
        private const val PAGE_READ_SECONDS = 15L

        /**
         * [catalogue] with a page-open request's limits, its connect timeout and event listener kept. The
         * whole-call limit is the one that matters: a read timeout is per read, so a panel trickling its
         * reply never trips it.
         */
        fun pageOpening(catalogue: OkHttpClient): OkHttpClient = catalogue.newBuilder()
            .callTimeout(PAGE_CALL_SECONDS, TimeUnit.SECONDS)
            .readTimeout(PAGE_READ_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    /** Verifies credentials and returns the account's expiry, if the panel reports one. */
    suspend fun authenticate(source: Source): AccountInfo = withContext(dispatchers.io) {
        val body = getJson(source, action = null).jsonObject
        val userInfo = body["user_info"]?.jsonObjectOrNull
            ?: throw XtreamException("The server did not return account information.")

        val status = userInfo["status"].asStringOrNull
        if (status != null && !status.equals("Active", ignoreCase = true)) {
            throw XtreamException("This account is $status.", problem = Problem.ACCOUNT_INACTIVE)
        }
        if (userInfo["auth"].asIntOrNull == 0) {
            throw XtreamException("Username or password rejected by the server.", problem = Problem.LOGIN_REJECTED)
        }

        AccountInfo(
            username = userInfo["username"].asStringOrNull,
            expiryMillis = userInfo["exp_date"].asLongOrNull?.times(1000),
            maxConnections = userInfo["max_connections"].asIntOrNull,
            activeConnections = userInfo["active_cons"].asIntOrNull,
            timezone = body["server_info"]?.jsonObjectOrNull?.get("timezone").asStringOrNull,
        )
    }

    suspend fun liveCategories(source: Source): List<Category> =
        categories(source, "get_live_categories", StreamKind.LIVE)

    suspend fun movieCategories(source: Source): List<Category> =
        categories(source, "get_vod_categories", StreamKind.MOVIE)

    suspend fun seriesCategories(source: Source): List<Category> =
        categories(source, "get_series_categories", StreamKind.SERIES)

    private suspend fun categories(source: Source, action: String, kind: StreamKind): List<Category> =
        withContext(dispatchers.io) {
            getJson(source, action).arrayOrEmpty.mapIndexedNotNull { index, element ->
                val obj = element.jsonObjectOrNull ?: return@mapIndexedNotNull null
                val id = obj["category_id"].asStringOrNull ?: return@mapIndexedNotNull null
                Category(
                    id = id,
                    sourceId = source.id,
                    name = obj["category_name"].asStringOrNull ?: id,
                    kind = kind,
                    sortIndex = index,
                )
            }
        }

    /**
     * The live channel list, downloaded for reading a batch at a time as [movies] is: a very large
     * line-up's reply is tens of megabytes too.
     */
    suspend fun liveStreams(source: Source): CatalogueList<Channel> = withContext(dispatchers.io) {
        // Where a channel falls in the list, for one without a number; counted here, as the list
        // hands parse each object on its own.
        var index = 0
        download(source, "get_live_streams") { obj ->
            val position = index++
            val streamId = obj["stream_id"].asStringOrNull ?: return@download null
            val name = obj["name"].asStringOrNull ?: return@download null
            Channel(
                sourceId = source.id,
                streamId = streamId,
                name = name,
                categoryId = obj["category_id"].asStringOrNull,
                logoUrl = obj["stream_icon"].asStringOrNull?.takeIf { it.isNotBlank() },
                // epg_channel_id is what joins to XMLTV; it is frequently blank, in which
                // case the channel simply has no guide rather than the guide being broken.
                epgChannelId = obj["epg_channel_id"].asStringOrNull?.takeIf { it.isNotBlank() },
                tvArchive = obj["tv_archive"].asIntOrNull == 1,
                tvArchiveDays = obj["tv_archive_duration"].asIntOrNull ?: 0,
                number = obj["num"].asIntOrNull,
                streamUrl = liveStreamUrl(source, streamId),
                sortIndex = obj["num"].asIntOrNull ?: position,
            )
        }
    }

    /**
     * The movie list, downloaded to a file for reading a batch at a time; see [CatalogueList]. A big
     * panel's list is tens of megabytes, and holding it as one string plus a [JsonElement] tree plus
     * the movies ran a Fire TV Stick's 128 MB heap out.
     */
    suspend fun movies(source: Source): CatalogueList<Movie> = withContext(dispatchers.io) {
        download(source, "get_vod_streams") { obj ->
            val streamId = obj["stream_id"].asStringOrNull ?: return@download null
            val name = obj["name"].asStringOrNull ?: return@download null
            val extension = obj["container_extension"].asStringOrNull?.takeIf { it.isNotBlank() }
            Movie(
                sourceId = source.id,
                streamId = streamId,
                name = name,
                categoryId = obj["category_id"].asStringOrNull,
                posterUrl = obj["stream_icon"].asStringOrNull?.takeIf { it.isNotBlank() },
                rating = obj["rating"].asDoubleOrNull,
                year = obj["year"].asIntOrNull,
                plot = obj["plot"].asStringOrNull,
                durationSeconds = obj["duration_secs"].asIntOrNull,
                containerExtension = extension,
                streamUrl = vodStreamUrl(source, streamId, extension),
                addedMillis = obj["added"].asLongOrNull?.times(1000) ?: 0L,
                // Rich metadata is best-effort here: the streams list carries it on some panels
                // and not others. Whatever is missing is back-filled from get_vod_info on the
                // first detail open. See asBackdropUrl for the array-or-string handling.
                backdropUrl = obj.asBackdropUrl("movie_image", "cover_big"),
                cast = obj["cast"].asStringOrNull ?: obj["actors"].asStringOrNull,
                director = providerDirector(obj["director"].asStringOrNull),
                genre = obj["genre"].asStringOrNull,
                tmdbId = obj["tmdb_id"].asStringOrNull ?: obj["tmdb"].asStringOrNull,
                releaseDate = obj.releaseDate,
            )
        }
    }

    /** The series list, downloaded for reading a batch at a time; see [movies]. */
    suspend fun series(source: Source): CatalogueList<Series> = withContext(dispatchers.io) {
        download(source, "get_series") { obj ->
            val seriesId = obj["series_id"].asStringOrNull ?: return@download null
            val name = obj["name"].asStringOrNull ?: return@download null
            Series(
                sourceId = source.id,
                seriesId = seriesId,
                name = name,
                categoryId = obj["category_id"].asStringOrNull,
                posterUrl = obj["cover"].asStringOrNull?.takeIf { it.isNotBlank() },
                rating = obj["rating"].asDoubleOrNull,
                year = obj["year"].asIntOrNull ?: obj["releaseDate"].asStringOrNull?.take(4)?.toIntOrNull(),
                plot = obj["plot"].asStringOrNull,
                addedMillis = obj["last_modified"].asLongOrNull?.times(1000) ?: 0L,
                // get_series carries most of this inline on the majority of panels; anything
                // missing is back-filled from get_series_info on the first detail open.
                backdropUrl = obj.asBackdropUrl("cover_big", "cover"),
                cast = obj["cast"].asStringOrNull ?: obj["actors"].asStringOrNull,
                genre = obj["genre"].asStringOrNull,
                tmdbId = obj["tmdb_id"].asStringOrNull ?: obj["tmdb"].asStringOrNull,
            )
        }
    }

    /**
     * Rich metadata for a single movie, from `get_vod_info`'s `info` object.
     *
     * The streams list ([movies]) is deliberately lightweight; the heavy fields (backdrop art,
     * cast, director, genre) live behind this per-title call, which the detail screen makes lazily
     * on open. Every field is best-effort, and a panel that omits `info` or sends it as `[]` yields
     * all nulls. Null means the panel didn't answer at all, so callers can tell the two apart.
     */
    suspend fun movieInfo(source: Source, streamId: String): VodInfo? = withContext(dispatchers.io) {
        val body = try {
            getJson(source, "get_vod_info", opensPage = true) {
                it.addQueryParameter("vod_id", streamId)
            }
        } catch (e: CancellationException) {
            // A page that left isn't a panel that didn't answer.
            throw e
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        val info = body.jsonObjectOrNull?.get("info").jsonObjectOrNull ?: JsonObject(emptyMap())
        VodInfo(
            backdropUrl = info.asBackdropUrl("movie_image", "cover_big"),
            cast = info["cast"].asStringOrNull ?: info["actors"].asStringOrNull,
            director = providerDirector(info["director"].asStringOrNull),
            genre = info["genre"].asStringOrNull,
            tmdbId = info["tmdb_id"].asStringOrNull ?: info["tmdb"].asStringOrNull,
            plot = info["plot"].asStringOrNull ?: info["description"].asStringOrNull,
            rating = info["rating"].asDoubleOrNull,
            year = info["year"].asIntOrNull ?: info["releasedate"].asStringOrNull?.take(4)?.toIntOrNull(),
            durationSeconds = info["duration_secs"].asIntOrNull,
            releaseDate = info.releaseDate,
        )
    }

    /**
     * One series' `get_series_info`: its details from the `info` object and its episodes, from one
     * request. The detail screen needs both when a series is opened, and most series never are, so
     * this is asked lazily, once per open, rather than during catalogue sync. Details follow
     * [movieInfo]'s contract (series carry no director): a panel that omits `info` or sends it as
     * `[]` yields all nulls. See [seasonEpisodes] for the shapes `episodes` comes in. Throws when
     * the panel doesn't answer, so callers can tell that apart from a series with nothing to give.
     */
    suspend fun seriesInfo(source: Source, seriesId: String): SeriesReply = withContext(dispatchers.io) {
        val body = getJson(source, "get_series_info", opensPage = true) {
            it.addQueryParameter("series_id", seriesId)
        }.jsonObjectOrNull
        val info = body?.get("info").jsonObjectOrNull ?: JsonObject(emptyMap())
        SeriesReply(
            info = SeriesInfo(
                backdropUrl = info.asBackdropUrl("cover_big", "cover"),
                cast = info["cast"].asStringOrNull ?: info["actors"].asStringOrNull,
                genre = info["genre"].asStringOrNull,
                tmdbId = info["tmdb_id"].asStringOrNull ?: info["tmdb"].asStringOrNull,
                plot = info["plot"].asStringOrNull ?: info["description"].asStringOrNull,
                rating = info["rating"].asDoubleOrNull,
                year = info["year"].asIntOrNull ?: info["releaseDate"].asStringOrNull?.take(4)?.toIntOrNull(),
            ),
            episodes = body?.get("episodes").seasonEpisodes().mapNotNull { (seasonHint, obj) ->
                val episodeId = obj["id"].asStringOrNull ?: return@mapNotNull null
                val episodeInfo = obj["info"].jsonObjectOrNull
                val extension = obj["container_extension"].asStringOrNull
                    ?.takeIf { it.isNotBlank() }
                Episode(
                    sourceId = source.id,
                    seriesId = seriesId,
                    episodeId = episodeId,
                    season = obj["season"].asIntOrNull ?: seasonHint ?: 1,
                    episodeNumber = obj["episode_num"].asIntOrNull ?: 0,
                    // Blank, not a word: the screens say "Episode" in the viewer's language when there's none.
                    title = obj["title"].asStringOrNull.orEmpty(),
                    plot = episodeInfo?.get("plot").asStringOrNull,
                    durationSeconds = episodeInfo?.get("duration_secs").asIntOrNull,
                    stillUrl = episodeInfo?.get("movie_image").asStringOrNull?.takeIf { it.isNotBlank() },
                    streamUrl = seriesStreamUrl(source, episodeId, extension),
                )
            },
        )
    }

    /**
     * Where [source]'s guide is: each address its guide address lists that parses, in order, or else
     * the panel's own `xmltv.php` when none does. Only a playlist's address is split: it's where a
     * playlist's declared guides are kept (see GuideAddresses), while an Xtream login's is one the
     * viewer typed, and a comma in it is theirs.
     */
    fun epgAddresses(source: Source): List<HttpUrl> {
        val listed = when (source.kind) {
            SourceKind.M3U -> GuideAddresses.split(source.epgUrl)
            // Read as a custom guide's is, so one saved before that rule (#505) is still fetched.
            else -> listOfNotNull(source.epgUrl?.let(GuideAddresses::normalise))
        }
        return listed.mapNotNull { it.toHttpUrlOrNull() }.ifEmpty { listOf(xmltvUrl(source)) }
    }

    /**
     * The provider's guide at [url], one of [epgAddresses], with its size where the server gives one
     * (Setup's bar moves on it), over [client]: the guide's own, as a guide outlasts the catalogue
     * client's call timeout (#747). The caller must close it.
     */
    suspend fun openEpg(source: Source, url: HttpUrl, client: OkHttpClient): ResponseBody = withContext(
        dispatchers.io,
    ) {
        val response = client.newCall(request(source, url)).execute()
        if (!response.isSuccessful) {
            response.close()
            throw XtreamException(
                "Guide download failed (HTTP ${response.code}).",
                problem = Problem.HTTP_STATUS,
                status = response.code,
            )
        }
        response.body
    }

    // ---- URL construction ----------------------------------------------------------------

    fun liveStreamUrl(source: Source, streamId: String): String =
        streamUrl(source, StreamPath.LIVE, "$streamId.${source.liveFormat.extension}")

    fun vodStreamUrl(source: Source, streamId: String, extension: String?): String =
        streamUrl(source, StreamPath.MOVIE, "$streamId.${extension ?: "mp4"}")

    fun seriesStreamUrl(source: Source, episodeId: String, extension: String?): String =
        streamUrl(source, StreamPath.SERIES, "$episodeId.${extension ?: "mp4"}")

    /**
     * Catch-up / archive stream for a past programme. Uses the widely-supported path form
     * `/timeshift/{user}/{pass}/{durationMinutes}/{yyyy-MM-dd:HH-mm}/{streamId}.ts`, which returns a
     * seekable MPEG-TS just like a recording. The panel reads the start as wall-clock time in its own
     * zone, so it's written in [Source.serverTimeZone]; the device's zone, which the guide draws in,
     * puts the start hours out wherever the two differ, often outside the archive (#346). A panel that
     * gave no zone, or one Java doesn't know, gets the device's: `TimeZone.getTimeZone` would quietly
     * turn an unknown name into GMT, which is no likelier to be right. Panels run on PHP, which also
     * takes abbreviations such as `EST`, so those are read as [ZoneId.SHORT_IDS] has them.
     */
    fun catchupUrl(source: Source, streamId: String, startUtcMillis: Long, durationMinutes: Int): String {
        val zone = source.serverTimeZone
            ?.let { runCatching { ZoneId.of(it, ZoneId.SHORT_IDS) }.getOrNull() }
            ?: ZoneId.systemDefault()
        val stamp = CATCHUP_STAMP.format(Instant.ofEpochMilli(startUtcMillis).atZone(zone))
        val minutes = durationMinutes.coerceAtLeast(1)
        return streamUrl(source, StreamPath.TIMESHIFT, "$minutes", stamp, "$streamId.ts")
    }

    /**
     * `{server}/{path}/{user}/{pass}/{rest…}`, each part one path segment, so the login reaches the
     * panel as typed: pasted into the string, a password's `#` would start a fragment, `?` a query
     * and `/` another segment.
     */
    private fun streamUrl(source: Source, path: StreamPath, vararg rest: String): String = baseUrl(source).newBuilder()
        .addPathSegment(path.segment)
        .addPathSegment(source.username.orEmpty())
        .addPathSegment(source.password.orEmpty())
        .apply { rest.forEach { addPathSegment(it) } }
        .build()
        .toString()

    /** The first path segment of each kind of stream an Xtream panel serves. */
    private enum class StreamPath(val segment: String) {
        LIVE("live"),
        MOVIE("movie"),
        SERIES("series"),
        TIMESHIFT("timeshift"),
    }

    private fun xmltvUrl(source: Source): HttpUrl = panelFile(source, "xmltv.php")
        .addQueryParameter("username", source.username.orEmpty())
        .addQueryParameter("password", source.password.orEmpty())
        .build()

    /**
     * [name], one of the panel's own scripts, under [source]'s address with any path it has: a panel
     * behind a reverse proxy at `example.com/xtream` serves its login there as well as its streams
     * (#505). Added as a segment, so a trailing slash on the address doesn't double up.
     */
    private fun panelFile(source: Source, name: String): HttpUrl.Builder = baseUrl(source).newBuilder()
        .addPathSegment(name)

    private fun baseUrl(source: Source): HttpUrl = source.url.toHttpUrlOrNull()
        ?: throw XtreamException("Not a valid server address.", problem = Problem.BAD_ADDRESS)

    // ---- Plumbing ------------------------------------------------------------------------

    /**
     * [action]'s reply as JSON. An [opensPage] request is the one title a page waits on as it opens: it goes
     * through [pageHttp], and is to a panel whose login and lists already worked, so a web page or a 404
     * from it is about that title, never [Problem.NOT_A_PANEL].
     */
    private suspend fun getJson(
        source: Source,
        action: String?,
        opensPage: Boolean = false,
        extra: (HttpUrl.Builder) -> Unit = {},
    ): JsonElement {
        val text = open(source, action, opensPage, extra) { it.body.string() }
        return reportingSettees({ text.reader() }) { parsed(json, text, opensPage) }
    }

    /**
     * [read], telling [reportParseFailure] when it fails on a [reply] that is whole JSON: the one parse
     * failure that may be Settee's. A web page, or a reply that breaks off, is the Provider's.
     */
    private inline fun <T> reportingSettees(reply: () -> Reader, read: () -> T): T = try {
        read()
    } catch (e: XtreamException) {
        val unreadable = e.cause as? IllegalArgumentException
        if (unreadable != null && reply().use(::isWholeJson)) reportParseFailure(unreadable)
        throw e
    }

    /**
     * [action]'s successful reply, handed to [read] and closed after; cancelling the caller stops it. A
     * [opensPage] request is one a page waits on as it opens, so it goes through [pageHttp].
     */
    private suspend fun <T> open(
        source: Source,
        action: String?,
        opensPage: Boolean = false,
        extra: (HttpUrl.Builder) -> Unit = {},
        read: (Response) -> T,
    ): T {
        val builder = panelFile(source, "player_api.php")
            .addQueryParameter("username", source.username.orEmpty())
            .addQueryParameter("password", source.password.orEmpty())
        if (action != null) builder.addQueryParameter("action", action)
        extra(builder)

        val client = if (opensPage) pageHttp else http
        return client.newCall(request(source, builder.build())).readCancellably { response ->
            if (!response.isSuccessful) {
                // No player_api.php at all: a website, or the wrong port, rather than a panel in trouble.
                val notAPanel = response.code == HTTP_NOT_FOUND && !opensPage
                throw XtreamException(
                    "The panel answered HTTP ${response.code}.",
                    problem = if (notAPanel) Problem.NOT_A_PANEL else Problem.HTTP_STATUS,
                    status = response.code,
                )
            }
            read(response)
        }
    }

    /**
     * Runs this call and [read]s its reply on [AppDispatchers.io], cancelling the call if the caller is
     * cancelled, headers and body alike. Cancelling a coroutine can't interrupt OkHttp's blocking
     * execute() or a socket read, and okhttp-coroutines' executeAsync() stops covering the call once the
     * headers are in; [Call.cancel] closes the socket from any thread, so the blocked read throws at once.
     * That failure comes out as the cancel it was, never as a panel that failed. Only Settee's own
     * cancel counts: the call timeout cancels the call too, and that stays a timeout.
     */
    private suspend fun <T> Call.readCancellably(read: (Response) -> T): T = coroutineScope {
        val left = AtomicBoolean(false)
        val reply = async(dispatchers.io) {
            try {
                execute().use(read)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Not active: cancelled, and the call with it, even if the cancel hasn't been marked yet.
                if (left.get() || !isActive) throw CancellationException("Left").apply { initCause(e) }
                throw e
            }
        }
        try {
            reply.await()
        } catch (e: CancellationException) {
            left.set(true)
            cancel()
            throw e
        }
    }

    /**
     * [action]'s reply, saved to a file as it arrives, for [CatalogueList.forEachBatch] to read.
     *
     * Not handed over a batch at a time straight off the socket: the call would then stay open
     * while each batch was saved, so the client's five-minute call timeout would cover a slow
     * stick's database writes too, and the caller couldn't save the whole list in one transaction
     * without holding the database through the download. Decoded as the reply's charset says, as
     * [okhttp3.ResponseBody.string] would, and written back as UTF-8, which is all the reader takes.
     */
    private suspend fun <T : Any> download(
        source: Source,
        action: String,
        parse: (JsonObject) -> T?,
    ): CatalogueList<T> {
        val file = File.createTempFile("xtream-$action-", ".json", downloads)
        try {
            open(source, action) { it.saveTo(file) }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return CatalogueList(file, parse)
    }

    /**
     * A channel, movie or series list on disk, read one array element at a time, so nothing ever holds more
     * than a batch of it. Close it to delete the file.
     */
    inner class CatalogueList<T : Any> internal constructor(
        private val file: File,
        private val parse: (JsonObject) -> T?,
    ) : Closeable {
        /**
         * Each parsed title, handed to [save] [CATALOGUE_BATCH] at a time. A reply that isn't an
         * array (an error object, an HTML page) is small, so it's parsed whole as before: an object
         * is an empty list, HTML the "not a valid catalogue" message, which can come after some
         * batches if a list is cut off.
         */
        suspend fun forEachBatch(progress: (Float) -> Unit = {}, save: suspend (List<T>) -> Unit) =
            withContext(dispatchers.io) {
                // The file's size is known even when the panel didn't say how big its reply was.
                val size = file.length().coerceAtLeast(1)
                var read = 0L
                val batch = ArrayList<T>(CATALOGUE_BATCH)
                suspend fun each(element: JsonElement) {
                    batch += element.jsonObjectOrNull?.let(parse) ?: return
                    if (batch.size == CATALOGUE_BATCH) {
                        save(batch.toList())
                        batch.clear()
                        progress((read.toFloat() / size).coerceAtMost(1f))
                    }
                }
                reportingSettees({ file.reader() }) {
                    CountingInputStream(file.inputStream()) { read = it }.source().buffer().use { body ->
                        while (body.request(1) && body.buffer[0].toInt().toChar().isWhitespace()) body.skip(1)
                        if (body.request(1) && body.buffer[0] == '['.code.toByte()) {
                            val elements = json.decodeToSequence<JsonElement>(
                                body.inputStream(),
                                DecodeSequenceMode.ARRAY_WRAPPED,
                            )
                                .iterator()
                            while (readingCatalogue { elements.hasNext() }) each(readingCatalogue { elements.next() })
                        } else {
                            parsed(json, body.readUtf8()).arrayOrEmpty.forEach { each(it) }
                        }
                    }
                }
                if (batch.isNotEmpty()) save(batch.toList())
                progress(1f)
            }

        override fun close() {
            file.delete()
        }
    }

    private fun Response.saveTo(file: File) =
        body.charStream().use { reply -> file.bufferedWriter().use { reply.copyTo(it) } }

    private fun request(source: Source, url: HttpUrl): Request = Request.Builder()
        .url(url)
        .header("User-Agent", source.userAgent)
        .build()

    data class AccountInfo(
        val username: String?,
        val expiryMillis: Long?,
        val maxConnections: Int?,
        val activeConnections: Int?,
        val timezone: String?,
    )

    /**
     * Rich per-movie metadata from `get_vod_info`. Every field is nullable — the caller merges it
     * over the (possibly sparse) row it already has, only filling blanks. `plot`/`rating`/`year`/
     * `durationSeconds` are included because `get_vod_info` often carries a fuller version than the
     * streams list did.
     */
    data class VodInfo(
        val backdropUrl: String?,
        val cast: String?,
        val director: String?,
        val genre: String?,
        val tmdbId: String?,
        val plot: String?,
        val rating: Double?,
        val year: Int?,
        val durationSeconds: Int?,
        val releaseDate: Long? = null,
    )

    /** Rich per-series metadata from `get_series_info`. Series have no director. See [VodInfo]. */
    data class SeriesInfo(
        val backdropUrl: String?,
        val cast: String?,
        val genre: String?,
        val tmdbId: String?,
        val plot: String?,
        val rating: Double?,
        val year: Int?,
    )

    /** One series' `get_series_info` reply: its details and its episodes. See [seriesInfo]. */
    data class SeriesReply(val info: SeriesInfo, val episodes: List<Episode>)
}

private fun parsed(json: Json, text: String, opensPage: Boolean = false): JsonElement {
    if (text.isBlank()) throw XtreamApi.XtreamException("The server returned an empty response.")
    // Only a reply that isn't a JSON object, array or string from its first character is a website or a
    // sign-in page (panels send nothing else at the top): JSON that breaks off later is a panel whose
    // reply was cut short, and trying again can help with that.
    val startsAsJson = text.trimStart().first() in "{[\""
    val problem = if (startsAsJson || opensPage) Problem.BAD_REPLY else Problem.NOT_A_PANEL
    return readingCatalogue(problem) { json.parseToJsonElement(text) }
}

/** Panels behind a captive portal or Cloudflare return HTML; "not valid JSON" means nothing to a viewer. */
private inline fun <T> readingCatalogue(problem: Problem = Problem.BAD_REPLY, read: () -> T): T = try {
    read()
} catch (e: IllegalArgumentException) {
    // kotlinx.serialization's decoding failures are all IllegalArgumentExceptions.
    throw XtreamApi.XtreamException(
        "The server replied with something that is not a valid catalogue. " +
            "Check the address and port are correct.",
        e,
        problem,
    )
}

/**
 * Whether [reply] is whole JSON, readable or not: it starts as an object, array or string, as only a
 * panel's reply does, and doesn't end inside one. A reply that breaks off part way does, whatever
 * Settee's parsing makes of it, so failing on it is the Provider's fault, not Settee's.
 */
private fun isWholeJson(reply: Reader): Boolean {
    val chars = generateSequence { reply.read().takeIf { it >= 0 }?.toChar() }.dropWhile { it.isWhitespace() }
    val nesting = JsonNesting()
    var first: Char? = null
    for (c in chars) {
        if (first == null) first = c
        nesting.take(c)
    }
    return first != null && first in "{[\"" && nesting.closed
}

/** How deep in objects, arrays and strings JSON is, one character at a time. */
private class JsonNesting {
    private var depth = 0
    private var inString = false
    private var escaped = false

    /** Whether everything opened so far has closed again. */
    val closed: Boolean get() = depth <= 0 && !inString

    fun take(c: Char) {
        if (inString) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
        } else {
            when (c) {
                '"' -> inString = true
                '{', '[' -> depth++
                '}', ']' -> depth--
            }
        }
    }
}

// ---- Defensive JSON accessors ------------------------------------------------------------
// Every one of these returns null rather than throwing. See the class doc for why.

private val JsonElement?.jsonObjectOrNull: JsonObject?
    get() = this as? JsonObject

private val JsonElement.arrayOrEmpty: List<JsonElement>
    get() = (this as? JsonArray)?.toList() ?: emptyList()

private val JsonElement?.asPrimitiveOrNull: JsonPrimitive?
    get() = this as? JsonPrimitive

private val JsonElement?.asStringOrNull: String?
    get() = asPrimitiveOrNull?.contentOrNull?.takeIf { it.isNotEmpty() && it != "null" }

/**
 * A field that is a plain URL string on some panels and a JSON array of URLs on others — which is
 * exactly how Xtream ships `backdrop_path`. Returns the first non-blank element of an array, or the
 * string itself otherwise. `asStringOrNull` already drops empties and literal "null".
 */
private val JsonElement?.firstStringOrNull: String?
    get() = when (this) {
        is JsonArray -> firstNotNullOfOrNull { it.asStringOrNull }
        else -> asStringOrNull
    }

/**
 * The best backdrop URL from an `info`/stream object: `backdrop_path` (array-aware) first, then the
 * given fallback keys (e.g. `movie_image`, `cover_big`) as plain strings. Keeps the array handling
 * in one place so [movies], [series], [movieInfo] and [seriesInfo] stay consistent.
 */
private fun JsonObject.asBackdropUrl(vararg fallbackKeys: String): String? {
    this["backdrop_path"].firstStringOrNull?.let { return it }
    this["backdrop"].firstStringOrNull?.let { return it }
    for (key in fallbackKeys) this[key].asStringOrNull?.takeIf { it.isNotBlank() }?.let { return it }
    return null
}

/**
 * Every episode object under `get_series_info`'s `episodes`, with the season it was filed under.
 * That is an object keyed by season number whose values are arrays, except on some panels, where
 * it is an array of arrays, and on others where a season with a single episode collapses to a bare
 * object. All three shapes are handled.
 */
private fun JsonElement?.seasonEpisodes(): List<Pair<Int?, JsonObject>> {
    val seasonBuckets: List<Pair<Int?, JsonElement>> = when (this) {
        is JsonObject -> entries.map { it.key.toIntOrNull() to it.value }
        is JsonArray -> mapIndexed { index, value -> index to value }
        else -> emptyList()
    }
    return seasonBuckets.flatMap { (seasonHint, bucket) ->
        val items: List<JsonElement> = when (bucket) {
            is JsonArray -> bucket.toList()
            is JsonObject -> listOf(bucket)
            else -> emptyList()
        }
        items.mapNotNull { element -> element.jsonObjectOrNull?.let { seasonHint to it } }
    }
}

/** A full release date under either spelling panels use; a bare year doesn't count. */
private val JsonObject.releaseDate: Long?
    get() = parseReleaseDate((this["releaseDate"] ?: this["releasedate"]).asStringOrNull)

private val JsonElement?.asIntOrNull: Int?
    get() = asStringOrNull?.substringBefore('.')?.toIntOrNull()

private val JsonElement?.asLongOrNull: Long?
    get() = asStringOrNull?.substringBefore('.')?.toLongOrNull()

private val JsonElement?.asDoubleOrNull: Double?
    get() = asStringOrNull?.toDoubleOrNull()
