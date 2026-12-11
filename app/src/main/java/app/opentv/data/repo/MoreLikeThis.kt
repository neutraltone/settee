/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.data.db.CATALOGUE_PAGE_SIZE
import app.opentv.data.db.LikeThisPicks
import app.opentv.data.db.TitlePick
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.knownTmdbId
import app.opentv.data.model.recommendedTmdbIds
import app.opentv.data.parser.SearchForm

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
    /** The films' table or the shows'. */
    private val candidates: LikeThisPicks,
    /** How many candidates one read returns at most; see [CATALOGUE_PAGE_SIZE]. */
    private val pageSize: Int = CATALOGUE_PAGE_SIZE,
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
            sharingGenres(title, now, Taken(limit - picked.size, picked.keys, titles)).forEach(::take)
        }
        return picked.keys.toList()
    }

    private suspend fun recommended(title: LikeThis): List<TitlePick> {
        val ids = title.recommended.filter { it != title.tmdbId }.distinct()
        if (ids.isEmpty()) return emptyList()
        val place = ids.withIndex().associate { (index, id) -> id to index }
        return candidates.picksWithTmdbIds(ids).sortedWith(
            compareByDescending<TitlePick> { it.sourceId == title.sourceId }
                .thenBy { place[knownTmdbId(it.tmdbId)] ?: Int.MAX_VALUE }
                .thenBy { it.id },
        )
    }

    /**
     * Ranked by the rules For you uses ([score]), after the two that matter more for "like this": its
     * own provider's first, then those sharing the most of its genres. With no genre, its category's.
     * Each page goes into the best [Taken.room] and is dropped, so only the winners are kept, however
     * many match. One per TMDB id: a title matching two genres comes again in the second's pages,
     * ranked lower there (a later genre), so its first, better, offer is the one that counts.
     */
    private suspend fun sharingGenres(title: LikeThis, now: Long, taken: Taken): List<TitlePick> {
        val genres = splitGenres(title.genre)
        val ranking = Ranking(TitlePick::genre, TitlePick::rating, TitlePick::addedMillis, now)
        val order = compareByDescending<Candidate> { it.pick.sourceId == title.sourceId }
            .thenByDescending { it.shared }
            .then(compareBy(ranking.byScore) { it.pick })
            // Where it stood when every match was read at once and sorted (a stable sort): the
            // first genre it matched, then by id, so ties fall as they did then.
            .thenBy { it.genreIndex }
            .thenBy { it.pick.id }
        val best = TopRanked(taken.room, order, Candidate::sameTitle)
        fun offer(candidate: Candidate) {
            if (!taken.has(candidate)) best.offer(candidate)
        }
        if (genres.isEmpty()) {
            forEachPage(
                pageSize,
                TitlePick::id,
                { after, size -> candidates.picksInCategory(title.sourceId, title.categoryId, title.id, after, size) },
            ) { offer(Candidate(it, shared = 0, genreIndex = 0)) }
        } else {
            genres.forEachIndexed { index, genre ->
                forEachPage(
                    pageSize,
                    TitlePick::id,
                    { after, size ->
                        candidates.picksSharingGenre(SearchForm.escapedForLike(genre), title.id, after, size)
                    },
                ) { pick ->
                    val shared = splitGenres(pick.genre).count(genres::contains)
                    if (shared > 0) offer(Candidate(pick, shared, index))
                }
            }
        }
        return best.items().map { it.pick }
    }

    private class Candidate(val pick: TitlePick, val shared: Int, val genreIndex: Int) {
        // Worked out once each, rather than on every comparison with what's kept.
        val tmdbId: String? = knownTmdbId(pick.tmdbId)

        fun sameTitle(other: Candidate): Boolean =
            pick.id == other.pick.id || (tmdbId != null && tmdbId == other.tmdbId)
    }

    /**
     * The [room] left in the row, and what [idsFor] has already filled it with, by id and TMDB id: left
     * out of the genre matches, so the row still fills to its limit, as it did when every candidate
     * was kept.
     */
    private class Taken(val room: Int, val ids: Set<Long>, val tmdbIds: Set<String>) {
        fun has(candidate: Candidate): Boolean =
            candidate.pick.id in ids || (candidate.tmdbId != null && candidate.tmdbId in tmdbIds)
    }
}
