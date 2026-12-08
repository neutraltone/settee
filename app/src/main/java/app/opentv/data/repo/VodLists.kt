/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.core.AppDispatchers
import app.opentv.data.db.MovieDao
import app.opentv.data.db.SeriesDao
import app.opentv.data.db.StagedBatches
import app.opentv.data.db.lastOfEach
import app.opentv.data.db.partitionUnchanged
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.joinRecommendations
import app.opentv.data.model.tmdbIdOr
import app.opentv.data.remote.TmdbMeta
import app.opentv.data.remote.XtreamApi

// How a downloaded movie or series list is saved.
//
// Each list is read off its download a batch at a time (see XtreamApi.CatalogueList) and staged on disk
// (StagedTitles' `staged`), decoded, before it's saved, as live channels are: decoded inside the save's transaction,
// a big provider's 40,000 films held SQLite's writer for the length of the decode, and the guide,
// progress and the matcher queued behind it (#750). Staged a batch to a line, so no step holds every
// film, plot and cast included, at once. The staged list is then saved in one transaction: a
// transaction a batch would reload every screen watching movies a hundred times on a big list, and a
// list cut off halfway throws while it's staged, so it saves nothing, as it always has.
//
// Fresh rows carry no local id, so each is matched to the row it replaces: the save then updates that
// row instead of inserting a second one of the same (source, provider id), keeps the local id that
// resume points hang off, and keeps what detail opens filled in. The rows are looked up a batch at a
// time too, since loading every stored title to match against costs as much memory as the list.
//
// Each saved title is stamped with the refresh, so once a whole list has been saved the titles of that
// source with an older stamp are the ones the provider no longer lists, and RetiredTitles deletes them.
// A title the provider lists as it's stored is only stamped, a batch's at once, not saved again:
// rewriting every column of every stored title, plot, cast and three indexes included, was most of a big
// provider's refresh on a Fire TV Stick (#720), and nearly every title a refresh lists is unchanged.
//
// A list that fails or is cut off throws, saving and stamping nothing, and an empty list stamps nothing,
// so neither deletes anything.

/** How many movies a list had, a film listed twice counted once, and the stamp each of them was saved with. */
internal data class SavedMovies(val count: Int, val stamp: Long)

/** Saves [list] as [sourceId]'s movies, each stamped as listed by this refresh ([refreshStamp]). */
internal suspend fun MovieDao.save(
    sourceId: Long,
    list: StagedBatches<Movie>,
    progress: (CatalogRepository.SaveProgress) -> Unit = {},
    now: Long = System.currentTimeMillis(),
    dispatchers: AppDispatchers = AppDispatchers(),
): SavedMovies {
    var stamp = 0L
    val counter = SaveCounter(list.count, progress)
    list.readAhead(dispatchers) { batches ->
        inTransaction {
            stamp = refreshStamp(lastSeenOf(sourceId), now)
            for (batch in batches) {
                val rows = lastOfEach(batch) { it.streamId }
                val stored = byProviderIds(sourceId, rows.map { it.streamId }).associateBy { it.streamId }
                val merged = rows.map { it.over(stored[it.streamId]) }
                val (same, changed) = partitionUnchanged(merged, stored, Movie::streamId) {
                    copy(lastSeenMillis = it.lastSeenMillis)
                }
                if (same.isNotEmpty()) stampSeen(same.map { it.id }, stamp)
                upsertAll(changed.map { it.copy(lastSeenMillis = stamp) })
                counter.batchDone(batch.size, saved = rows.count { stored[it.streamId]?.lastSeenMillis != stamp })
            }
        }
    }
    return SavedMovies(counter.saved, stamp)
}

/**
 * How many series a list had, as [SavedMovies] counts films, the ones the provider updated since they
 * were last saved, and their stamp.
 */
internal data class SavedSeries(val count: Int, val moved: List<Series>, val stamp: Long)

/** Saves [list] as [sourceId]'s series, stamped as [MovieDao.save] stamps movies. */
internal suspend fun SeriesDao.save(
    sourceId: Long,
    list: StagedBatches<Series>,
    progress: (CatalogRepository.SaveProgress) -> Unit = {},
    now: Long = System.currentTimeMillis(),
    dispatchers: AppDispatchers = AppDispatchers(),
): SavedSeries {
    var stamp = 0L
    val counter = SaveCounter(list.count, progress)
    val moved = mutableListOf<Series>()
    list.readAhead(dispatchers) { batches ->
        inTransaction {
            stamp = refreshStamp(lastSeenOf(sourceId), now)
            for (batch in batches) {
                val rows = lastOfEach(batch) { it.seriesId }
                val stored = byProviderIds(sourceId, rows.map { it.seriesId }).associateBy { it.seriesId }
                val merged = rows.map { it.over(stored[it.seriesId]) }
                val (same, changed) = partitionUnchanged(merged, stored, Series::seriesId) {
                    copy(lastSeenMillis = it.lastSeenMillis)
                }
                if (same.isNotEmpty()) stampSeen(same.map { it.id }, stamp)
                upsertAll(changed.map { it.copy(lastSeenMillis = stamp) })
                counter.batchDone(batch.size, saved = rows.count { stored[it.seriesId]?.lastSeenMillis != stamp })
                // A show seen for the first time has nobody caught up on it, so only ones that moved.
                merged.filterTo(moved) { it.addedMillis > (stored[it.seriesId]?.addedMillis ?: Long.MAX_VALUE) }
            }
        }
    }
    return SavedSeries(counter.saved, moved, stamp)
}

/**
 * How far through saving a list of [total] rows, for [progress]. The bar moves on the rows read, so it
 * reaches its end; the count is of titles saved, a title the list gives twice counted once: twice in a
 * batch it's saved once, and in a later batch it's met already stamped by this refresh.
 */
private class SaveCounter(private val total: Int, private val progress: (CatalogRepository.SaveProgress) -> Unit) {
    private var read = 0

    var saved = 0
        private set

    fun batchDone(rows: Int, saved: Int) {
        read += rows
        this.saved += saved
        progress(CatalogRepository.SaveProgress(read.toFloat() / total, this.saved))
    }
}

/**
 * The stamp a refresh saves its titles with: the time, unless a source's titles already carry that time
 * or later. Two refreshes in one millisecond, or a TV whose clock was put back, would otherwise stamp
 * titles the provider dropped no older than the ones it still lists, and nothing would ever be deleted.
 */
internal fun refreshStamp(lastSeen: Long?, now: Long): Long = maxOf(now, (lastSeen ?: 0L) + 1)

/** This freshly fetched movie in place of [old], keeping whatever it lacks that [old] had. */
internal fun Movie.over(old: Movie?): Movie = if (old == null) {
    this
} else {
    copy(
        id = old.id,
        posterUrl = posterUrl ?: old.posterUrl,
        rating = rating ?: old.rating,
        year = year ?: old.year,
        plot = plot ?: old.plot,
        durationSeconds = durationSeconds ?: old.durationSeconds,
        backdropUrl = backdropUrl ?: old.backdropUrl,
        cast = cast ?: old.cast,
        genre = genre ?: old.genre,
        tmdbId = tmdbIdOr(tmdbId, old.tmdbId),
        releaseDate = releaseDate ?: old.releaseDate,
    ).keepingLookUpsOf(old)
}

/** [old]'s people and looked-up markers, which a list refresh knows nothing of. */
private fun Movie.keepingLookUpsOf(old: Movie): Movie = copy(
    // TMDB's people outrank the provider's, which would otherwise come back with every refresh.
    director = if (old.tmdbAnsweredAt != null) old.director ?: director else director ?: old.director,
    writer = old.writer ?: writer,
    studio = old.studio ?: studio,
    detailsLookedUp = detailsLookedUp || old.detailsLookedUp,
    tmdbAnsweredAt = newer(tmdbAnsweredAt, old.tmdbAnsweredAt),
    tmdbRecommendations = tmdbRecommendations ?: old.tmdbRecommendations,
)

/** The later of two times, either of which may be missing. */
internal fun newer(a: Long?, b: Long?): Long? = if (a == null || b == null) a ?: b else maxOf(a, b)

/** This freshly fetched series in place of [old]; see the [Movie] version. */
internal fun Series.over(old: Series?): Series = if (old == null) {
    this
} else {
    copy(
        id = old.id,
        posterUrl = posterUrl ?: old.posterUrl,
        rating = rating ?: old.rating,
        year = year ?: old.year,
        plot = plot ?: old.plot,
        backdropUrl = backdropUrl ?: old.backdropUrl,
        cast = cast ?: old.cast,
        genre = genre ?: old.genre,
        tmdbId = tmdbIdOr(tmdbId, old.tmdbId),
        tmdbAnsweredAt = newer(tmdbAnsweredAt, old.tmdbAnsweredAt),
        tmdbRecommendations = tmdbRecommendations ?: old.tmdbRecommendations,
    )
}

/**
 * This movie with its empty details filled from the provider's `get_vod_info` [info], and marked
 * looked up. Shared by opening a film and the background pass, so neither leaves out a field the
 * other fills. A blank genre (the provider had none before) takes one if [info] has it now.
 */
internal fun Movie.filledFrom(info: XtreamApi.VodInfo): Movie = copy(
    backdropUrl = backdropUrl ?: info.backdropUrl,
    cast = cast ?: info.cast,
    director = director ?: info.director,
    genre = genre?.ifBlank { null } ?: info.genre?.ifBlank { null } ?: genre,
    tmdbId = tmdbIdOr(tmdbId, info.tmdbId),
    plot = plot ?: info.plot,
    rating = rating ?: info.rating,
    year = year ?: info.year,
    durationSeconds = durationSeconds ?: info.durationSeconds,
    releaseDate = releaseDate ?: info.releaseDate,
    detailsLookedUp = true,
)

/**
 * This movie with what TMDB said about it ([meta], null for no match) [at] that time, dated so it
 * isn't asked again for six months. TMDB fills what's empty, and its directors, writers and studios replace whatever
 * was there: a provider's director is only the first name of its crew, and providers have no writers
 * or studios. The same when TMDB is asked again six months on, so the provider's values still win.
 */
internal fun Movie.withTmdb(meta: TmdbMeta?, at: Long): Movie = if (meta == null) {
    copy(tmdbAnsweredAt = at)
} else {
    copy(
        posterUrl = posterUrl ?: meta.posterUrl,
        backdropUrl = backdropUrl ?: meta.backdropUrl,
        plot = plot ?: meta.overview,
        cast = cast ?: meta.cast,
        genre = genre?.ifBlank { null } ?: meta.genre ?: genre,
        tmdbId = tmdbIdOr(tmdbId, meta.tmdbId),
        rating = rating ?: meta.rating,
        year = year ?: meta.year,
        releaseDate = releaseDate ?: meta.releaseDate,
        tmdbAnsweredAt = at,
        // TMDB's latest answer, unlike the fields above: nothing else says what's like a title.
        tmdbRecommendations = joinRecommendations(meta.recommendations),
    ).withPeopleFrom(meta)
}

private fun Movie.withPeopleFrom(meta: TmdbMeta): Movie = copy(
    director = meta.director ?: director,
    writer = meta.writers ?: writer,
    studio = meta.studios ?: studio,
)
