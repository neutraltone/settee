/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.media3.common.Format
import androidx.media3.common.util.HandlerWrapper
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Playable
import app.opentv.player.PlayerController
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * A live HLS channel rides over a provider that stops publishing for a while (#129). On the Stick, an
 * Xtream channel stalled for 31 s and then 9 s with its buffer empty and no load failing: the provider's
 * playlist had stopped gaining segments, then published the backlog at once.
 *
 * The real [PlayerController], buffer plan and HLS source play a mock provider's playlist through the app's
 * own HTTP stack, on [TestPlayers.playFor]'s clocks. The stalls are read from the player's own `OpenTV`
 * log, the lines a capture on a device shows.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LiveStallTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val players = TestPlayers(context)
    private val clock get() = players.clock
    private lateinit var controller: PlayerController

    @Before
    fun clearLog() = ShadowLog.reset()

    @After
    fun release() {
        controller.release()
        players.close()
    }

    @Test
    fun `a live channel whose provider publishes nothing for 25 seconds plays on without stopping`() {
        val log = watch(gap = GAP_START_MILLIS until GAP_START_MILLIS + 25_000)

        assertThat(log).contains("Stream: HLS live=true")
        assertThat(log.filter { it.startsWith("Stall") }).isEmpty()
        assertThat(controller.player.isPlaying).isTrue()
    }

    /** Plays the mock channel for [WATCH_MILLIS], its provider publishing nothing during [gap], and returns the log. */
    private fun watch(gap: LongRange): List<String> {
        val provider = LiveProvider(clock::elapsedRealtime, gap)
        val reading = AtomicInteger()
        val client = OkHttpClient.Builder().eventListener(Reading(reading)).addInterceptor { chain ->
            val (code, type, body) = provider.serve(chain.request().url.encodedPath)
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(if (code == HTTP_OK) "OK" else "Not Found")
                .body(body.toResponseBody(type.toMediaType()))
                .build()
        }.build()
        controller = PlayerController(
            context,
            players.scope,
            client,
            resolve = { key -> Playable.Ready(key, STREAM, "Settee", "Channel", isLive = true) },
            PlayerController.Options(
                buildPlayer = { builder ->
                    builder
                        .setClock(clock)
                        .setRenderersFactory { handler, video, audio, _, _ ->
                            val events = clock.createHandler(handler.looper, null)
                            arrayOf(Picturing(events, video), FakeAudioRenderer(events, audio))
                        }
                        .build()
                },
            ),
        )
        controller.play(PlayerController.Request(MediaKey.Live(1)), debounce = false)
        players.playFor(WATCH_MILLIS, settled = { reading.get() == 0 })
        return ShadowLog.getLogsForTag("OpenTV").map { it.msg }
    }

    /** Counts the calls to the mock provider still being read, which end when Media3 closes their body. */
    private class Reading(private val count: AtomicInteger) : EventListener() {
        override fun callStart(call: Call) {
            count.incrementAndGet()
        }

        override fun callEnd(call: Call) {
            count.decrementAndGet()
        }

        override fun callFailed(call: Call, ioe: IOException) {
            count.decrementAndGet()
        }
    }

    /**
     * Reports its first frame as soon as it has a format. A fake decoder has no surface to show one on, and
     * without it the player's first-frame limit gives up on the stream.
     */
    private class Picturing(private val events: HandlerWrapper, private val listener: VideoRendererEventListener) :
        FakeVideoRenderer(events, listener) {
        override fun onFormatChanged(format: Format) {
            super.onFormatChanged(format)
            events.post { listener.onRenderedFirstFrame(Any(), 0L) }
        }
    }

    /**
     * A provider's live channel: a playlist of its last [WINDOW] 10-second segments, gaining one every 10 s on
     * [now]'s clock, with no `HOLD-BACK`, as IPTV panels send it. During [gap] it gains none; afterwards,
     * everything that aired meanwhile appears at once. The segments are 40 tiny H.264 ones, one after another.
     */
    private class LiveProvider(private val now: () -> Long, private val gap: LongRange) {
        private val startedAt = now()

        private fun published(): Int {
            val t = now() - startedAt
            return AT_START + ((if (t in gap) gap.first else t) / SEGMENT_MILLIS).toInt()
        }

        fun serve(path: String): Triple<Int, String, ByteArray> {
            val count = published()
            val index = Regex("seg(\\d+)\\.ts").find(path)?.groupValues?.get(1)?.toInt()
            return when {
                path.endsWith(".m3u8") -> Triple(HTTP_OK, "application/vnd.apple.mpegurl", playlist(count))
                index == null || index >= count -> Triple(HTTP_NOT_FOUND, "text/plain", ByteArray(0))
                else -> Triple(HTTP_OK, "video/mp2t", segment(index))
            }
        }

        private fun playlist(count: Int): ByteArray {
            val first = maxOf(0, count - WINDOW)
            return buildString {
                append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXT-X-MEDIA-SEQUENCE:$first\n")
                for (i in first until count) append("#EXTINF:10.0,\nseg%02d.ts\n".format(i))
            }.toByteArray()
        }

        private fun segment(index: Int): ByteArray =
            LiveStallTest::class.java.getResourceAsStream("/hls-live/seg%02d.ts".format(index))!!.use { it.readBytes() }
    }

    private companion object {
        const val STREAM = "https://example.com/live/1.m3u8"
        const val SEGMENT_MILLIS = 10_000L
        const val AT_START = 6
        const val WINDOW = 6
        const val GAP_START_MILLIS = 100_000L
        const val WATCH_MILLIS = 200_000L
        const val HTTP_OK = 200
        const val HTTP_NOT_FOUND = 404
    }
}
