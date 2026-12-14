/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.room.withTransaction
import app.opentv.R
import app.opentv.core.AppDispatchers
import app.opentv.core.AppSettings
import app.opentv.core.ErrorWording
import app.opentv.core.ViewerError
import app.opentv.core.outliving
import app.opentv.data.db.CATALOGUE_PAGE_SIZE
import app.opentv.data.db.ChannelCleaned
import app.opentv.data.db.ChannelDao
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.db.StagedBatches
import app.opentv.data.db.TitleLogoRow
import app.opentv.data.model.Category
import app.opentv.data.model.Channel
import app.opentv.data.model.CoverRow
import app.opentv.data.model.Episode
import app.opentv.data.model.LiveStreamFormat
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.StreamKind
import app.opentv.data.model.personKey
import app.opentv.data.parser.ChannelNameNormalizer
import app.opentv.data.parser.GuideAddresses
import app.opentv.data.parser.M3uParser
import app.opentv.data.parser.SearchForm
import app.opentv.data.parser.VodTitleCleaner
import app.opentv.data.remote.StalkerApi
import app.opentv.data.remote.TmdbClient
import app.opentv.data.remote.XtreamApi
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Keeps one channel per distinct quality signature, preserving order (so "best first" is
 * preserved when the caller has already sorted by rank).
 *
 * Two streams with the same rank AND the same label are treated as the same quality — one is
 * kept, the rest dropped. This is what collapses "RAW / RAW" and "HD / HD" duplicates down to
 * a single option, and turns a falsely-multi-quality channel back into a single one.
 */
internal fun distinctByQuality(channels: List<app.opentv.data.model.Channel>): List<app.opentv.data.model.Channel> {
    val seen = HashSet<String>()
    return channels.filter { seen.add("${it.qualityRank}|${it.qualityLabel.lowercase()}") }
}

/** A home/detail row: a genre label and the titles under it. Generic so movies and series share it. */
@androidx.compose.runtime.Immutable
data class GenreGroup<T>(val genre: String, val items: List<T>)

/** A movie or a show, for what mixes them: Home's Favourites and Recently Added, and a person's page. */
sealed interface VodTitle {
    val name: String

    /** Its row's id in its own table: a film's and a show's can be the same number. */
    val id: Long
    val kind: StreamKind

    data class OfMovie(val movie: Movie) : VodTitle {
        override val name get() = movie.name
        override val id get() = movie.id
        override val kind get() = StreamKind.MOVIE
    }

    data class OfSeries(val series: Series) : VodTitle {
        override val name get() = series.name
        override val id get() = series.id
        override val kind get() = StreamKind.SERIES
    }
}

/**
 * One cover on Movies or Shows, in a row or a category's grid: a film or show, however many of its
 * Versions are listed. [name] is the provider's, where a Quality is written; the card shows it cleaned
 * ([VodTitleCleaner]), worked out when drawn, as a category's grid has thousands of covers and shows
 * twenty (#767). [titleKey] tells its title apart whichever Version stands for it ([TitleIndex.Title.key]),
 * or before the titles are grouped, its own row's id. Compose infers it's stable from its fields, so the
 * data layer needs no Compose annotation.
 */
data class TitleCover(
    val id: Long,
    val name: String,
    val posterUrl: String?,
    val badge: CoverBadge = CoverBadge.OfTitle(null),
    val titleKey: Long = id,
)

/** What a [TitleCover]'s badge says of its Quality. */
sealed interface CoverBadge {
    /** Its title's, from all its Versions ([titleBadge]); null for none. */
    data class OfTitle(val label: String?) : CoverBadge

    /**
     * What its own name says ([nameBadge]), worked out when drawn: a row the titles haven't been grouped
     * with yet, whose name nothing has parsed (#767).
     */
    data object FromName : CoverBadge
}

/**
 * A category's films or shows as grid covers, one per title however many of its Versions the category
 * holds (ADR 0007), in the order the rows came. The first Version this device plays stands for it, as
 * the titles' grouping found ([TitleIndex.Title.plays]): this parses no names, which on a Stick took four
 * seconds for a category of 6,700 films (#767). A row not grouped yet stands for itself, even a 4K one
 * the device can't play, until the grouping comes.
 *
 * Except the Version [highlighted], the highlighted cover's, which stands for its title and keeps its
 * place in the list: the grid keys covers by id, and a grouping that arrived while the Highlight was on
 * another Version of a title would take that cover away from under it, or move it to where the title's
 * first Version was, out of sight (#767).
 */
internal fun titleCovers(
    rows: List<CoverRow>,
    titles: TitleIndex.Titles,
    highlighted: Long? = null,
): List<TitleCover> = rows.withIndex()
    .groupBy { titles.of(it.value.id) ?: it.value.id }
    .map { (title, indexed) ->
        val versions = indexed.map { it.value }
        val grouped = title as? TitleIndex.Title
        val shown = versions.firstOrNull { it.id == highlighted }
            ?: grouped?.let { versions.firstOrNull { row -> grouped.plays(row.id) } }
            ?: versions.first()
        val place = indexed.first { it.value === shown }.takeIf { shown.id == highlighted } ?: indexed.first()
        place.index to TitleCover(
            id = shown.id,
            name = shown.name,
            posterUrl = shown.posterUrl ?: versions.firstNotNullOfOrNull { it.posterUrl },
            badge = grouped?.let { CoverBadge.OfTitle(it.badge) } ?: CoverBadge.FromName,
            titleKey = grouped?.key ?: shown.id,
        )
    }
    .sortedBy { it.first }
    .map { it.second }

/**
 * Channels, movies and series.
 *
 * Same principle as [EpgRepository]: a refresh that fails must never leave the user with less
 * than they started with. Catalogue writes go through [ChannelDao.replaceCatalogue], which
 * merges rather than wipes and carries hidden flags and manual ordering across.
 */
@Suppress("LongParameterList") // Down from 12; the rest are clients and settings ServiceLocator shares.
class CatalogRepository(
    /** The whole database, not its DAOs one by one, so [deleteSource] can be one transaction. */
    private val database: OpenTvDatabase,
    private val viewerLibrary: ViewerLibrary,
    /** The provider's guide feed goes with it; `epg_feeds` has no foreign key to cascade from. */
    private val guide: EpgRepository,
    private val api: XtreamApi,
    private val stalkerApi: StalkerApi,
    private val http: OkHttpClient,
    private val settings: AppSettings,
    /**
     * TMDB back-fill for VOD detail pages, with Settee's built-in key: a build without one has it
     * unconfigured, and never asks TMDB. See [TmdbClient].
     */
    private val tmdb: TmdbClient,
    /**
     * Words a failed download for the viewer; nothing here shows an exception's own message. Public
     * so the channel manager, which adds and tests providers through this module, words them the same.
     */
    val wording: ErrorWording,
    private val dispatchers: AppDispatchers = AppDispatchers(),
    /** How many titles [MoreLikeThis] reads at a time; small in tests, to see it page. */
    private val cataloguePageSize: Int = CATALOGUE_PAGE_SIZE,
) {
    private val sourceDao = database.sources()
    private val channelDao = database.channels()
    private val categoryDao = database.categories()
    private val movieDao = database.movies()
    private val seriesDao = database.series()
    private val episodeDao = database.episodes()

    /** Where work that outlives a sync runs, such as [MovieGenres]. */
    private val background = CoroutineScope(SupervisorJob() + dispatchers.io)

    /**
     * Waits for the work [background] is still doing. Tests close their database straight after a
     * sync, and work still reading it then fails into whichever test runs next.
     */
    internal suspend fun awaitBackground() = background.coroutineContext.job.children.toList().joinAll()

    /** Sources with a [fillGenresInBackground] job running. */
    private val sourcesGettingGenres: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    // TMDB only in a build with a key. Every film once: its directors, writers and studios are
    // worth the calls, and TMDB's free key allows far more than a batch of 200 a minute.
    private val movieGenres by lazy {
        MovieGenres(
            movieDao,
            api,
            pace = lookupPace,
            tmdb = object : MovieTmdb {
                override val ready get() = tmdb.isConfigured()

                override suspend fun lookUp(movie: Movie) = withContext(dispatchers.io) { tmdbMetaOf(movie) }
            },
        )
    }

    /** [SeriesTmdbPass], which asks TMDB about series as [movieGenres] does films. */
    private val seriesTmdb by lazy {
        SeriesTmdbPass(
            seriesDao,
            tmdb = object : SeriesTmdb {
                override val ready get() = tmdb.isConfigured()

                override suspend fun lookUp(series: Series) = withContext(dispatchers.io) { tmdbMetaOf(series) }
            },
            pace = lookupPace,
        )
    }

    /**
     * How fast [MovieGenres] and [SeriesTmdbPass] go. They run in real time on [background], which
     * tests wait for, so tests take out the rests before their first sync: a 1,200-film test
     * otherwise sleeps for six minutes between batches and twenty between provider requests.
     * A property and not a constructor parameter, as the constructor has more than enough.
     */
    internal var lookupPace = LookupPace()

    /**
     * Where a live list is staged, decoded, before it's saved; null is the JVM's temp folder, the
     * app's cache on Android. A property for the reason [lookupPace] is.
     */
    internal var staging: File? = null

    private fun tmdbMetaOf(movie: Movie) =
        tmdb.movieMetaOrFailure(VodTitleCleaner.clean(movie.name), movie.year, movie.tmdbId)

    private fun tmdbMetaOf(series: Series) =
        tmdb.seriesMetaOrFailure(VodTitleCleaner.clean(series.name), series.year, series.tmdbId)

    sealed interface SyncResult {
        data class Success(val channelCount: Int, val movieCount: Int, val seriesCount: Int) : SyncResult

        /** [reason] is what the viewer sees; [cause] is for the log only. */
        data class Failed(val reason: ViewerError, val cause: Throwable?) : SyncResult
    }

    fun observeChannels(sourceId: Long? = null, categoryId: String? = null): Flow<List<Channel>> =
        channelDao.observe(sourceId, categoryId)

    /**
     * Channels in a set of categories INCLUDING hidden ones, optionally scoped to one source. Category
     * ids are only unique within a provider, so without [sourceId] this also finds other providers'
     * categories of the same ids: Live and the channel manager read groups through
     * [ChannelLineup.channels], which matches on both (#350).
     */
    fun observeChannelsInIncludingHidden(sourceId: Long?, categoryIds: List<String>): Flow<List<Channel>> =
        channelDao.observeInCategoriesIncludingHidden(sourceId, categoryIds)

    /** Whether any visible channels are on disk — the UI uses this to tell "guide still
     * building" (channels exist) apart from "nothing loaded" (a failed or empty sync). */
    fun observeHasChannels(): Flow<Boolean> = channelDao.observeHasVisibleChannels()

    fun observeCategories(kind: StreamKind): Flow<List<Category>> = categoryDao.observe(kind)

    fun observeMovies(categoryId: String? = null): Flow<List<Movie>> = movieDao.observe(categoryId)

    fun observeSeries(categoryId: String? = null): Flow<List<Series>> = seriesDao.observe(categoryId)

    fun observeMovieCovers(sourceId: Long, categoryId: String): Flow<List<CoverRow>> =
        movieDao.observeCovers(sourceId, categoryId)

    fun observeSeriesCovers(sourceId: Long, categoryId: String): Flow<List<CoverRow>> =
        seriesDao.observeCovers(sourceId, categoryId)

    fun observeEpisodes(sourceId: Long, seriesId: String): Flow<List<Episode>> =
        episodeDao.observeForSeries(sourceId, seriesId)

    // Each folds the viewer's words as the stored names were folded (SearchForm), so accents, case
    // and curly quotes don't decide what's found, and a % or _ typed means itself.
    fun searchChannels(query: String): Flow<List<Channel>> = channelDao.search(SearchForm.likePatternOf(query))

    fun searchChannelsIncludingHidden(query: String): Flow<List<Channel>> =
        channelDao.searchIncludingHidden(SearchForm.likePatternOf(query))

    fun searchMovies(query: String): Flow<List<Movie>> = movieDao.search(SearchForm.likePatternOf(query))

    fun searchSeries(query: String): Flow<List<Series>> = seriesDao.search(SearchForm.likePatternOf(query))

    suspend fun channel(id: Long): Channel? = channelDao.byId(id)

    suspend fun movie(id: Long): Movie? = movieDao.byId(id)

    suspend fun episode(id: Long): Episode? = episodeDao.byId(id)

    suspend fun series(id: Long): app.opentv.data.model.Series? = seriesDao.byId(id)

    /** The series an episode belongs to, by the provider's id for it. */
    suspend fun seriesOf(episode: Episode): app.opentv.data.model.Series? =
        seriesDao.byProviderId(episode.sourceId, episode.seriesId)

    // ---- Netflix-style home feeds ---------------------------------------------------------------
    // All local: derived from the catalogue already on disk plus the active profile's watch history.
    // The plain catalogue rows (recently added) are Flows so they fill in live as a VOD sync lands;
    // the computed rows (recommended, by-genre, more-like-this) are one-shot suspend reads, cheap
    // enough to recompute on screen open over a few thousand titles (one in-memory pass each — a
    // per-genre LIKE query would multiply round-trips and match substrings). A later UI agent wraps
    // these into home rows and detail screens.

    /** "Recently Added" movies, newest first. Reactive. */
    fun recentlyAddedMovies(limit: Int = 30): Flow<List<Movie>> = movieDao.observeRecentlyAdded(limit)

    /**
     * Home's Recently Added: the [limit] movies and shows the providers added or last updated most
     * recently, newest first, leaving out a kind that's switched off and titles never dated. Reactive.
     */
    fun recentlyAdded(
        movies: Boolean = true,
        shows: Boolean = true,
        limit: Int = RECENTLY_ADDED,
    ): Flow<List<VodTitle>> = combine(
        if (movies) movieDao.observeRecentlyAdded(limit) else flowOf(emptyList()),
        if (shows) seriesDao.observeRecentlyAdded(limit) else flowOf(emptyList()),
    ) { movieRows, seriesRows ->
        (
            movieRows.map { it.addedMillis to VodTitle.OfMovie(it) } +
                seriesRows.map { it.addedMillis to VodTitle.OfSeries(it) }
            )
            // A title the provider never dated says nothing about when it arrived, so it isn't
            // recent. Providers stamp a whole import alike, so the name settles the order there,
            // rather than every movie of the batch coming before every show.
            .filter { it.first > 0 }
            .sortedWith(compareByDescending<Pair<Long, VodTitle>> { it.first }.thenBy { it.second.name })
            .take(limit)
            .map { it.second }
    }

    /** "Recently Added" series, newest first. Reactive. */
    fun recentlyAddedSeries(limit: Int = 30): Flow<List<Series>> = seriesDao.observeRecentlyAdded(limit)

    /** Changes when the movies or what the home rows rank them by do; see [VodViewModel.loadHomeFeeds]. */
    suspend fun movieFingerprint(): String = withContext(dispatchers.io) { movieDao.fingerprint() }

    /** Changes when the series or what the home rows rank them by do; see [VodViewModel.loadHomeFeeds]. */
    suspend fun seriesFingerprint(): String = withContext(dispatchers.io) { seriesDao.fingerprint() }

    // ---- Related by person (Plex-style "click an actor / director") ----------------------------

    /**
     * Everything in the library featuring a person — the data behind the Person screen: movies they
     * act in or directed (once each, though a film may credit them as both), then series they act
     * in, each best-rated first. Matched on their [personKey], so only that person, however a
     * provider spells the accents.
     */
    suspend fun titlesWithPerson(name: String, perKind: Int = 40): List<VodTitle> = withContext(dispatchers.io) {
        val key = personKey(name)
        if (key.isEmpty()) return@withContext emptyList()
        val movies = movieDao.moviesWithPerson(key, perKind)
        val series = seriesDao.seriesWithPerson(key, perKind)
        movies.map(VodTitle::OfMovie) + series.map(VodTitle::OfSeries)
    }

    /**
     * Remembers what a Hero decided about [subject]'s Title Logos, on this device, so it doesn't look again:
     * nothing for [TitleLogoChoice.Undecided], and nothing if TMDB has given it other logos since [subject]
     * was read.
     */
    suspend fun saveTitleLogoChoice(subject: TitleLogoSubject, choice: TitleLogoChoice) = withContext(dispatchers.io) {
        val logos = subject.logos ?: return@withContext
        val remembered = choice.remembered() ?: return@withContext
        when (subject.kind) {
            TitleKind.MOVIE -> movieDao.saveTitleLogoChoice(subject.id, logos, remembered)
            TitleKind.SERIES -> seriesDao.saveTitleLogoChoice(subject.id, logos, remembered)
        }
    }

    /** [kind] [id]'s stored Title Logos; null if it's gone. */
    suspend fun titleLogoSubject(kind: TitleKind, id: Long): TitleLogoSubject? = withContext(dispatchers.io) {
        when (kind) {
            TitleKind.MOVIE -> movieDao.titleLogosOf(id)
            TitleKind.SERIES -> seriesDao.titleLogosOf(id)
        }?.subject(kind)
    }

    /**
     * [titles]' stored Title Logos, and again whenever they may have changed; those gone left out. For the
     * few hundred titles chosen ahead ([TitleLogosAhead]): one read of each table, inside SQLite's limit.
     */
    fun observeTitleLogos(titles: List<TitleRef>): Flow<List<TitleLogoSubject>> {
        fun ids(kind: TitleKind) = titles.filter { it.kind == kind }.map { it.id }
        fun read(kind: TitleKind, rows: (List<Long>) -> Flow<List<TitleLogoRow>>): Flow<List<TitleLogoSubject>> {
            val ids = ids(kind)
            if (ids.isEmpty()) return flowOf(emptyList())
            return rows(ids).map { found -> found.map { it.subject(kind) } }
        }
        val movies = read(TitleKind.MOVIE, movieDao::observeTitleLogos)
        val series = read(TitleKind.SERIES, seriesDao::observeTitleLogos)
        return combine(movies, series) { films, shows -> films + shows }.flowOn(dispatchers.io)
    }

    /**
     * Asks TMDB about [subject] now, as its Details would ([movieDetail], [seriesDetail]), for a title chosen
     * ahead that the background pass hasn't reached. Nothing in a build without a TMDB key: there the logos
     * never come, and the provider's details alone would cost a request per title on every launch.
     */
    suspend fun lookUpTitleLogos(subject: TitleLogoSubject) {
        if (!tmdb.isConfigured()) return
        when (subject.kind) {
            TitleKind.MOVIE -> movieDetail(subject.id)
            TitleKind.SERIES -> seriesDetail(subject.id)
        }
    }

    /** The local id of the show [sourceId] lists as [seriesId]; null if it isn't stored. */
    suspend fun seriesIdOf(sourceId: Long, seriesId: String): Long? = withContext(dispatchers.io) {
        seriesDao.idOf(sourceId, seriesId)
    }

    private fun TitleLogoRow.subject(kind: TitleKind) = TitleLogoSubject(kind, id, titleLogos, titleLogo)

    private fun TitleLogoChoice.remembered(): String? = when (this) {
        is TitleLogoChoice.Chosen -> path
        TitleLogoChoice.NoneSuitable -> NO_TITLE_LOGO
        TitleLogoChoice.Undecided -> null
    }

    /**
     * Loads a movie and, if its detail fields are still bare, back-fills them from the provider's
     * `get_vod_info` and TMDB, persisting what it found before returning it: [movieDetails], as one
     * answer. Safe to call whenever a backdrop wants a film's details: it runs off the main thread, only
     * touches the network when something is missing, tolerates any failure (returning the row
     * unchanged), and cancels with its caller. Null if the film isn't stored; one a refresh deletes
     * while it asks is returned as it was, unsaved. For a highlighted card's backdrop, which wants the
     * request to stop when the highlight moves on; Movie Details use [openMoviePage], which shows the
     * stored row first and outlives them (#757).
     */
    suspend fun movieDetail(id: Long, now: Long = System.currentTimeMillis()): Movie? = withContext(dispatchers.io) {
        val movie = movieDao.byId(id) ?: return@withContext null
        movieDetails(movie, now).lastOrNull() ?: movieDao.byId(id) ?: movie
    }

    /**
     * What the provider and then TMDB fill in on [movie], each saved onto the row as it's stored then
     * (so a refresh while it asked isn't undone, nor a film it deleted brought back) and emitted once
     * saved. Nothing for a film already filled in, a source that isn't Xtream, or a failure.
     */
    private fun movieDetails(movie: Movie, now: Long): Flow<Movie> = flow {
        val id = movie.id
        val source = sourceDao.byId(movie.sourceId)

        // 1) Provider back-fill from get_vod_info, for a still-bare row on an Xtream source.
        val info = if (!movie.isEnriched && source?.kind == SourceKind.XTREAM) {
            // Not swallowing a cancel: a highlight moved on while the panel was slow would otherwise go
            // on to a TMDB look-up whose answer nobody waits for.
            runCatching { api.movieInfo(source, movie.streamId) }.rethrowCancel().getOrNull()
        } else {
            null
        }
        // Saved and shown before TMDB is asked, so a slow TMDB doesn't hold up the provider's synopsis.
        val filled = if (info != null) movieDao.saveLookedUp(id) { it.filledFrom(info) } ?: return@flow else movie
        if (info != null) emit(filled)

        // 2) TMDB, in a build with a key, once per film and again six months on: for what the
        //    provider left blank and for the directors, writers and studios. Usually the background
        //    pass has asked already; this is for a film opened before the pass reached it.
        val answer = if (tmdb.isConfigured() && tmdbDue(filled.tmdbAnsweredAt, now)) tmdbMetaOf(filled) else null
        val answered = answer?.takeIf { it.isSuccess } ?: return@flow
        movieDao.saveLookedUp(id) { stored ->
            // Not over an answer the background pass saved while this one was out.
            if (stored.tmdbAnsweredAt == filled.tmdbAnsweredAt) stored.withTmdb(answered.getOrNull(), now) else stored
        }?.let { emit(it) }
    }.flowOn(dispatchers.io)

    /**
     * A film opened on Movie Details: the row as it's stored, at once, then again each time the provider
     * or TMDB fills something in ([movieDetails]); only [Opened.Gone] if the film isn't stored. Details
     * never wait on the network to draw (#757).
     */
    fun openMoviePage(id: Long, now: Long = System.currentTimeMillis()): Flow<Opened<Movie>> = flow {
        val movie = movieDao.byId(id)
        if (movie == null) {
            emit(Opened.Gone)
            return@flow
        }
        emit(Opened.Found(movie))
        emitAll(outliving(movieDetails(movie, now)).map { Opened.Found(it) })
    }.flowOn(dispatchers.io)

    /**
     * [source]'s values, collected on [background] rather than by the caller ([outliving]): leaving Details
     * doesn't cancel the provider's or TMDB's request. Collected by the caller, leaving would stop it:
     * XtreamApi cancels a cancelled request's HTTP call (#760). Left running, an Xtream page-open request is
     * still bounded by its client's 30 s call timeout.
     */
    private fun <T> outliving(source: Flow<T>): Flow<T> = source.outliving(background)

    /**
     * Loads a series and lazily back-fills a still-bare row from `get_series_info`. See [movieDetail].
     * The browse backdrop asks this as the highlight moves, so the reply's episodes aren't stored:
     * that would write every highlighted show's episodes, stamped as first seen while browsing. The
     * series page uses [openSeries].
     */
    suspend fun seriesDetail(id: Long, now: Long = System.currentTimeMillis()): Series? = withContext(dispatchers.io) {
        seriesDetails(id, now, opening = false, onFetched = {}).lastOrNull()
    }

    /**
     * A series being opened on its page: one `get_series_info` gives its episodes and, for a
     * still-bare row, its details, and the series is emitted once they're stored, so the page shows
     * with its episodes before TMDB is asked; then again with what TMDB filled in, if it was asked.
     * A row whose details are already in is emitted before that request instead. [onFetched] hears
     * how that request went, once it has, so the page can say why no episodes came: reported beside
     * the series rather than with it, as a failure changes nothing about the row to show again.
     * Only a step of [openSeriesPage], which Series Details use: it cancels with its caller. Internal for
     * the tests of what the request stores and in what order.
     */
    @VisibleForTesting
    internal fun openSeries(
        id: Long,
        now: Long = System.currentTimeMillis(),
        onFetched: (Result<Unit>) -> Unit = {},
    ): Flow<Series> = seriesDetails(id, now, opening = true, onFetched)

    /**
     * A show opened on Series Details: the row as it's stored, at once, then again each time [openSeries]
     * fills something in; only [Opened.Gone] if the show isn't stored. Details never wait on the network
     * to draw (#757), and leaving them doesn't cancel the request ([outliving]), so the episodes and
     * details it finds are saved; Details read the episodes from the database, so they appear as stored.
     * [onFetched] as for [openSeries].
     */
    fun openSeriesPage(
        id: Long,
        now: Long = System.currentTimeMillis(),
        onFetched: (Result<Unit>) -> Unit = {},
    ): Flow<Opened<Series>> = flow {
        val series = seriesDao.byId(id)
        if (series == null) {
            emit(Opened.Gone)
            return@flow
        }
        emit(Opened.Found(series))
        // openSeries shows a filled-in row first, and a bare one as stored when the panel adds nothing:
        // the same row again, which would only redraw Details.
        var last = series
        outliving(openSeries(id, now, onFetched)).collect {
            if (it != last) emit(Opened.Found(it))
            last = it
        }
    }.flowOn(dispatchers.io)

    /** [seriesDetail], or with [opening] [openSeries]: the panel always asked, and its episodes stored. */
    private fun seriesDetails(id: Long, now: Long, opening: Boolean, onFetched: (Result<Unit>) -> Unit): Flow<Series> =
        flow {
            val series = seriesDao.byId(id) ?: return@flow
            val source = sourceDao.byId(series.sourceId)
            val panel = source?.takeIf { it.kind == SourceKind.XTREAM }

            // 1) The provider's get_series_info, on an Xtream source: on opening for its episodes, and
            //    for a still-bare row its details.
            // A row whose details are in is shown first, with its stored episodes: a slow panel would
            // otherwise keep the page on Loading for details it already has (#326). The page reads the
            // episodes the request stores from the database, so the row isn't shown again for them.
            val shownFirst = panel != null && opening && series.isEnriched
            if (shownFirst) emit(series)
            val info = if (panel != null && (opening || !series.isEnriched)) {
                fetchSeries(panel, series.seriesId, now, storeEpisodes = opening)
                    .also { fetched -> onFetched(fetched.map {}) }
                    .getOrNull()
            } else {
                null
            }
            // Each save goes onto the row as it's stored then, not the copy read before asking: a refresh
            // while the panel or TMDB was out would otherwise be undone, or a show it deleted brought back.
            // Bare is as it was when it asked: a refresh may have given it a cover since, and filledFrom
            // only fills blanks. With nothing to fill it's read, not saved, so it doesn't wait for
            // SQLite's writer, which a refresh may hold for a whole batch.
            val found = info?.takeIf { !series.isEnriched }
            val result = if (found != null) seriesDao.saveLookedUp(id) { it.filledFrom(found) } else seriesDao.byId(id)
            if (result == null) {
                // Gone while it asked: shown as it was, so the page doesn't wait for ever, and not saved.
                if (!shownFirst) emit(series)
                return@flow
            }
            if (!shownFirst) emit(result)
            // A show kept from an add-on has no panel: its episodes come from TMDB, once it's shown.
            addonEpisodesOnOpening(source, series, now, opening)?.let(onFetched)

            // 2) TMDB, in a build with a key, at once when something is still missing or TMDB's answer
            //    is six months old, so a series the background pass hasn't reached still fills in.
            tmdbAnswered(result, now)?.let { emit(it) }
        }.flowOn(dispatchers.io)

    /** On [opening] a show kept from an add-on, how fetching its episodes went; null for any other. */
    private suspend fun addonEpisodesOnOpening(source: Source?, series: Series, now: Long, opening: Boolean) =
        source?.takeIf { opening && it.kind == SourceKind.ADDONS }
            ?.let { fetchAddonEpisodes(it, series.seriesId, now) }

    /**
     * [series] with TMDB's answer saved onto it as it's stored now, if it [wantsTmdb]; null if TMDB
     * wasn't asked or didn't answer, or the series has gone.
     */
    private suspend fun tmdbAnswered(series: Series, now: Long): Series? {
        if (!tmdb.isConfigured() || !series.wantsTmdb(now)) return null
        // A failure is null, a match or no match an answer to save.
        return tmdbMetaOf(series).fold(
            onSuccess = { meta ->
                // Not over an answer the background pass saved while this one was out.
                seriesDao.saveLookedUp(series.id) {
                    if (it.tmdbAnsweredAt == series.tmdbAnsweredAt) it.withTmdb(meta, now) else it
                }
            },
            onFailure = { null },
        )
    }

    // -- feed helpers --

    /** A movie counts as "already enriched" once any headline detail field is set, so [movieDetail]
     *  re-fetches only truly-bare rows. A movie the provider has no metadata for re-fetches each open;
     *  acceptable, and it self-limits the moment anything comes back. */
    // Not by genre: [MovieGenres] fills that in for films nobody has opened, which would leave them
    // without the provider's artwork and cast when they are.
    private val Movie.isEnriched: Boolean
        get() = backdropUrl != null || cast != null || director != null

    private val Series.isEnriched: Boolean
        get() = backdropUrl != null || cast != null || genre != null

    /** Whether opening this series asks TMDB: something TMDB fills is missing, or its answer is six months old. */
    private fun Series.wantsTmdb(now: Long): Boolean =
        backdropUrl == null || plot == null || cast == null || tmdbDue(tmdbAnsweredAt, now)

    private val movieSuggestions = MoreLikeThis(movieDao, cataloguePageSize)
    private val seriesSuggestions = MoreLikeThis(seriesDao, cataloguePageSize)

    /**
     * A film's More like this, from stored data only, so the row never waits on TMDB: the films TMDB
     * recommends, in a build with a TMDB key, then genre matches ([MoreLikeThis]).
     */
    suspend fun moreLikeThis(
        movie: Movie,
        limit: Int = MORE_LIKE_THIS_LIMIT,
        now: Long = System.currentTimeMillis(),
    ): List<Movie> = withContext(dispatchers.io) {
        val picked = movieSuggestions.idsFor(movie.likeThis(tmdb.isConfigured()), limit, now)
        val byId = movieDao.byIds(picked).associateBy { it.id }
        picked.mapNotNull(byId::get)
    }

    /** A show's More like this, as a film's: TMDB's recommendations, then genre matches. */
    suspend fun moreLikeThis(
        series: Series,
        limit: Int = MORE_LIKE_THIS_LIMIT,
        now: Long = System.currentTimeMillis(),
    ): List<Series> = withContext(dispatchers.io) {
        val picked = seriesSuggestions.idsFor(series.likeThis(tmdb.isConfigured()), limit, now)
        val byId = seriesDao.byIds(picked).associateBy { it.id }
        picked.mapNotNull(byId::get)
    }

    /** The viewer hid or showed a channel, on the TV or the web manager; dated, so the change can travel. */
    suspend fun setChannelHidden(id: Long, hidden: Boolean, now: Long = System.currentTimeMillis()) =
        channelDao.changeHidden(id, hidden, now)

    /** Sets (or clears, on blank) a channel's manual rename. Trimmed; a blank name clears it. */
    suspend fun setChannelCustomName(id: Long, name: String?) =
        channelDao.setCustomName(id, name?.trim()?.takeIf { it.isNotBlank() })

    /**
     * Puts a category's channels in the order of [ids], each one's position becoming its sortIndex,
     * in one transaction. Only channels whose place changed are written; returns how many were.
     */
    suspend fun setChannelOrder(ids: List<Long>): Int = channelDao.setOrder(ids)

    // --- Web channel manager: one-shot reads for the socket-thread server ------------------------
    // The manager server handles its HTTP requests off the UI thread and wants plain
    // lists, not Flows. These are read-only pass-throughs; every mutation still goes through the
    // suspend setters above (setChannelHidden, setChannelCustomName, setChannelOrder).

    /** Enabled providers, for the manager's source selector. */
    suspend fun enabledSources(): List<Source> = sourceDao.enabled()

    /** Every live category (raw, un-folded), for the manager's category list. */
    suspend fun liveCategories(): List<Category> = categoryDao.allByKind(StreamKind.LIVE)

    /** Channel counts per (source, category) — the number shown next to each category. */
    suspend fun categoryChannelCounts(): List<app.opentv.data.db.CategoryChannelCount> =
        channelDao.channelCountsByCategory()

    /** One category's channels, hidden included, optionally scoped to a single source. */
    suspend fun channelsInCategoryForManager(sourceId: Long?, categoryId: String): List<Channel> =
        channelDao.channelsInCategoryIncludingHidden(sourceId, categoryId)

    /**
     * Series episodes are fetched lazily — panels are slow and most series are never opened.
     * Episodes not stored before are stamped as first seen at [nowUtcMillis]. Returns false when the
     * fetch failed; a source with nothing to fetch hasn't failed.
     */
    suspend fun ensureEpisodes(
        source: Source,
        seriesId: String,
        nowUtcMillis: Long = System.currentTimeMillis(),
    ): Boolean = fetchEpisodes(source, seriesId, nowUtcMillis).isSuccess

    /**
     * [ensureEpisodes] with what went wrong when it fails, for a page that words it: a timeout and a
     * rejected login need different sentences.
     */
    suspend fun fetchEpisodes(
        source: Source,
        seriesId: String,
        nowUtcMillis: Long = System.currentTimeMillis(),
    ): Result<Unit> = when {
        source.kind == SourceKind.ADDONS -> fetchAddonEpisodes(source, seriesId, nowUtcMillis)
        !source.kind.carriesMoviesAndShows -> Result.success(Unit)
        else -> fetchSeries(source, seriesId, nowUtcMillis, storeEpisodes = true).map {}
    }

    /**
     * A show kept from an add-on has no panel: TMDB lists its episodes, stored as a Provider's are (ADR 0011),
     * of the seasons no Provider's Version of it carries (#683).
     */
    private suspend fun fetchAddonEpisodes(source: Source, seriesId: String, now: Long): Result<Unit> =
        withContext(dispatchers.io) {
            tmdb.storeAddonEpisodes(seriesDao.byProviderId(source.id, seriesId), now, database::addonSeasonsKept) {
                storeEpisodes(source, seriesId, it, now)
            }
        }

    /**
     * Asks the panel for [seriesId]'s `get_series_info`, storing its episodes when [storeEpisodes],
     * and returns its details, or the failure. One request serves both, so opening a series never asks
     * for the same reply twice. A reply without details has still answered: they're just empty.
     */
    private suspend fun fetchSeries(
        source: Source,
        seriesId: String,
        nowUtcMillis: Long,
        storeEpisodes: Boolean,
    ): Result<XtreamApi.SeriesInfo> = runCatching {
        val reply = api.seriesInfo(source, seriesId)
        if (storeEpisodes && reply.episodes.isNotEmpty()) storeEpisodes(source, seriesId, reply.episodes, nowUtcMillis)
        reply.info
    }
        .rethrowCancel()
        // The exception's kind only: some clients put the request's address, with the account's
        // login in it, in the message, and the browse backdrop can fail here on every highlight.
        .onFailure { Log.w(TAG, "Series info failed for series $seriesId: ${it.javaClass.simpleName}") }

    private suspend fun storeEpisodes(source: Source, seriesId: String, fetched: List<Episode>, nowUtcMillis: Long) {
        // Matched to the stored rows like a catalogue refresh: an upsert without the local id would
        // update nothing, and an episode must keep when it was first seen.
        val stored = episodeDao.forSeries(source.id, seriesId).associateBy { it.episodeId }
        episodeDao.upsertAll(
            fetched.map { ep ->
                stored[ep.episodeId]?.let { ep.copy(id = it.id, firstSeenMillis = it.firstSeenMillis) }
                    ?: ep.copy(firstSeenMillis = nowUtcMillis)
            },
        )
        // Never reached with an empty reply, which may be a struggling panel's and would delete them all.
        viewerLibrary.retired.episodes(source.id, seriesId, fetched.mapTo(HashSet()) { it.episodeId }) { version ->
            // Only once: what this fetch stores has nothing left out, so it never fetches again.
            ensureEpisodes(source, version.seriesId, nowUtcMillis)
        }
    }

    /** Live channels only — the fast path so the guide can show before VOD and the guide load. */
    suspend fun fetchLive(source: Source, nowUtcMillis: Long): SyncResult = withContext(dispatchers.io) {
        try {
            when (source.kind) {
                SourceKind.XTREAM -> syncXtreamLive(source, nowUtcMillis)
                SourceKind.M3U -> syncM3u(source, nowUtcMillis)
                SourceKind.STALKER -> syncStalkerLive(source, nowUtcMillis)
                // Never refreshed (enabledSources leaves it out): it has no channels, nor anywhere to ask.
                SourceKind.ADDONS -> SyncResult.Success(channelCount = 0, movieCount = 0, seriesCount = 0)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Catalogue sync failed for source ${source.id}: ${kindsOf(e)}")
            SyncResult.Failed(wording.ofProvider(e, R.string.error_catalogue), e)
        } catch (e: OutOfMemoryError) {
            // A list too big for the heap. The half-built list went with the frames that threw, so
            // the app carries on and the next sync can try again; a crash would help nobody. Logged
            // without the stack trace, whose text could need more memory than is left.
            Log.w(TAG, "Catalogue sync ran out of memory for source ${source.id}")
            val tv = R.string.error_channel_list_memory_tv
            SyncResult.Failed(wording.ofHardware(tv, R.string.error_channel_list_memory_device, OUT_OF_MEMORY), e)
        }
    }

    /**
     * Movies + series — best-effort, so a huge VOD list never costs anyone live TV. [VodFetch.complete]
     * says whether the lists all came back with something, so a failed fetch isn't remembered as
     * fresh; otherwise silent, since an account with no VOD is normal, not an error. The stored
     * update times have moved by the time this returns, so [detectNewEpisodes] gets this one chance
     * at [VodFetch.updated].
     */
    suspend fun fetchVod(source: Source, nowUtcMillis: Long): VodFetch = withContext(dispatchers.io) {
        if (!source.kind.carriesMoviesAndShows) return@withContext VodFetch(emptyList(), complete = true)
        runCatching { syncXtreamVod(source, nowUtcMillis) }
            .rethrowCancel()
            .onFailure { Log.w(TAG, "VOD sync failed for source ${source.id}", it) }
            .getOrElse { vodFailed(it, wording, settings) }
    }

    suspend fun detectNewEpisodes(source: Source, updated: List<Series>, nowUtcMillis: Long) =
        withContext(dispatchers.io) {
            viewerLibrary.newEpisodes.seriesUpdated(updated) { ensureEpisodes(source, it.seriesId, nowUtcMillis) }
        }

    private suspend fun syncXtreamLive(source: Source, nowUtcMillis: Long): SyncResult {
        // Authenticate first so a wrong password produces a clear message rather than
        // four separate confusing failures further down. Catch-up writes its start time in the zone
        // the panel says it runs in, which a panel can change, so it's kept from every sign-in.
        val account = api.authenticate(source)
        sourceDao.setServerTimeZone(source.id, account.timezone)

        val liveCategories = api.liveCategories(source)
        val categories = CategoryQualities(liveCategories.associate { it.id to it.name })
        // Decoded a batch at a time off the download, as movies and shows are: a very large line-up
        // held whole, as a string, a JSON tree and the channels at once, can run a stick's heap out.
        // Cleaning a channel looks at it alone, so it happens per batch too. The cleaned batches are
        // staged on disk and saved only once the whole reply has decoded: decoded inside the save's
        // transaction, they held SQLite's writer for the length of the decode, and progress and guide
        // writes queued behind it (#328). A reply cut off partway throws here, before anything's saved.
        val staged = api.liveStreams(source).use { list ->
            StagedBatches.stage(staging, Channel.serializer(), dispatchers) { stage ->
                list.forEachBatch { batch -> stage(normalized(batch, categories)) }
            }
        }
        val saved = staged.use { channelDao.replaceCatalogue(source.id, nowUtcMillis, it) }
        if (saved == 0) {
            return SyncResult.Failed(wording.of(R.string.error_no_channels, NO_CHANNELS), null)
        }

        categoryDao.upsertAll(liveCategories)
        sourceDao.markCatalogSynced(source.id, nowUtcMillis)
        return SyncResult.Success(saved, 0, 0)
    }

    /**
     * Stalker/Ministra live sync. Mirrors [syncXtreamLive] but the channels it stores carry a
     * [Channel.cmd] instead of a directly-playable URL — [PlaybackSources] mints the real URL at
     * play time. The handshake happens inside [StalkerApi] on first call; a bad MAC or URL throws
     * here with a clear message, caught by [fetchLive].
     */
    private suspend fun syncStalkerLive(source: Source, nowUtcMillis: Long): SyncResult {
        val liveCategories = stalkerApi.liveCategories(source)
        val channels = stalkerApi.liveChannels(source)
        if (channels.isEmpty()) {
            return SyncResult.Failed(wording.of(R.string.error_no_channels, NO_CHANNELS), null)
        }
        categoryDao.upsertAll(liveCategories)
        val categoryQualities = CategoryQualities(liveCategories.associate { it.id to it.name })
        channelDao.replaceCatalogue(source.id, normalized(channels, categoryQualities), nowUtcMillis)
        sourceDao.markCatalogSynced(source.id, nowUtcMillis)
        return SyncResult.Success(channels.size, 0, 0)
    }

    private suspend fun syncXtreamVod(source: Source, nowUtcMillis: Long): VodFetch {
        // VOD is optional: plenty of accounts have live TV only, and a 404 on get_vod_streams
        // must not cost the user their channel list. Movies and series are gated independently so
        // a user who only turned off, say, Series still gets their movie library refreshed.
        val moviesOn = settings.moviesEnabled.value
        val seriesOn = settings.seriesEnabled.value
        return VodFetch.of(
            if (moviesOn) fetchMovies(source) else null,
            if (seriesOn) fetchShows(source) else null,
        )
    }

    /** How far through saving a list: its [share], 0 to 1, and how many titles are [saved] so far. */
    data class SaveProgress(val share: Float, val saved: Int)

    /**
     * [source]'s movies, saved as in VodLists; the films' details then fill in in the background.
     * [progress] hears how far through saving the downloaded list it is.
     */
    suspend fun fetchMovies(source: Source, progress: (SaveProgress) -> Unit = {}): ListFetch =
        withContext(dispatchers.io) {
            val categories = fetchList { categoryDao.upsertAll(api.movieCategories(source)) }
            var count = 0
            val list = fetchList {
                val saved = api.movies(source).use { movieDao.save(source.id, it, progress) }
                count = saved.count
                // Only after a whole list: one that failed or was cut off threw before here.
                if (saved.count > 0) viewerLibrary.retired.movies(source.id, saved.stamp)
            }
            if (count > 0) fillGenresInBackground(source)
            ListFetch.of(count, list ?: categories, wording, R.string.error_movies_list)
        }

    /** [source]'s shows, saved as in VodLists, with [progress] as for [fetchMovies]. */
    suspend fun fetchShows(source: Source, progress: (SaveProgress) -> Unit = {}): ListFetch =
        withContext(dispatchers.io) {
            val categories = fetchList { categoryDao.upsertAll(api.seriesCategories(source)) }
            var saved = SavedSeries(0, emptyList(), stamp = 0)
            val list = fetchList {
                saved = api.series(source).use { seriesDao.save(source.id, it, progress) }
                if (saved.count > 0) {
                    viewerLibrary.retired.series(source.id, saved.stamp) { ensureEpisodes(source, it.seriesId) }
                }
            }
            if (saved.count > 0) fillGenresInBackground(source)
            ListFetch.of(saved.count, list ?: categories, wording, R.string.error_shows_list, saved.moved)
        }

    /** How many of [step]'s titles (movies or shows) [sourceId] has stored. */
    suspend fun storedCount(sourceId: Long, step: SetupStep): Int = when (step) {
        SetupStep.MOVIES -> movieDao.countForSource(sourceId)
        SetupStep.SHOWS -> seriesDao.countForSource(sourceId)
        SetupStep.CHANNELS, SetupStep.GUIDE -> 0
    }

    /** Why [fetch] failed, or null if it worked; anything but cancelling counts as a list that didn't come back. */
    private suspend fun fetchList(fetch: suspend () -> Unit): Throwable? = runCatching { fetch() }
        .rethrowCancel()
        .onFailure { Log.w(TAG, "A movie or show list failed", it) }
        .exceptionOrNull()

    /** Whether [fillGenresInBackground]'s film-details pass is running for any provider. */
    val fillingDetails: Boolean get() = sourcesGettingGenres.isNotEmpty()

    /** [fillGenresInBackground] for every provider that has films: Xtream's. */
    suspend fun fillEveryProvidersGenres() =
        enabledSources().filter { it.kind.carriesMoviesAndShows }.forEach(::fillGenresInBackground)

    /**
     * Works through [source]'s films not looked up in the background ([MovieGenres.fillAll]): the
     * catalogue is saved by now, and the genre rows and people's pages fill in as it goes. After a
     * sync, and whenever Movies or Shows opens or the app starts, so it carries on where it left off.
     * One job per source, one lookup after another, so a struggling panel doesn't get hundreds of
     * calls at once; asked again while it's running, it adds no second one.
     */
    fun fillGenresInBackground(source: Source) {
        if (!sourcesGettingGenres.add(source.id)) return
        background.launch {
            try {
                runCatching {
                    movieGenres.fillAll(source)
                }.onFailure { Log.w(TAG, "Movie genres failed for source ${source.id}", it) }
                runCatching {
                    seriesTmdb.fillAll(source)
                }.onFailure { Log.w(TAG, "Series TMDB look-ups failed for source ${source.id}", it) }
            } finally {
                sourcesGettingGenres.remove(source.id)
            }
        }
    }

    private suspend fun syncM3u(source: Source, nowUtcMillis: Long): SyncResult {
        val request = Request.Builder()
            .url(source.url)
            .header("User-Agent", source.userAgent)
            .build()

        val parsed = http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return SyncResult.Failed(wording.ofHttpStatus(response.code, R.string.error_catalogue), null)
            }
            val stream = response.body.byteStream()
            M3uParser.parse(stream, source.id)
        }

        if (parsed.channels.isEmpty()) {
            // Nothing touched: a playlist that briefly comes back empty, or with only films and
            // episodes, is a provider hiccup, and must not cost the viewer their channels.
            return SyncResult.Failed(wording.of(R.string.error_playlist_empty, NO_CHANNELS), null)
        }

        // Synthesise categories from group-title so the UI has something to group by.
        val categories = parsed.channels
            .mapNotNull { it.categoryId }
            .distinct()
            .sorted()
            .mapIndexed { index, name ->
                Category(
                    id = name,
                    sourceId = source.id,
                    name = name,
                    kind = StreamKind.LIVE,
                    sortIndex = index,
                )
            }

        categoryDao.upsertAll(categories)
        val categoryQualities = CategoryQualities(categories.associate { it.id to it.name })
        channelDao.replaceCatalogue(source.id, normalized(parsed.channels, categoryQualities), nowUtcMillis)
        // A playlist's categories are only its channels' group-titles, so one no channel is in any
        // more is a group the playlist dropped, or the films and shows an earlier version stored.
        categoryDao.deleteEmptyLive(source.id)

        // If the playlist declared its own guides and the user did not set one, adopt them, all of
        // them in the one address (see GuideAddresses), so one that's gone doesn't cost the guide.
        val declared = GuideAddresses.join(parsed.declaredEpgUrls)
        if (source.epgUrl.isNullOrBlank() && declared != null) {
            sourceDao.update(source.copy(epgUrl = declared))
        }

        sourceDao.markCatalogSynced(source.id, nowUtcMillis)
        return SyncResult.Success(parsed.channels.size, 0, 0)
    }

    /**
     * Stamps every channel with its normalised identity before it is stored.
     *
     * This one pass powers both headline features: [Channel.groupKey] folds quality
     * variants of a channel into a single row and is the join key for EPG matching, and
     * [Channel.displayName] is the cleaned name the UI shows instead of `UK| BBC ONE FHD`.
     */
    private fun normalized(channels: List<Channel>, categories: CategoryQualities): List<Channel> =
        channels.map { channel ->
            val n = ChannelNameNormalizer.normalize(channel.name)
            var rank = n.qualityRank
            var label = n.qualityLabel
            if (label.isEmpty() || rank == 0) {
                // Some providers put the quality in the CATEGORY, not the channel:
                // 'UK| GENERAL HD/RAW' and 'UK| GENERAL hevc' holding identically named
                // channels. Without this, the player's switch is four buttons all
                // reading 'Standard' — grouped correctly, labelled uselessly.
                val c = categories.of(channel.categoryId)
                if (c != null) {
                    if (label.isEmpty()) label = c.qualityLabel
                    if (rank == 0) rank = c.qualityRank
                }
            }
            channel.withGroupKey(n.channelKey).copy(
                displayName = n.baseName,
                qualityRank = rank,
                qualityLabel = label,
                // Providers ship decorative separator rows ('#### UK GENERAL ####') as
                // channels. They are headings, not channels — hide them on import.
                hidden = channel.hidden || isSeparatorRow(channel.name),
            )
        }

    /**
     * Each category's name normalised once, by its id: most channels carry no quality tag, and
     * thousands of them share a few hundred categories, so normalising the category's name again for
     * each was about a third of a big list's cleaning time (#751).
     */
    private class CategoryQualities(private val names: Map<String, String>) {
        private val normalised = HashMap<String, ChannelNameNormalizer.Normalized?>()

        fun of(categoryId: String?): ChannelNameNormalizer.Normalized? = categoryId?.let { id ->
            normalised.getOrPut(id) { names[id]?.let(ChannelNameNormalizer::normalize) }
        }
    }

    /** Decorative list headings: starts AND ends with a run of banner characters. */
    private fun isSeparatorRow(rawName: String): Boolean {
        val t = rawName.trim()
        return t.length >= 6 &&
            t.take(3).all { it in SEPARATOR_CHARS } &&
            t.takeLast(3).all { it in SEPARATOR_CHARS }
    }

    /**
     * Re-cleans every stored channel with the current normaliser, no network needed.
     *
     * displayName, groupKey, quality and separator-hiding are computed at import time, so a
     * change to the normaliser (a new superscript char, a new junk pattern) does not reach
     * channels already in the database until the next full catalogue sync — which can be
     * hours away. This runs the same pass over existing rows locally, so a code fix shows up
     * on the next launch instead of the next sync. Bump [NORMALIZER_VERSION] to trigger it.
     *
     * [beforeWrite] is for tests: it runs between reading the rows and writing them back, where a
     * refresh or a synced hidden channel can land.
     */
    suspend fun renormalizeAll(beforeWrite: suspend () -> Unit = {}): Int = withContext(dispatchers.io) {
        val existing = channelDao.everyRow()
        if (existing.isEmpty()) return@withContext 0

        val bySource = existing.groupBy { it.sourceId }
        var changed = 0
        for ((sourceId, channels) in bySource) {
            val names = CategoryQualities(categoryDao.liveNamesOf(sourceId).associate { it.id to it.name })
            val renamed = normalized(channels, names)
            // Only write rows that actually changed, to keep the write small.
            val diff = renamed.zip(channels).filter { (c, old) ->
                c.displayName != old.displayName ||
                    c.groupKey != old.groupKey ||
                    c.qualityLabel != old.qualityLabel ||
                    c.qualityRank != old.qualityRank ||
                    c.hidden != old.hidden
            }
            if (diff.isNotEmpty()) {
                beforeWrite()
                // One transaction, as a row's own UPDATE each would commit tens of thousands of times.
                channelDao.inTransaction {
                    channelDao.setCleaned(
                        diff.map { (c, _) ->
                            ChannelCleaned(
                                c.id,
                                c.displayName,
                                c.groupKey,
                                c.qualityLabel,
                                c.qualityRank,
                                searchName = SearchForm.ofChannel(c.name, c.displayName),
                            )
                        },
                    )
                    // Separator rows are hidden as they're found. Never un-hides: that's the viewer's.
                    diff.forEach { (c, old) -> if (c.hidden && !old.hidden) channelDao.setHidden(c.id, hidden = true) }
                }
                changed += diff.size
            }
        }
        Log.i(TAG, "Re-normalised $changed channels with the current normaliser")
        changed
    }

    /**
     * Switches an Xtream source's live-stream container (HLS ↔ MPEG-TS) and rewrites its live
     * channels' playback URLs in place, so the change takes effect immediately without a re-sync.
     *
     * Xtream only: an M3U source's channel URLs come straight from its playlist and must not be
     * rebuilt from credentials. The `channels` table is live-only (movies and series have their own
     * tables), so every row here is a live channel whose URL derives from [XtreamApi.liveStreamUrl].
     */
    suspend fun setLiveFormat(sourceId: Long, format: LiveStreamFormat) = withContext(dispatchers.io) {
        channelDao.switchLiveFormat(sourceId, format, api::liveStreamUrl)
    }

    suspend fun deleteSource(sourceId: Long) = withContext(dispatchers.io) {
        // One transaction: cut off partway, a provider would be left with no channels or no guide.
        database.withTransaction {
            channelDao.deleteForSource(sourceId)
            categoryDao.deleteForSource(sourceId)
            viewerLibrary.retired.sourceRemoved(sourceId)
            movieDao.deleteForSource(sourceId)
            seriesDao.deleteForSource(sourceId)
            episodeDao.deleteForSource(sourceId)
            guide.removeProviderFeed(sourceId)
            sourceDao.delete(sourceId)
        }
    }

    companion object {
        private const val TAG = "CatalogRepository"

        /** The detail line's code for a provider that answered with no channels at all. */
        private const val NO_CHANNELS = "NoChannels"
        private const val OUT_OF_MEMORY = "OutOfMemory"

        val SEPARATOR_CHARS = setOf('#', '*', '=', '~', '-', '_', '•', '█', '▓', '|')

        /**
         * Bump this whenever the normaliser changes in a way that should re-process
         * already-imported channels. The app compares it against a stored value on launch
         * and runs [renormalizeAll] once when it moves.
         *
         * Parental Lock keys categories by the normaliser's group key too, worked out on every
         * read, so a change that moves a category's key lifts its lock unless this moves:
         * [CategoryLockCarry.carry] then re-keys every lock from the category names it kept.
         * A change that alters any category's key without a bump shows locked ones with no PIN.
         */
        const val NORMALIZER_VERSION = 4
    }
}

/** About as many as fit across Home twice: enough to browse, few enough to stay recent. */
private const val RECENTLY_ADDED = 20

/**
 * [error]'s kind and its causes', for a log: a network failure's message can carry the provider's
 * host, and some clients put the request's address, with the account's login in it, there too.
 */
private fun kindsOf(error: Throwable): String =
    generateSequence(error) { it.cause }.take(MAX_LOGGED_CAUSES).joinToString(" < ") { it.javaClass.simpleName }

/** Far more than any client wraps a failure, and stops a cause that loops back on itself. */
private const val MAX_LOGGED_CAUSES = 5
private const val MORE_LIKE_THIS_LIMIT = 20

/**
 * This result, unless it failed by being cancelled: that's thrown on, so the caller stops rather than
 * going on as if the call had just failed. Out here, not in the class, as detekt counts the class's size.
 */
private fun <T> Result<T>.rethrowCancel(): Result<T> = onFailure { if (it is CancellationException) throw it }
