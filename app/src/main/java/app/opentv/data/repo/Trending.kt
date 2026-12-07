/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import android.content.SharedPreferences
import androidx.core.content.edit
import app.opentv.core.AppDispatchers
import app.opentv.data.db.LikeThisPicks
import app.opentv.data.db.MOVIES_TABLE
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.db.SERIES_TABLE
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.StreamKind
import app.opentv.data.model.knownTmdbId
import app.opentv.data.remote.TmdbClient
import app.opentv.data.remote.trendingIds
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Films and shows, the kinds that trend. */
internal val TRENDING_KINDS = listOf(StreamKind.MOVIE, StreamKind.SERIES)

/** [films] for a film, [shows] for a show: the one place Trending tells its two kinds apart. */
internal fun <T> StreamKind.trendingPick(films: T, shows: T): T = if (this == StreamKind.SERIES) shows else films

/** Where this week's trending titles come from: TMDB, through Settee's own key. */
interface TrendingSource {
    /** False in a build without a TMDB Key: then nothing is asked and nothing trends. */
    val isConfigured: Boolean

    /** The TMDB ids of this week's trending films, or shows for [StreamKind.SERIES], most trending first. */
    suspend fun trendingIds(kind: StreamKind): Result<List<String>>
}

/** [TrendingSource] from TMDB, whose client blocks, so it's asked on the IO threads. */
class TmdbTrending(private val tmdb: TmdbClient, private val dispatchers: AppDispatchers) : TrendingSource {
    override val isConfigured: Boolean get() = tmdb.isConfigured()

    override suspend fun trendingIds(kind: StreamKind): Result<List<String>> = withContext(dispatchers.io) {
        tmdb.trendingIds(isMovie = kind.trendingPick(films = true, shows = false)).map { it.orEmpty() }
    }
}

/**
 * The trending lists this device last fetched, and when. Kept in preferences rather than a table: two
 * lists of at most 100 ids need no query, and a table would need a migration (#334). Each device keeps
 * its own; they're not a Profile's and never synced, as every device can ask TMDB itself.
 */
class TrendingStore(private val prefs: SharedPreferences) {
    /** One kind's list, TMDB's ids in its order, fetched at [fetchedMillis]. */
    data class Saved(val ids: List<String>, val fetchedMillis: Long)

    private val saved = TRENDING_KINDS.associateWith { MutableStateFlow(read(it)) }

    fun observe(kind: StreamKind): StateFlow<Saved?> = saved.getValue(kind).asStateFlow()

    fun save(kind: StreamKind, list: Saved) {
        prefs.edit {
            putString(idsKey(kind), list.ids.joinToString(","))
            putLong(fetchedKey(kind), list.fetchedMillis)
        }
        saved.getValue(kind).value = list
    }

    private fun read(kind: StreamKind): Saved? {
        if (!prefs.contains(fetchedKey(kind))) return null
        val ids = prefs.getString(idsKey(kind), null).orEmpty().split(',').filter { it.isNotEmpty() }
        return Saved(ids, prefs.getLong(fetchedKey(kind), 0))
    }

    private fun idsKey(kind: StreamKind) = "trending_${kind.name.lowercase()}_ids"

    private fun fetchedKey(kind: StreamKind) = "trending_${kind.name.lowercase()}_fetched"
}

/**
 * Trending (GLOSSARY.md): this week's trending films and shows, as TMDB ranks them, among those the
 * Providers carry. The same for every Profile, so Movies' and Shows' rows and Home's read it alike.
 *
 * Matched by TMDB id each time the saved lists, the locks or the catalogue change, never stored as
 * titles: one cover per title (ADR 0007), in TMDB's order, at most [MOST_SHOWN], and none at all under
 * [FEWEST_SHOWN], as a row of two covers looks broken rather than short.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LongParameterList") // dispatchers and changes are only passed by the app and by tests.
class Trending(
    private val db: OpenTvDatabase,
    private val source: TrendingSource,
    private val store: TrendingStore,
    /** The Parental Lock's locked category keys, empty while the session is unlocked. */
    private val locked: Flow<Set<String>>,
    private val clock: () -> Long,
    private val dispatchers: AppDispatchers = AppDispatchers(),
    /**
     * Emits when [kind]'s titles may have changed. The app passes the title index's regroupings, which
     * come only when the catalogue settles, rather than the table's every write: the pass filling in
     * films' details writes every few seconds for hours.
     */
    private val changes: (kind: StreamKind) -> Flow<*> = { kind ->
        db.invalidationTracker.createFlow(kind.trendingPick(films = MOVIES_TABLE, shows = SERIES_TABLE))
    },
) {
    private val refreshing = Mutex()

    /**
     * Asks TMDB for a kind's list when the saved one is a day old or more (or from a clock now behind
     * it), replacing it only once the new one has come: offline, the last list stays. Never without a
     * TMDB Key.
     */
    suspend fun refreshIfDue() {
        if (!source.isConfigured) return
        refreshing.withLock {
            for (kind in TRENDING_KINDS) {
                val now = clock()
                val last = store.observe(kind).value?.fetchedMillis
                if (last != null && now >= last && now - last < REFRESH_MILLIS) continue
                source.trendingIds(kind).onSuccess { ids -> store.save(kind, TrendingStore.Saved(ids, now)) }
            }
        }
    }

    /**
     * [refreshIfDue] now and again whenever a list next falls due, for as long as the caller keeps it,
     * so a device left on Home with the app open still gets each day's list. Asleep in a delay between
     * times rather than looking: a timer, not WorkManager, as the lists only matter while they're shown,
     * and showing them starts this. A list that didn't come is asked for again an hour later.
     */
    suspend fun keepFresh() {
        if (!source.isConfigured) return
        while (true) {
            refreshIfDue()
            val now = clock()
            val due = TRENDING_KINDS.minOf { kind ->
                store.observe(kind).value?.fetchedMillis?.takeIf { it <= now }?.plus(REFRESH_MILLIS) ?: now
            }
            delay(if (due > now) due - now else RETRY_MILLIS)
        }
    }

    /**
     * Whether [kind]'s row may show: a saved list long enough for one, read without matching it, so Home
     * can hold the row's place while it's matched. A list whose titles the Providers lack still says yes.
     */
    fun mayShow(kind: StreamKind): Flow<Boolean> = if (source.isConfigured) {
        store.observe(kind).map { it != null && it.ids.size >= FEWEST_SHOWN }.distinctUntilChanged()
    } else {
        flowOf(false)
    }

    /** This week's trending films the Providers carry, most trending first; empty when there's no row. */
    fun movies(): Flow<List<Movie>> = matched(films)

    /** As [movies], for shows. */
    fun shows(): Flow<List<Series>> = matched(series)

    private class CoverFacts(val id: Long, val sourceId: Long, val categoryId: String?, val tmdbId: String?)

    /** How one kind's titles are read for matching: their table's picks and rows, and a row's [CoverFacts]. */
    private class Readers<T>(
        val kind: StreamKind,
        val picks: LikeThisPicks,
        val rows: suspend (List<Long>) -> List<T>,
        val facts: (T) -> CoverFacts,
    )

    private val films = Readers(StreamKind.MOVIE, db.movies(), db.movies()::byIds) {
        CoverFacts(it.id, it.sourceId, it.categoryId, it.tmdbId)
    }

    private val series = Readers(StreamKind.SERIES, db.series(), db.series()::byIds) {
        CoverFacts(it.id, it.sourceId, it.categoryId, it.tmdbId)
    }

    private fun <T> matched(readers: Readers<T>): Flow<List<T>> {
        if (!source.isConfigured) return flowOf(emptyList())
        return combine(store.observe(readers.kind), locked, changes(readers.kind)) { saved, locks, _ ->
            saved?.ids to locks
        }
            .mapLatest { (ids, locks) -> match(readers, ids.orEmpty().take(MOST_ASKED), locks) }
            .distinctUntilChanged()
            .flowOn(dispatchers.io)
    }

    private suspend fun <T> match(readers: Readers<T>, ids: List<String>, locks: Set<String>): List<T> {
        if (ids.isEmpty()) return emptyList()
        val rank = ids.withIndex().associate { (index, id) -> id to index }
        // Every Version of each trending title the Providers carry: a few hundred rows at most.
        val versions = readers.picks.picksWithTmdbIds(ids).map { it.id }
            .chunked(BY_IDS_MOST)
            .flatMap { readers.rows(it) }
        val lockedTitles = LockedTitles(db, locks)
        val shown = versions
            .map { it to readers.facts(it) }
            .filter { (_, f) -> !lockedTitles.has(readers.kind, f.sourceId, f.categoryId) }
            // One cover per title, its first stored Version, so the cover doesn't change between reads.
            .sortedWith(compareBy({ rank[knownTmdbId(it.second.tmdbId)] ?: Int.MAX_VALUE }, { it.second.id }))
            .distinctBy { (_, f) -> knownTmdbId(f.tmdbId) }
            .take(MOST_SHOWN)
            .map { it.first }
        return if (shown.size < FEWEST_SHOWN) emptyList() else shown
    }

    companion object {
        /** A row's most covers. */
        const val MOST_SHOWN = 20

        /** Fewer matches than this and there's no row. */
        const val FEWEST_SHOWN = 5

        /** TMDB's top 100, well inside SQLite's bound-variable limit. */
        private const val MOST_ASKED = 100

        /** What [app.opentv.data.db.MovieDao.byIds] takes at a time. */
        private const val BY_IDS_MOST = 500

        private val REFRESH_MILLIS = TimeUnit.DAYS.toMillis(1)

        /** How long [keepFresh] waits to ask again for a list that didn't come. */
        private val RETRY_MILLIS = TimeUnit.HOURS.toMillis(1)
    }
}
