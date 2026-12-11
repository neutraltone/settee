/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.io.IOException

/**
 * What a full-screen player's stream did after it started, for diagnosing rebuffering on a device (#139, #129):
 * each stall and how long it lasted, load errors and whether they're retried, position jumps, automatic
 * restarts, and what kind of stream it was. [DecoderLog] covers the decoders and what failed.
 *
 * Nothing here comes from the stream's address, [LoadEventInfo] or an exception's message, since an Xtream
 * address holds the account's username and password: only status codes, class names and Media3's own enums.
 * The address is read once, in memory, for its extension, the same way the player chose how to load it.
 *
 * One per player, since it remembers whether its stream has played. The guide and Home previews don't get
 * one: they tune to channel after channel in passing, and would bury the stream being diagnosed.
 *
 * @param write the priority and line to log; [Log] under the OpenTV tag, or a list in a test.
 */
@OptIn(UnstableApi::class)
class PlaybackLog(
    private val write: (priority: Int, line: String) -> Unit = { priority, line -> Log.println(priority, TAG, line) },
) : AnalyticsListener {

    /** Whether this stream has played, since buffering before then is starting up, not a stall. */
    private var played = false

    /** When the stall under way began, or null between stalls. */
    private var stalledAtMs: Long? = null

    /** Whether this stream's kind has been logged; its tracks are reported again whenever a track changes. */
    private var kindLogged = false

    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        // Clearing the last stream reports no tracks at all, which says nothing about the next one.
        if (kindLogged || tracks.groups.isEmpty()) return
        kindLogged = true
        write(Log.INFO, "Stream: ${kindOf(eventTime, tracks)} live=${eventTime.isLive}")
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        val stalledAt = stalledAtMs
        when (state) {
            Player.STATE_READY -> {
                played = true
                if (stalledAt != null) write(Log.INFO, "Stall over: lasted ${eventTime.realtimeMs - stalledAt}ms")
                stalledAtMs = null
            }
            Player.STATE_BUFFERING -> if (played && stalledAt == null) {
                stalledAtMs = eventTime.realtimeMs
                write(
                    Log.WARN,
                    "Stall began: buffered=${eventTime.totalBufferedDurationMs}ms live=${eventTime.isLive}",
                )
            }
            // Stopped or failed: the next time it buffers is a new start, not a stall.
            Player.STATE_IDLE, Player.STATE_ENDED -> {
                if (stalledAt != null) {
                    val ended = if (state == Player.STATE_IDLE) "stopped" else "stream ended"
                    write(Log.WARN, "Stall over: $ended after ${eventTime.realtimeMs - stalledAt}ms without playing")
                }
                played = false
                stalledAtMs = null
                if (state == Player.STATE_IDLE) kindLogged = false
            }
        }
    }

    override fun onLoadError(
        eventTime: AnalyticsListener.EventTime,
        loadEventInfo: LoadEventInfo,
        mediaLoadData: MediaLoadData,
        error: IOException,
        wasCanceled: Boolean,
    ) {
        // Media3 cancels a load exactly when the policy won't retry it.
        val next = if (wasCanceled) "giving up" else "retrying"
        write(Log.WARN, "Load error: ${dataTypeOf(mediaLoadData.dataType)} ${causeOf(error)}, $next")
    }

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {
        write(
            Log.INFO,
            "Position jump: ${discontinuityOf(reason)} from ${oldPosition.positionMs}ms to ${newPosition.positionMs}ms",
        )
    }

    /** Logs that the player is about to ask for its stream again by itself, after [after]. */
    fun restarting(after: String, live: Boolean) {
        write(Log.WARN, "Restarting automatically after $after live=$live")
    }

    private fun kindOf(eventTime: AnalyticsListener.EventTime, tracks: Tracks): String {
        val uri = eventTime.window()?.mediaItem?.localConfiguration?.uri
        return when (uri?.let(Util::inferContentType)) {
            C.CONTENT_TYPE_HLS -> "HLS"
            C.CONTENT_TYPE_DASH -> "DASH"
            C.CONTENT_TYPE_SS -> "SmoothStreaming"
            C.CONTENT_TYPE_RTSP -> "RTSP"
            else -> {
                val containers = tracks.groups.flatMap { group ->
                    (0 until group.length).mapNotNull { group.getTrackFormat(it).containerMimeType }
                }.toSet()
                when {
                    MimeTypes.VIDEO_MP2T in containers -> "MPEG-TS"
                    containers.isEmpty() -> "other"
                    else -> "other (${containers.joinToString()})"
                }
            }
        }
    }

    private fun causeOf(error: IOException): String {
        (error as? HttpDataSource.InvalidResponseCodeException)?.let { return "HTTP ${it.responseCode}" }
        val causes = generateSequence<Throwable>(error) { it.cause }.take(MAX_CAUSES)
        return causes.joinToString(" < ") { it.javaClass.simpleName }
    }

    private fun dataTypeOf(dataType: Int) = when (dataType) {
        C.DATA_TYPE_MANIFEST -> "playlist"
        C.DATA_TYPE_MEDIA -> "media"
        C.DATA_TYPE_MEDIA_INITIALIZATION -> "media start"
        C.DATA_TYPE_DRM -> "licence"
        else -> "data"
    }

    private fun discontinuityOf(reason: Int) = when (reason) {
        Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> "next item"
        Player.DISCONTINUITY_REASON_SEEK -> "seek"
        Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT -> "seek adjusted"
        Player.DISCONTINUITY_REASON_SKIP -> "skip"
        Player.DISCONTINUITY_REASON_REMOVE -> "item removed"
        Player.DISCONTINUITY_REASON_SILENCE_SKIP -> "silence skipped"
        else -> "internal"
    }

    private val AnalyticsListener.EventTime.isLive: Boolean get() = window()?.isLive == true

    private fun AnalyticsListener.EventTime.window(): Timeline.Window? =
        timeline.takeIf { windowIndex < it.windowCount }?.getWindow(windowIndex, Timeline.Window())

    private companion object {
        const val TAG = "OpenTV"
        const val MAX_CAUSES = 4
    }
}
