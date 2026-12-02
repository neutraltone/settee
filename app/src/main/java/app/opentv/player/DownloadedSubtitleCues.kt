/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player

import android.text.SpannableStringBuilder
import androidx.annotation.OptIn
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.text.subrip.SubripParser

/**
 * A Downloaded Subtitle's lines, parsed once, for the player to draw over the picture.
 *
 * Drawn by Settee rather than handed to ExoPlayer as a side-loaded track, because of Timing: a
 * side-loaded track's times are fixed when it's prepared, so every 0.1-second step would mean
 * replacing the media item and buffering again, where the viewer needs to watch the lines move as
 * they adjust. Here the offset is applied each time the lines are looked up, and the stream itself
 * is never touched, so its position can't be lost.
 */
@OptIn(UnstableApi::class)
class DownloadedSubtitleCues private constructor(private val entries: List<CuesWithTiming>) {

    /**
     * What's showing at [positionMillis] of the video, the subtitle moved [offsetMillis] (positive is
     * later). Entries showing at once in the same place come as one cue, one under the other, because
     * SubtitleView never moves one cue out of another's way: apart, they'd be drawn over each other.
     */
    fun at(positionMillis: Long, offsetMillis: Long): List<Cue> {
        val atUs = (positionMillis - offsetMillis) * MICROS
        return entries.filter { atUs >= it.startTimeUs && atUs < it.endTimeUs }.flatMap { it.cues }
            .groupBy { it.place() }.values.map { stack(it) }
    }

    private fun Cue.place() = Place(
        lineAnchor.takeUnless { it == Cue.TYPE_UNSET } ?: Cue.ANCHOR_TYPE_END,
        positionAnchor.takeUnless { it == Cue.TYPE_UNSET } ?: Cue.ANCHOR_TYPE_MIDDLE,
    )

    private fun stack(cues: List<Cue>): Cue {
        val first = cues.first()
        if (cues.size == 1) return first
        // Not a plain string: that would lose italics.
        val text = SpannableStringBuilder()
        cues.forEachIndexed { i, cue ->
            if (i > 0) text.append('\n')
            text.append(cue.text ?: "")
        }
        return first.buildUpon().setText(text).build()
    }

    /**
     * Where on the picture a cue goes. An SRT entry is placed by one of nine tags, each with its own pair
     * of anchors; one with no tag goes bottom centre.
     */
    private data class Place(val lineAnchor: Int, val positionAnchor: Int)

    companion object {
        private const val MICROS = 1_000L

        /** Parses SRT [text]; anything that isn't SRT gives no entries rather than an error mid-film. */
        fun parse(text: String): DownloadedSubtitleCues {
            val entries = mutableListOf<CuesWithTiming>()
            val bytes = text.toByteArray(Charsets.UTF_8)
            runCatching {
                SubripParser().parse(bytes, 0, bytes.size, SubtitleParser.OutputOptions.allCues()) { entries += it }
            }
            // One with nothing to read, stacked with another, would push it up by an empty row.
            val readable = entries.filter { entry -> entry.cues.any { !it.text.isNullOrBlank() } }
            return DownloadedSubtitleCues(readable.sortedBy { it.startTimeUs })
        }
    }
}
