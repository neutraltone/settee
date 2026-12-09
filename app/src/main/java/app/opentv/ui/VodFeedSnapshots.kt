/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import app.opentv.BuildConfig
import app.opentv.core.AppDispatchers
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.SeriesRef
import app.opentv.data.model.StreamKind
import app.opentv.data.repo.GenreGroup
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * What one kind's suggestion rows were built from: when it's unchanged, so are they. [appVersion] too,
 * as an update can change how titles are ranked, and rows kept from a key that matches aren't rebuilt.
 */
data class VodFeedsKey<T>(
    val profileId: Long,
    val catalogue: String?,
    val started: Set<T>,
    val recent: List<T>,
    val dismissed: Set<T> = emptySet(),
    val appVersion: Int = BuildConfig.VERSION_CODE,
)

/** One kind's suggestion rows on Movies or Shows, Recommended and the genre rows, with what they were built from. */
data class VodFeeds<T, K>(val key: VodFeedsKey<K>, val recommended: List<T>, val genreRows: List<GenreGroup<T>>)

/**
 * Each Profile's last finished suggestion rows on Movies and on Shows, kept so a cold start can draw
 * them at once while they're worked out again (#754): on a big provider that takes seconds, and a
 * 1 GB Stick kills Settee often enough that most opens are cold. Kept as [HomeSnapshots] keeps Home, a
 * file per Profile and kind, for its reasons: nothing queries it, a table would need a migration
 * whenever its shape changed, and sync never sees it.
 *
 * Only what the covers draw and the ids to open them by are kept, never a stream URL (ADR 0004):
 * titles read back carry an empty one, so anything that plays looks the title up again first.
 */
class VodFeedSnapshots(
    private val dir: File,
    /** The database's schema version: rows saved under another are never drawn, their ids may mean other rows. */
    private val schemaVersion: Int,
    private val clock: () -> Long,
    private val dispatchers: AppDispatchers = AppDispatchers(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    // Saving and forgetting one at a time, so a save checked against [forgotten] can't land after a forgetting.
    private val writing = Mutex()

    /** How many times every Profile's rows have been forgotten since Settee started. */
    @Volatile private var forgotten = 0L

    /**
     * What to pass a save of rows whose build starts now: rows built from a provider removed while they
     * were being worked out are dropped rather than saved after its files were forgotten.
     */
    val generation: Long get() = forgotten

    suspend fun saveMovies(profileId: Long, feeds: VodFeeds<Movie, Long>, generation: Long = this.generation) =
        write(profileId, StreamKind.MOVIE, generation, Long.serializer(), feeds, { it }, ::SavedTitle)

    suspend fun saveSeries(profileId: Long, feeds: VodFeeds<Series, SeriesRef>, generation: Long = this.generation) =
        write(profileId, StreamKind.SERIES, generation, SavedRef.serializer(), feeds, ::SavedRef, ::SavedTitle)

    suspend fun readMovies(profileId: Long): VodFeeds<Movie, Long>? =
        read(profileId, StreamKind.MOVIE, Long.serializer(), { it }, SavedTitle::toMovie)

    suspend fun readSeries(profileId: Long): VodFeeds<Series, SeriesRef>? =
        read(profileId, StreamKind.SERIES, SavedRef.serializer(), SavedRef::toRef, SavedTitle::toSeries)

    /** Each Profile and kind whose saved rows have been read for a start since Settee started. */
    private val started = ConcurrentHashMap.newKeySet<Pair<Long, StreamKind>>()

    /**
     * [profileId]'s saved films' rows for Movies' first build since Settee started; null every time
     * after, when the rows already showing are newer.
     */
    suspend fun moviesOnStart(profileId: Long) =
        if (started.add(profileId to StreamKind.MOVIE)) readMovies(profileId) else null

    /** As [moviesOnStart], for Shows. */
    suspend fun seriesOnStart(profileId: Long) =
        if (started.add(profileId to StreamKind.SERIES)) readSeries(profileId) else null

    /** Forgets [profileId]'s saved rows, as when the Profile is removed: a new one can be given its id. */
    suspend fun forget(profileId: Long) = writing.withLock {
        withContext(dispatchers.io) { KINDS.forEach { dir.feeds(profileId, it).delete() } }
    }

    /** Forgets every Profile's saved rows, as when a provider is removed: another can be given its row ids. */
    suspend fun forgetAll() = writing.withLock {
        forgotten++
        withContext(dispatchers.io) { dir.listFiles()?.forEach { it.delete() } }
    }

    // A failure is thrown as an IOException: keeping rows is never a reason to fail building them.
    @Suppress("LongParameterList")
    private suspend fun <T, K, S> write(
        profileId: Long,
        kind: StreamKind,
        generation: Long,
        keySerializer: KSerializer<S>,
        feeds: VodFeeds<T, K>,
        keyOf: (K) -> S,
        titleOf: (T) -> SavedTitle,
    ) = writing.withLock {
        if (generation != forgotten) return@withLock
        val saved = SavedFeeds(
            format = FORMAT,
            schema = schemaVersion,
            savedAt = clock(),
            key = savedKey(feeds.key, keyOf),
            recommended = feeds.recommended.map(titleOf),
            genreRows = feeds.genreRows.map { row -> SavedRow(row.genre, row.items.map(titleOf)) },
        )
        val text = json.encodeToString(SavedFeeds.serializer(SavedTitle.serializer(), keySerializer), saved)
        withContext(dispatchers.io) {
            dir.mkdirs()
            // Written aside and moved into place, so a cold start never reads half a file.
            val to = dir.feeds(profileId, kind)
            val next = File(dir, "${to.name}.tmp")
            next.writeText(text)
            if (!next.renameTo(to)) throw IOException("Couldn't move ${next.name} into place")
        }
    }

    private suspend fun <T, K, S> read(
        profileId: Long,
        kind: StreamKind,
        keySerializer: KSerializer<S>,
        keyBack: (S) -> K,
        titleBack: (SavedTitle) -> T,
    ): VodFeeds<T, K>? = withContext(dispatchers.io) {
        val text = runCatching { dir.feeds(profileId, kind).readText() }.getOrNull() ?: return@withContext null
        val serializer = SavedFeeds.serializer(SavedTitle.serializer(), keySerializer)
        val saved = runCatching { json.decodeFromString(serializer, text) }.getOrNull() ?: return@withContext null
        // As Home's: older than a week, rows are more likely to mislead than help.
        val stale = saved.format != FORMAT ||
            saved.schema != schemaVersion ||
            clock() - saved.savedAt > MAX_AGE_MILLIS
        if (stale) return@withContext null
        VodFeeds(
            saved.key.toKey(keyBack),
            saved.recommended.map(titleBack),
            saved.genreRows.map { it.toGroup(titleBack) },
        )
    }

    private companion object {
        /** Raised whenever what's saved changes meaning, so an old file is passed over rather than misread. */
        const val FORMAT = 1
        const val MAX_AGE_MILLIS = 7L * 24 * 60 * 60 * 1000
        val KINDS = listOf(StreamKind.MOVIE, StreamKind.SERIES)
    }
}

private fun File.feeds(profileId: Long, kind: StreamKind) = File(this, "$profileId.${kind.name.lowercase()}.json")

@Serializable
private data class SavedFeeds<T, K>(
    val format: Int,
    val schema: Int,
    val savedAt: Long,
    val key: SavedKey<K>,
    val recommended: List<T>,
    val genreRows: List<SavedRow<T>>,
)

@Serializable
private data class SavedKey<K>(
    val profileId: Long,
    val catalogue: String?,
    val started: List<K>,
    val recent: List<K>,
    val dismissed: List<K>,
    val appVersion: Int,
) {
    fun <T> toKey(of: (K) -> T) = VodFeedsKey(
        profileId,
        catalogue,
        started.map(of).toSet(),
        recent.map(of),
        dismissed.map(of).toSet(),
        appVersion,
    )
}

private fun <T, K> savedKey(key: VodFeedsKey<T>, of: (T) -> K) = SavedKey(
    key.profileId,
    key.catalogue,
    key.started.map(of),
    key.recent.map(of),
    key.dismissed.map(of),
    key.appVersion,
)

@Serializable
private data class SavedRef(val sourceId: Long, val seriesId: String) {
    constructor(ref: SeriesRef) : this(ref.sourceId, ref.seriesId)

    fun toRef() = SeriesRef(sourceId, seriesId)
}

@Serializable
private data class SavedRow<T>(val genre: String, val items: List<T>) {
    fun <R> toGroup(of: (T) -> R) = GenreGroup(genre, items.map(of))
}

/**
 * What a cover draws, and what Options and Favourites tell a title by: its ids, and its TMDB id, which
 * makes its Versions one title (ADR 0007).
 */
@Serializable
private data class SavedTitle(
    val id: Long,
    val sourceId: Long,
    val providerId: String,
    val name: String,
    val posterUrl: String?,
    val year: Int?,
    val tmdbId: String?,
) {
    constructor(movie: Movie) : this(
        movie.id,
        movie.sourceId,
        movie.streamId,
        movie.name,
        movie.posterUrl,
        movie.year,
        movie.tmdbId,
    )

    constructor(series: Series) : this(
        series.id,
        series.sourceId,
        series.seriesId,
        series.name,
        series.posterUrl,
        series.year,
        series.tmdbId,
    )

    fun toMovie() = Movie(
        id = id, sourceId = sourceId, streamId = providerId, name = name, categoryId = null, posterUrl = posterUrl,
        rating = null, year = year, plot = null, durationSeconds = null, containerExtension = null, streamUrl = "",
        tmdbId = tmdbId,
    )

    fun toSeries() = Series(
        id = id, sourceId = sourceId, seriesId = providerId, name = name, categoryId = null, posterUrl = posterUrl,
        rating = null, year = year, plot = null, tmdbId = tmdbId,
    )
}
