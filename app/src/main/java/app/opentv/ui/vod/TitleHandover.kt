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
 * can carry the account's password and Details don't need it ([HandedTitle.Film]).
 */
class TitleHandover {
    private val kept = object : LinkedHashMap<HandedTitle.Key, HandedTitle>(KEPT, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<HandedTitle.Key, HandedTitle>?) = size > KEPT
    }

    fun put(title: HandedTitle) = synchronized(kept) { kept[title.key] = title }

    fun put(movie: Movie) = put(HandedTitle.Film(movie))

    fun put(series: Series) = put(HandedTitle.Show(series))

    fun movie(id: Long): Movie? = when (val title = get(HandedTitle.Key.Film(id))) {
        is HandedTitle.Film -> title.movie
        else -> null
    }

    fun series(id: Long): Series? = when (val title = get(HandedTitle.Key.Show(id))) {
        is HandedTitle.Show -> title.series
        else -> null
    }

    private fun get(key: HandedTitle.Key): HandedTitle? = synchronized(kept) { kept[key] }

    companion object {
        /** A few titles: what's just been opened, and what #764 warms ahead of it. */
        const val KEPT = 8
        private const val LOAD_FACTOR = 0.75f
    }
}

/** A title handed to Details ([TitleHandover]): a film for Movie Details, or a show for Series Details. */
sealed interface HandedTitle {
    /** Which Details it's for, and by which row id. */
    val key: Key

    /** [movie] as handed over, without its stream URL, which can carry the account's password. */
    class Film(movie: Movie) : HandedTitle {
        val movie: Movie = movie.copy(streamUrl = "")
        override val key: Key = Key.Film(movie.id)
    }

    class Show(val series: Series) : HandedTitle {
        override val key: Key = Key.Show(series.id)
    }

    /** A film's and a show's row ids are separate sequences, so the key says which it is. */
    sealed interface Key {
        data class Film(val id: Long) : Key

        data class Show(val id: Long) : Key
    }
}
