/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import app.opentv.player.PlaybackLog
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the full-screen players write under the OpenTV tag about a stream that stalls, fails to load or jumps
 * (#139), so a capture taken while live TV rebuffers says why (#129). Fed the events Media3 would report.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlaybackLogTest {

    private val lines = mutableListOf<String>()
    private val log = PlaybackLog { _, line -> lines += line }

    private val liveItem = MediaItem.Builder()
        .setUri(ADDRESS)
        .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build())
        .build()
    private val live = SinglePeriodTimeline(C.TIME_UNSET, false, true, true, null, liveItem)

    private fun at(realtimeMs: Long, bufferedMs: Long = 0L, timeline: Timeline = live) = AnalyticsListener.EventTime(
        realtimeMs,
        timeline,
        0,
        null,
        0L,
        timeline,
        0,
        null,
        0L,
        bufferedMs,
    )

    @Test
    fun `a stall once playing says how much was buffered and how long it lasted`() {
        log.onPlaybackStateChanged(at(0), Player.STATE_BUFFERING)
        log.onPlaybackStateChanged(at(1_000), Player.STATE_READY)
        log.onPlaybackStateChanged(at(5_000, bufferedMs = 120), Player.STATE_BUFFERING)
        log.onPlaybackStateChanged(at(8_200), Player.STATE_READY)

        assertThat(lines).containsExactly(
            "Stall began: buffered=120ms live=true",
            "Stall over: lasted 3200ms",
        ).inOrder()
    }

    @Test
    fun `buffering before a stream first plays isn't a stall, nor is starting again after it stopped`() {
        log.onPlaybackStateChanged(at(0), Player.STATE_BUFFERING)
        log.onPlaybackStateChanged(at(1_000), Player.STATE_READY)
        log.onPlaybackStateChanged(at(2_000), Player.STATE_IDLE)
        log.onPlaybackStateChanged(at(2_100), Player.STATE_BUFFERING)

        assertThat(lines).isEmpty()
    }

    @Test
    fun `a stall that ends without playing again says so`() {
        log.onPlaybackStateChanged(at(0), Player.STATE_READY)
        log.onPlaybackStateChanged(at(1_000), Player.STATE_BUFFERING)
        log.onPlaybackStateChanged(at(9_000), Player.STATE_IDLE)

        assertThat(lines).containsExactly(
            "Stall began: buffered=0ms live=true",
            "Stall over: stopped after 8000ms without playing",
        ).inOrder()
    }

    @Test
    fun `a load error says its status and whether it's retried, and never the address`() {
        val dataSpec = DataSpec(Uri.parse(ADDRESS))
        val info = LoadEventInfo(1L, dataSpec, 0L)
        val forbidden = HttpDataSource.InvalidResponseCodeException(
            403,
            "Forbidden $ADDRESS",
            null,
            mapOf("Location" to listOf(ADDRESS)),
            dataSpec,
            ByteArray(0),
        )
        val dropped = HttpDataSource.HttpDataSourceException(
            IOException("unexpected end of stream on $ADDRESS"),
            dataSpec,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            HttpDataSource.HttpDataSourceException.TYPE_READ,
        )

        log.onLoadError(at(0), info, MediaLoadData(C.DATA_TYPE_MEDIA), forbidden, false)
        log.onLoadError(at(0), info, MediaLoadData(C.DATA_TYPE_MANIFEST), dropped, true)

        assertThat(lines).containsExactly(
            "Load error: media HTTP 403, retrying",
            "Load error: playlist HttpDataSourceException < IOException, not retried",
        ).inOrder()
        assertThat(lines.joinToString()).doesNotContain("example.com")
        assertThat(lines.joinToString()).doesNotContain("/u/p")
    }

    @Test
    fun `a position jump says why and where from and to`() {
        log.onPositionDiscontinuity(
            at(0),
            positionAt(60_000),
            positionAt(0),
            Player.DISCONTINUITY_REASON_INTERNAL,
        )

        assertThat(lines).containsExactly("Position jump: internal from 60000ms to 0ms")
    }

    @Test
    fun `a stream says once whether it's HLS or MPEG-TS, and again for the next stream`() {
        val ts = Format.Builder().setContainerMimeType(MimeTypes.VIDEO_MP2T).setSampleMimeType(MimeTypes.VIDEO_H264)
            .build()
        val hlsItem = MediaItem.Builder().setUri("http://example.com/live/u/p/1.m3u8").build()
        val hls = SinglePeriodTimeline(60_000_000L, true, false, false, null, hlsItem)

        log.onTracksChanged(at(0), tracksOf(ts))
        log.onTracksChanged(at(0), tracksOf(ts))
        log.onPlaybackStateChanged(at(0), Player.STATE_IDLE)
        log.onTracksChanged(at(0, timeline = hls), Tracks.EMPTY)
        log.onTracksChanged(at(0, timeline = hls), tracksOf(ts))

        assertThat(lines).containsExactly("Stream: MPEG-TS live=true", "Stream: HLS live=false").inOrder()
        assertThat(lines.joinToString()).doesNotContain("example.com")
    }

    @Test
    fun `an automatic restart says what it followed and whether the stream is live`() {
        log.restartingAfter(
            PlaybackException("for $ADDRESS", null, PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW),
            live = true,
        )
        log.restartingAfterEnd(live = false)
        log.steppingDown(forSound = true, live = true)

        assertThat(lines).containsExactly(
            "Restarting automatically after ERROR_CODE_BEHIND_LIVE_WINDOW live=true",
            "Restarting automatically after stream ended live=false",
            "Restarting automatically on a lower quality, for sound live=true",
        ).inOrder()
    }

    @Test
    fun `buffering after a seek is named as that, not as a stall`() {
        log.onPlaybackStateChanged(at(0), Player.STATE_READY)
        log.onPositionDiscontinuity(at(1_000), positionAt(60_000), positionAt(30_000), Player.DISCONTINUITY_REASON_SEEK)
        log.onPlaybackStateChanged(at(1_000), Player.STATE_BUFFERING)
        log.onPlaybackStateChanged(at(1_500), Player.STATE_READY)
        log.onPlaybackStateChanged(at(5_000), Player.STATE_BUFFERING)
        log.onPlaybackStateChanged(at(6_000), Player.STATE_READY)

        assertThat(lines).containsExactly(
            "Position jump: seek from 60000ms to 30000ms",
            "Buffering after a seek began: buffered=0ms live=true",
            "Buffering after a seek over: lasted 500ms",
            "Stall began: buffered=0ms live=true",
            "Stall over: lasted 1000ms",
        ).inOrder()
    }

    @Test
    fun `tuning away from a stream isn't a position jump`() {
        log.onPositionDiscontinuity(at(0), positionAt(60_000), positionAt(0), Player.DISCONTINUITY_REASON_REMOVE)

        assertThat(lines).isEmpty()
    }

    @Test
    fun `HLS at an address with no extension is still HLS`() {
        val variant = Format.Builder().setContainerMimeType(MimeTypes.APPLICATION_M3U8)
            .setSampleMimeType(MimeTypes.VIDEO_H264).build()
        val item = MediaItem.Builder().setUri("http://example.com/live/u/p/1").build()
        val timeline = SinglePeriodTimeline(60_000_000L, true, false, false, null, item)

        log.onTracksChanged(at(0, timeline = timeline), tracksOf(variant))

        assertThat(lines).containsExactly("Stream: HLS live=false")
    }

    private fun tracksOf(format: Format) = Tracks(
        listOf(Tracks.Group(TrackGroup(format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))),
    )

    private fun positionAt(positionMs: Long) =
        Player.PositionInfo(null, 0, liveItem, null, 0, positionMs, positionMs, C.INDEX_UNSET, C.INDEX_UNSET)

    private companion object {
        const val ADDRESS = "http://example.com/live/u/p/1.ts"
    }
}
