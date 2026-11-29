/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.data.db.PICKS_PAGE_SIZE
import app.opentv.data.db.TitlePick
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.knownTmdbId
import app.opentv.data.model.recommendedTmdbIds
import kotlinx.coroutines.flow.flow

/** What a title's More like this is chosen for: a film or a show, as far as choosing reads it. */
internal data class LikeThis(
    val id: Long,
    val sourceId: Long,
    val categoryId: String?,
    val genre: String?,
    val tmdbId: String?,
    /** TMDB's recommendations, in its order; empty when they don't count (no key, no TMDB id). */
    val recommended: List<String>,
)

internal fun Movie.likeThis(withTmdb: Boolean) = LikeThis(
    id = id,
    sourceId = sourceId,
    categoryId = categoryId,
    genre = genre,
    tmdbId = knownTmdbId(tmdbId),
    recommended = if (withTmdb && knownTmdbId(tmdbId) != null) recommendedTmdbIds else emptyList(),
)

internal fun Series.likeThis(withTmdb: Boolean) = LikeThis(
    id = id,
    sourceId = sourceId,
    categoryId = categoryId,
    genre = genre,
    tmdbId = knownTmdbId(tmdbId),
    recommended = if (withTmdb && knownTmdbId(tmdbId) != null) recommendedTmdbIds else emptyList(),
)

/**
 * Chooses a film's or a show's More like this from one kind's table, read as [TitlePick]s a page at a
 * time so a big provider's tens of thousands of dramas are never loaded at once on a Fire TV Stick.
 *
 * TMDB's recommendations come first, the title's own provider's before another's (another's may not
 * play the same), then in TMDB's order; genre matches fill the rest, so a title TMDB knows little
 * like still gets a full row. One cover per title, matched by TMDB id (ADR 0007), and never the
 * title itself or another Version of it.
 */
internal class MoreLikeThis(
    private val sharingGenre: suspend (genre: String, excludeId: Long, after: Long, pageSize: Int) -> List<TitlePick>,
    private val inCategory: suspend (
        sourceId: Long,
        categoryId: String?,
        excludeId: Long,
        after: Long,
        pageSize: Int,
    ) -> List<TitlePick>,
    private val withTmdbIds: suspend (List<String>) -> List<TitlePick>,
    /** How many candidates one read returns at most; see [PICKS_PAGE_SIZE]. */
    private val pageSize: Int = PICKS_PAGE_SIZE,
) {
    /** The ids of [title]'s suggestions, best first, at most [limit]. */
    suspend fun idsFor(title: LikeThis, limit: Int, now: Long): List<Long> {
        val picked = LinkedHashMap<Long, TitlePick>()
        val titles = HashSet<String>().apply { title.tmdbId?.let(::add) }
        fun take(pick: TitlePick) {
            if (picked.size >= limit || pick.id == title.id || pick.id in picked) return
            val tmdbId = knownTmdbId(pick.tmdbId)
            if (tmdbId != null && !titles.add(tmdbId)) return
            picked[pick.id] = pick
        }
        recommended(title).forEach(::take)
        if (picked.size < limit) {
            sharingGenres(title, now, Best(limit - picked.size, picked.keys, titles)).forEach(::take)
        }
        return picked.keys.toList()
    }

    private suspend fun recommended(title: LikeThis): List<TitlePick> {
        val ids = title.recommended.filter { it != title.tmdbId }.distinct()
        if (ids.isEmpty()) return emptyList()
        val place = ids.withIndex().associate { (index, id) -> id to index }
        return withTmdbIds(ids).sortedWith(
            compareByDescending<TitlePick> { it.sourceId == title.sourceId }
                .thenBy { place[knownTmdbId(it.tmdbId)] ?: Int.MAX_VALUE }
                .thenBy { it.id },
        )
    }

    /**
     * Ranked by the rules For you uses ([score]), after the two that matter more for "like this": its
     * own provider's first, then those sharing the most of its genres. With no genre, its category's.
     * Each page goes into [best] and is dropped, so only the winners are kept, however many match.
     */
    private suspend fun sharingGenres(title: LikeThis, now: Long, best: Best): List<TitlePick> {
        val genres = splitGenres(title.genre)
        val ranking = Ranking(TitlePick::genre, TitlePick::rating, TitlePick::addedMillis, now)
        val order = compareByDescending<Candidate> { it.pick.sourceId == title.sourceId }
            .thenByDescending { it.shared }
            .then(compareBy(ranking.byScore) { it.pick })
            // Where it stood when every match was read at once and sorted (a stable sort): the
            // first genre it matched, then by id, so ties fall as they did then.
            .thenBy { it.genreIndex }
            .thenBy { it.pick.id }
        if (genres.isEmpty()) {
            pages { after -> inCategory(title.sourceId, title.categoryId, title.id, after, pageSize) }
                .collect { best.offer(Candidate(it, shared = 0, genreIndex = 0), order) }
        } else {
            genres.forEachIndexed { index, genre ->
                pages { after -> sharingGenre(genre, title.id, after, pageSize) }.collect { pick ->
                    val shared = splitGenres(pick.genre).count(genres::contains)
                    if (shared > 0) best.offer(Candidate(pick, shared, index), order)
                }
            }
        }
        return best.picks()
    }

    /** Every row [read] returns, a page at a time, each page read from after the last one's last id. */
    private fun pages(read: suspend (after: Long) -> List<TitlePick>) = flow {
        var after = Long.MIN_VALUE
        do {
            val page = read(after)
            page.forEach { emit(it) }
            page.lastOrNull()?.let { after = it.id }
        } while (page.size >= pageSize)
    }

    private class Candidate(val pick: TitlePick, val shared: Int, val genreIndex: Int)

    /**
     * The best [room] candidates so far, one per TMDB id, leaving out [takenIds] and [takenTmdbIds],
     * which [idsFor] has already filled the row with: so the row still fills to its limit, as it did
     * when every candidate was kept. A title matching two genres comes again in the second's pages,
     * ranked lower there (a later genre), so its first, better, offer is the one that counts.
     */
    private class Best(val room: Int, val takenIds: Set<Long>, val takenTmdbIds: Set<String>) {
        private val kept = ArrayList<Candidate>(room + 1)

        fun offer(candidate: Candidate, order: Comparator<Candidate>) {
            val pick = candidate.pick
            val tmdbId = knownTmdbId(pick.tmdbId)
            val taken = pick.id in takenIds || (tmdbId != null && tmdbId in takenTmdbIds)
            val same = kept.firstOrNull {
                it.pick.id == pick.id || (tmdbId != null && knownTmdbId(it.pick.tmdbId) == tmdbId)
            }
            if (taken || (same != null && order.compare(candidate, same) >= 0)) return
            // Better than a kept one, so it lands inside the room that one leaves.
            same?.let(kept::remove)
            val at = kept.binarySearch(candidate, order).let { if (it < 0) -it - 1 else it }
            if (at < room) {
                kept.add(at, candidate)
                if (kept.size > room) kept.removeAt(kept.lastIndex)
            }
        }

        fun picks(): List<TitlePick> = kept.map { it.pick }
    }
}
