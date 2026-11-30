/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.sqlite.db.SimpleSQLiteQuery
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The app never reads a whole table of titles at once any more (#693): a test that wants to see what
// it stored looks it up here instead. Fine for a test's handful of rows; never for a provider's.

/** Every stored film, newest first, ties by id. */
suspend fun OpenTvDatabase.everyMovie(io: CoroutineContext = Dispatchers.IO): List<Movie> {
    val ids = idsOf("movies", io)
    val byId = ids.chunked(CHUNK).flatMap { movies().byIds(it) }.associateBy { it.id }
    return ids.mapNotNull(byId::get)
}

/** Every stored show, newest first, ties by id. */
suspend fun OpenTvDatabase.everySeries(io: CoroutineContext = Dispatchers.IO): List<Series> {
    val ids = idsOf("series", io)
    val byId = ids.chunked(CHUNK).flatMap { series().byIds(it) }.associateBy { it.id }
    return ids.mapNotNull(byId::get)
}

// Off the main thread, which a test's database may not allow queries on: on [io], a graph's own for a
// test that waits for the graph's work to finish.
private suspend fun OpenTvDatabase.idsOf(table: String, io: CoroutineContext): List<Long> = withContext(io) {
    query(SimpleSQLiteQuery("SELECT id FROM $table ORDER BY addedMillis DESC, id")).use { rows ->
        buildList { while (rows.moveToNext()) add(rows.getLong(0)) }
    }
}

private const val CHUNK = 500
