/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import app.opentv.data.model.Movie
import app.opentv.data.model.Series

/**
 * The titles whatever opened Movie Details or Series Details already had in hand (a card's row, or what
 * the player was playing), so Details can draw their Hero from it on the first frame while their stored
 * reads are still out (#766). Read without blocking while Details compose, so nothing is read just to
 * draw that frame.
 *
 * Kept in memory only and bounded to the last [KEPT] titles: one activity-wide instance, which #764's
 * warming of the highlighted card fills too. Not route arguments: artwork URLs in a route need encoding,
 * and a route outlives the process, when the row may have changed. A film's stream URL is dropped, as it
 * can carry the account's password and Details don't need it.
 */
class TitleHandover {
    private val kept = object : LinkedHashMap<String, Any>(KEPT, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean = size > KEPT
    }

    fun put(movie: Movie) = synchronized(kept) { kept[movieKey(movie.id)] = movie.copy(streamUrl = "") }

    fun put(series: Series) = synchronized(kept) { kept[seriesKey(series.id)] = series }

    fun movie(id: Long): Movie? = synchronized(kept) { kept[movieKey(id)] as? Movie }

    fun series(id: Long): Series? = synchronized(kept) { kept[seriesKey(id)] as? Series }

    private fun movieKey(id: Long) = "movie:$id"

    private fun seriesKey(id: Long) = "series:$id"

    companion object {
        /** A few titles: what's just been opened, and what #764 warms ahead of it. */
        const val KEPT = 8
        private const val LOAD_FACTOR = 0.75f
    }
}
