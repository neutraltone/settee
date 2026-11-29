/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

/**
 * What the ranking reads from a title, as a film's or show's row or just the columns ranking needs
 * holds it, and [now], which decides how new a title counts as.
 */
internal class Ranking<T>(val genre: (T) -> String?, val rating: (T) -> Double?, val added: (T) -> Long, val now: Long)

/** Splits a provider genre string ("Action, Thriller" / "Action|Thriller") into clean genres. */
internal fun splitGenres(raw: String?): List<String> = raw?.split(',', '|')
    ?.map { it.trim() }
    ?.filter { it.isNotEmpty() }
    ?.distinct()
    .orEmpty()

/**
 * How good a pick [title] is: its rating, plus up to [NEW_BONUS] for having been added
 * recently, shrinking to nothing over [NEW_FOR_MILLIS]. A rating of [UNTRUSTED_RATING] or more counts
 * as [AVERAGE_RATING], as does none (or 0): providers pass on TMDB's average, and their 10s are
 * nearly all titles with a handful of votes. Weighing ratings by their votes would be better, but no
 * panel sends a vote count, and asking TMDB for one per title is the bulk lookup [MovieReleaseDates]
 * explains we don't make.
 */
internal fun <T> Ranking<T>.score(title: T): Double {
    val rating = rating(title)?.takeIf { it > 0.0 && it < UNTRUSTED_RATING } ?: AVERAGE_RATING
    val newness = (1.0 - (now - added(title)).toDouble() / NEW_FOR_MILLIS).coerceIn(0.0, 1.0)
    return rating + NEW_BONUS * newness
}

/** Best [score] first; titles scoring the same go newest first. */
internal val <T> Ranking<T>.byScore: Comparator<T>
    get() = compareByDescending<T> { score(it) }.thenByDescending { added(it) }

private const val UNTRUSTED_RATING = 9.5
private const val AVERAGE_RATING = 6.0
private const val NEW_BONUS = 2.0
private const val NEW_FOR_MILLIS = 365 * 86_400_000.0
