/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.core.AppDispatchers
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.db.SeriesPick
import app.opentv.data.db.TitlePick
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.SeriesRef
import kotlinx.coroutines.withContext

/** For you's computed rows for films or shows: Recommended, and a row for each genre with enough titles. */
data class ForYou<T>(val recommended: List<T>, val genreRows: List<GenreGroup<T>>)

/** How many titles Recommended holds. */
internal const val FOR_YOU_TITLES = 30

/** A genre gets a row once it has this many titles the Profile hasn't started. */
internal const val GENRE_ROW_MIN_TITLES = 8

/** The most titles a genre row holds. */
internal const val GENRE_ROW_TITLES = 20

/** The most ids one `IN (…)` list binds: well inside SQLite's bound-variable limit. */
internal const val IDS_PER_READ = 500

/** For you's rows as row ids, before their whole rows are loaded; see [ForYouFold]. */
internal class ForYouIds(val recommended: List<Long>, val genreRows: List<Pair<String, List<Long>>>) {
    /** Every id shown, each once: what [load] needs whole rows of. */
    val ids: List<Long> get() = (recommended + genreRows.flatMap { it.second }).distinct()

    /** These rows with [rows] standing in for their ids; a row deleted meanwhile is left out. */
    fun <T> load(rows: List<T>, idOf: (T) -> Long): ForYou<T> {
        val byId = rows.associateBy(idOf)
        return ForYou(
            recommended.mapNotNull(byId::get),
            genreRows.map { (genre, ids) -> GenreGroup(genre, ids.mapNotNull(byId::get)) },
        )
    }
}

/**
 * For you's computed rows, read from the database a page of narrow picks at a time ([pageSize] at
 * most) with only the winners' whole rows loaded, so however big the provider's catalogue, no read
 * holds more than a page.
 */
class ForYouRows internal constructor(
    database: OpenTvDatabase,
    private val dispatchers: AppDispatchers,
    private val pageSize: Int,
) {
    private val movieDao = database.movies()
    private val seriesDao = database.series()
    private val idsPerRead = minOf(IDS_PER_READ, pageSize)

    /**
     * For you's Recommended and genre rows for films (see [ForYouFold]): those sharing the most
     * genres with the ones the Profile has [started] (local ids) first, then a row per genre, the
     * genres of its [recent] ones (newest first) leading. A film started in any Version is gone from
     * them in all (#181). A film marked Unwatched isn't among [started], so it can come back.
     */
    suspend fun movieFeeds(
        titles: TitleIndex.Titles,
        started: Set<Long>,
        recent: List<Long>,
        limit: Int = FOR_YOU_TITLES,
        now: Long = System.currentTimeMillis(),
    ): ForYou<Movie> = withContext(dispatchers.default) {
        val ranking = Ranking(TitlePick::genre, TitlePick::rating, TitlePick::addedMillis, now)
        val startedAll = acrossVersions(started, titles::of)
        val recentIds = recent.toHashSet()
        val startedPicks = byIds(startedAll, movieDao::picksByIds)
        val affinity = genreAffinity(startedPicks, ranking, TitlePick::id, titles::of) { true }
        val fold = ForYouFold(
            ranking,
            TitlePick::id,
            titles::of,
            affinity,
            leftOut = { it.id in startedAll },
            leadKey = { it.id.takeIf(recentIds::contains) },
            limit = limit,
        )
        forEachPage(pageSize, TitlePick::id, movieDao::picksPage, fold::add)
        val rows = fold.rows(recent)
        rows.load(byIds(rows.ids, movieDao::byIds), Movie::id)
    }

    /**
     * For you's rows for shows, as [movieFeeds]. A [dismissed] show, one taken out of Continue
     * Watching, is neither offered, tallied nor leads the genre rows, which is stricter than a film
     * marked Unwatched, since that one can come back.
     */
    @Suppress("LongParameterList") // The titles, three parts of a Profile's history, and the limit and time tests set.
    suspend fun seriesFeeds(
        titles: TitleIndex.Titles,
        started: Set<SeriesRef>,
        dismissed: Set<SeriesRef>,
        recent: List<SeriesRef>,
        limit: Int = FOR_YOU_TITLES,
        now: Long = System.currentTimeMillis(),
    ): ForYou<Series> = withContext(dispatchers.default) {
        val ranking = Ranking(SeriesPick::genre, SeriesPick::rating, SeriesPick::addedMillis, now)
        val startedAll = acrossVersions(seriesIds(started), titles::of)
        val dismissedAll = acrossVersions(seriesIds(dismissed), titles::of)
        val recentRefs = recent.toHashSet()
        val startedPicks = byIds(startedAll, seriesDao::picksByIds)
        val affinity = genreAffinity(startedPicks, ranking, SeriesPick::id, titles::of) { it.id !in dismissedAll }
        val fold = ForYouFold(
            ranking,
            SeriesPick::id,
            titles::of,
            affinity,
            leftOut = { it.id in startedAll || it.id in dismissedAll },
            leadKey = { pick ->
                SeriesRef(pick.sourceId, pick.seriesId).takeIf { it in recentRefs && pick.id !in dismissedAll }
            },
            limit = limit,
        )
        forEachPage(pageSize, SeriesPick::id, seriesDao::picksPage, fold::add)
        val rows = fold.rows(recent)
        rows.load(byIds(rows.ids, seriesDao::byIds), Series::id)
    }

    /** The local ids of these shows: a Profile's history, read a source at a time. */
    private suspend fun seriesIds(refs: Set<SeriesRef>): List<Long> = refs.groupBy({ it.sourceId }, { it.seriesId })
        .flatMap { (sourceId, seriesIds) ->
            seriesIds.chunked(idsPerRead).flatMap { seriesDao.idsByProviderIds(sourceId, it) }
        }

    /** [read] of [ids], a page or [IDS_PER_READ] at a time, whichever is fewer. */
    private suspend fun <T> byIds(ids: Collection<Long>, read: suspend (List<Long>) -> List<T>): List<T> =
        ids.chunked(idsPerRead).flatMap { read(it) }
}

/**
 * Builds For you's rows from every title of one kind, offered a page at a time, keeping only what can
 * still make a row: per genre, its title count and its best [GENRE_ROW_TITLES]; Recommended's best
 * [limit] by [affinity], and its best [limit] by score alone for when nothing matches. A big
 * provider's library, held whole even as narrow picks, overflowed a Fire TV Stick's cursor window
 * many times over and left the garbage collector seconds of work (#693).
 *
 * Moving the ranking into SQL was rejected: genres are lists in one column, so it would need a table
 * of its own (a schema change), and the score depends on [Ranking.now].
 *
 * The rules are #181's and ADR 0007's. One row per title: of a title's Versions, its newest by
 * [Ranking.added], the first saved of those added together, stands for it, so a title's Versions are
 * held until every page is in. [leftOut] titles (started or dismissed in any Version) make no row and
 * aren't counted, but those [leadKey] names can still lead the genre rows. Ties fall by id, as they
 * did when every row was read newest first and sorted.
 */
@Suppress("LongParameterList") // What tells one kind's titles apart: a film's rules and a show's differ in each.
internal class ForYouFold<P : Any>(
    private val ranking: Ranking<P>,
    private val idOf: (P) -> Long,
    private val titleOf: (Long) -> TitleIndex.Title?,
    /** How many of the Profile's titles list each genre; see [genreAffinity]. */
    private val affinity: Map<String, Int>,
    private val leftOut: (P) -> Boolean,
    /**
     * What the Profile's recent titles name this one by, or null if it isn't one of them or can't
     * lead the genre rows: only those are kept, as every title's would be the whole library again.
     */
    private val leadKey: (P) -> Any?,
    private val limit: Int,
) {
    private val newestVersions = HashMap<TitleIndex.Title, P>()
    private val counts = HashMap<String, Int>()
    private val genreBest = HashMap<String, Best<Scored>>()
    private val matching = Best(limit, compareByDescending<Matched> { it.affinity }.thenBy(BEST_FIRST) { it.scored })
    private val topRated = Best(limit, BEST_FIRST)
    private val leads = HashMap<Any, P>()

    fun add(pick: P) {
        val title = titleOf(idOf(pick))
        if (title == null || title.versionIds.size < 2) {
            take(pick)
        } else {
            newestVersions.merge(title, pick) { kept, other -> if (newer(other, kept)) other else kept }
        }
    }

    /**
     * The rows, once every title has been [add]ed, the genres of [recent] (the titles the Profile
     * played last, newest first, named as [leadKey] names them) leading.
     */
    fun rows(recent: List<Any>): ForYouIds {
        newestVersions.values.forEach(::take)
        newestVersions.clear()
        val shown = counts.filterValues { it >= GENRE_ROW_MIN_TITLES }
        val leading = recent.asSequence()
            .mapNotNull(leads::get)
            .flatMap { splitGenres(ranking.genre(it)) }
            .filter { it in shown }
        val others = shown.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        val genreRows = (leading + others).distinct()
            .map { genre -> genre to genreBest.getValue(genre).items().map { it.id } }
            .toList()
        val recommended = matching.items().map { it.scored.id }.ifEmpty { topRated.items().map { it.id } }
        return ForYouIds(recommended, genreRows)
    }

    private fun newer(pick: P, than: P): Boolean {
        val added = ranking.added(pick)
        val thanAdded = ranking.added(than)
        return added > thanAdded || (added == thanAdded && idOf(pick) < idOf(than))
    }

    private fun take(pick: P) {
        leadKey(pick)?.let { leads[it] = pick }
        if (leftOut(pick)) return
        // Scored once each, rather than on every comparison.
        val scored = Scored(idOf(pick), ranking.score(pick), ranking.added(pick))
        val genres = splitGenres(ranking.genre(pick))
        for (genre in genres) {
            counts[genre] = (counts[genre] ?: 0) + 1
            genreBest.getOrPut(genre) { Best(GENRE_ROW_TITLES, BEST_FIRST) }.offer(scored)
        }
        topRated.offer(scored)
        val match = genres.sumOf { affinity[it] ?: 0 }
        if (match > 0) matching.offer(Matched(scored, match))
    }

    private class Scored(val id: Long, val score: Double, val added: Long)

    private class Matched(val scored: Scored, val affinity: Int)

    private companion object {
        /** [Ranking.byScore]'s order, then by id. */
        val BEST_FIRST = compareByDescending<Scored> { it.score }.thenByDescending { it.added }.thenBy { it.id }
    }
}

/**
 * How many of a Profile's titles list each genre, from [picks], every Version of the titles it has
 * started, read by id: each title counted once, by its newest Version's genres as [ForYouFold] keeps
 * it, and only those [tallied] keeps.
 */
internal fun <P> genreAffinity(
    picks: List<P>,
    ranking: Ranking<P>,
    idOf: (P) -> Long,
    titleOf: (Long) -> TitleIndex.Title?,
    tallied: (P) -> Boolean,
): Map<String, Int> {
    val newest = picks.groupBy { titleOf(idOf(it)) ?: idOf(it) }.values.map { versions ->
        versions.minWith(compareByDescending(ranking.added).thenBy(idOf))
    }
    val affinity = HashMap<String, Int>()
    for (pick in newest) {
        if (!tallied(pick)) continue
        for (genre in splitGenres(ranking.genre(pick))) affinity[genre] = (affinity[genre] ?: 0) + 1
    }
    return affinity
}

/** [ids] and every other Version of the titles they're Versions of. */
internal fun acrossVersions(ids: Collection<Long>, titleOf: (Long) -> TitleIndex.Title?): Set<Long> =
    ids.flatMapTo(HashSet()) { id -> titleOf(id)?.versionIds?.asList() ?: listOf(id) }

/** Every row [read] returns, a page of at most [pageSize] at a time, each read from after the last one's last id. */
internal suspend fun <P> forEachPage(
    pageSize: Int,
    idOf: (P) -> Long,
    read: suspend (after: Long, pageSize: Int) -> List<P>,
    each: (P) -> Unit,
) {
    var after = Long.MIN_VALUE
    do {
        val page = read(after, pageSize)
        page.forEach(each)
        page.lastOrNull()?.let { after = idOf(it) }
    } while (page.size >= pageSize)
}

/** Best first, at most [room], however many are offered: a sorted list each offer goes into by binary search. */
private class Best<E>(private val room: Int, private val order: Comparator<E>) {
    private val kept = ArrayList<E>(room + 1)

    fun offer(item: E) {
        val at = kept.binarySearch(item, order).let { if (it < 0) -it - 1 else it }
        if (at < room) {
            kept.add(at, item)
            if (kept.size > room) kept.removeAt(kept.lastIndex)
        }
    }

    fun items(): List<E> = kept
}
