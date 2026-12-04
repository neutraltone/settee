/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.data.model.Episode
import app.opentv.data.model.HandMark
import app.opentv.data.model.PlaybackPosition

/**
 * What keeps Play on the Versions it would have started before a hand mark: [choices] made again, and
 * [versions] restamped, oldest first.
 */
internal class KeptPlaying private constructor(
    val choices: List<Pair<String, String>>,
    private val versions: List<NextPlay.Preferred>,
) {
    /** The row of each Version that says when it was last played, going by [rows]. */
    fun rowsToRestamp(rows: Map<String, PlaybackPosition>): List<String> = versions.mapNotNull { version ->
        version.rows.mapNotNull { rows[it] }.maxByOrNull { it.updatedAtMillis }?.mediaKey
    }

    companion object {
        /**
         * Every Version that comes to play for something, from the least preferred of [moved] up, so each keeps
         * its place above those below it. A choice is made again as a choice. So is an episode's most preferred
         * Version, whichever it was: restamping one of its episodes could move Up Next or bring back a card.
         */
        fun of(before: Collection<NextPlay>, moved: Collection<NextPlay>): KeptPlaying {
            val lowest = moved.mapNotNull { it.preferred }.minByOrNull { it.atMillis }
                ?: return KeptPlaying(emptyList(), emptyList())
            val affected = before.mapNotNull { it.preferred }
                .filter { it.atMillis >= lowest.atMillis }
                .distinctBy { it.rows to it.choice?.first }
                .sortedBy { it.atMillis }
            val choices = affected.groupBy { it.choice?.first }.filterKeys { it != null }.values
                .map { it.last() }
                .filter { it.chosen || it.isEpisode }
            // Restamped as well when another row of the title, with no TMDB id, can't see the choice.
            val unchosen = affected.filter { it.choice?.first == null }.map { it.rows }
            val versions = affected.filter { it !in choices || it.rows in unchosen }.distinctBy { it.rows }
            return KeptPlaying(choices.mapNotNull { it.choice }, versions)
        }

        private val NextPlay.Preferred.isEpisode get() = key.startsWith(EPISODE_PREFIX)
    }
}

/**
 * [keys], oldest first, with [restamped] restamped above them, given the [rows] as they'll be once marked.
 * Marking episodes Watched, the last of [keys] stays newest, as Up Next follows it. Marking them
 * Unwatched, so does the one Up Next follows ([followed]) among those it reads, restamped too.
 */
internal fun withRestamped(
    keys: List<String>,
    restamped: List<String>,
    rows: Map<String, PlaybackPosition>,
    followed: String?,
    mark: HandMark,
): List<String> {
    val last = keys.last()
    return when {
        restamped.isEmpty() -> keys
        !last.startsWith(EPISODE_PREFIX) -> keys - restamped.toSet() + restamped
        mark == HandMark.WATCHED -> (keys - restamped.toSet() - last) + (restamped - last) + last
        else -> {
            val lastRead = restamped.filter { it != followed }.indexOfLast { rows[it]?.mark != HandMark.UNWATCHED }
            val inOrder = if (lastRead < 0 || followed == null) {
                restamped
            } else {
                (restamped - followed).toMutableList().apply { add(lastRead + 1, followed) }
            }
            keys - inOrder.toSet() + inOrder
        }
    }
}

/** The episode Up Next follows, among [episodes]: the newest not marked Unwatched. */
internal fun followed(episodes: List<Episode>, rows: Map<String, PlaybackPosition>): String? =
    episodes.mapNotNull { rows[it.mediaKey] }
        .filter { it.mark != HandMark.UNWATCHED }
        .maxByOrNull { it.updatedAtMillis }?.mediaKey

/** [order]'s rows stamped up to [newest], a millisecond apart. */
internal fun stamped(order: List<String>, rows: Map<String, PlaybackPosition>, newest: Long) =
    // Up Next goes by the newest stamp, so a shared one would leave it to chance. Counted back
    // from now, as one stamped ahead of the clock would also beat later changes in sync.
    order.mapIndexedNotNull { index, key ->
        rows[key]?.copy(updatedAtMillis = newest - (order.lastIndex - index))
    }.associateBy { it.mediaKey }
