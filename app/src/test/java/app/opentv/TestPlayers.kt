/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import android.os.Looper
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.HandlerWrapper
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.test.utils.ExoPlayerTestRunner
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.FakeMediaSource
import androidx.media3.test.utils.FakeSampleStream.FakeSampleStreamItem
import androidx.media3.test.utils.FakeSampleStream.FakeSampleStreamItem.END_OF_STREAM_ITEM
import androidx.media3.test.utils.FakeSampleStream.FakeSampleStreamItem.oneByteSample
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import app.opentv.core.JourneyTimer
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Playable
import app.opentv.diagnostics.PlaybackDiagnostics
import app.opentv.player.DecoderList
import app.opentv.player.DeviceDecoders
import app.opentv.player.PlayerController
import app.opentv.player.torrent.TorrentEngine
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import okhttp3.OkHttpClient
import org.robolectric.Shadows.shadowOf

/*
 * A real ExoPlayer for the player tests (#68), playing fake media instead of a stream. Its clock only
 * moves when a test moves it, so a "playing" film stays where the test put it and a position read
 * after a skip is exact.
 */

/** A one-hour film: seekable, with a fixed length. */
@UnstableApi
val FILM = FakeTimeline.TimelineWindowDefinition(
    /* isSeekable= */
    true,
    /* isDynamic= */
    false,
    /* durationUs= */
    60L * 60 * C.MICROS_PER_SECOND,
)

/** A recording still being written: ExoPlayer can't seek it, so the player skips within what's buffered. */
@UnstableApi
val RECORDING = FakeTimeline.TimelineWindowDefinition(
    /* isSeekable= */
    false,
    /* isDynamic= */
    true,
    /* durationUs= */
    10L * 60 * C.MICROS_PER_SECOND,
)

/**
 * A live channel with live pause's 2 minutes behind the edge to seek into, playing near the edge.
 * ExoPlayer counts a window as live only when its media item carries a live configuration.
 */
@UnstableApi
val LIVE = FakeTimeline.TimelineWindowDefinition(
    /* periodCount= */
    1,
    /* id= */
    "live",
    /* isSeekable= */
    true,
    /* isDynamic= */
    true,
    /* isLive= */
    true,
    /* isPlaceholder= */
    false,
    /* durationUs= */
    120L * C.MICROS_PER_SECOND,
    /* defaultPositionUs= */
    110L * C.MICROS_PER_SECOND,
    /* windowOffsetInFirstPeriodUs= */
    0L,
    listOf(androidx.media3.common.AdPlaybackState.NONE),
    MediaItem.Builder()
        .setUri("https://example.com/live")
        .setLiveConfiguration(MediaItem.LiveConfiguration.Builder().build())
        .build(),
)

/** A live channel that can't be sought, like most providers' live TS: the player has no seek bar. */
@UnstableApi
val UNSEEKABLE_LIVE = FakeTimeline.TimelineWindowDefinition(
    1,
    "live",
    /* isSeekable= */
    false,
    true,
    true,
    false,
    120L * C.MICROS_PER_SECOND,
    110L * C.MICROS_PER_SECOND,
    0L,
    listOf(androidx.media3.common.AdPlaybackState.NONE),
    LIVE.mediaItem,
)

/**
 * A live channel whose stream comes to an end, as an HLS playlist does when it gains `EXT-X-ENDLIST`, or a
 * TS connection the provider closes cleanly: a short window that isn't dynamic, so ExoPlayer ends it.
 */
@UnstableApi
val ENDING_LIVE = FakeTimeline.TimelineWindowDefinition(
    /* isSeekable= */
    false,
    /* isDynamic= */
    false,
    /* durationUs= */
    100L * C.MICROS_PER_SECOND / 1000,
)

/** A live channel whose provider closes the connection after [SESSION_MILLIS], as a panel limiting sessions does. */
@UnstableApi
val SESSION_LIMITED_LIVE = FakeTimeline.TimelineWindowDefinition(
    /* isSeekable= */
    false,
    /* isDynamic= */
    false,
    /* durationUs= */
    SESSION_MILLIS * 1000,
)

const val SESSION_MILLIS = 20L * 60 * 1000

/** What a stream carries, for the tests that care about its sound. */
@UnstableApi
val PICTURE_AND_SOUND = listOf(ExoPlayerTestRunner.VIDEO_FORMAT, ExoPlayerTestRunner.AUDIO_FORMAT)

/** A radio station: sound and nothing else. */
@UnstableApi
val SOUND_ONLY = listOf(ExoPlayerTestRunner.AUDIO_FORMAT)

@UnstableApi
class TestPlayers(private val context: Context) {

    // Not auto-advancing: time moves only when a test moves it.
    val clock = FakeClock(false)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** What the streams of controllers made from now on carry. */
    var formats = listOf(ExoPlayerTestRunner.VIDEO_FORMAT)

    /** What the streams at particular addresses carry instead of [formats]. */
    val formatsAt = mutableMapOf<String, List<Format>>()

    /** What the controllers made from now on believe this device can decode. */
    var decoders: DecoderList = DeviceDecoders()

    /**
     * The sound formats the device's own decoder plays, for the controllers made from now on. Set, a second
     * audio renderer stands behind it as FFmpeg does in the app, playing any sound (#685); null, there's
     * one audio renderer that plays everything.
     */
    var deviceSound: Set<String>? = null

    /** Whether the fake decoder shows anything. Without, it starts and never shows a frame. */
    var showPictures = true

    /** Whether the fake decoder holds the player in buffering, as a real one does until it shows a frame. */
    var decoderStuck = false

    /**
     * Where the only samples the streams of controllers made from now on send are, in milliseconds. The
     * stream then goes on loading and sends nothing more, unless it [thenEnds]. Null sends a whole stream.
     */
    var sendsOnly: List<Long>? = null

    /** Whether a stream that [sendsOnly] a few samples ends after them. */
    var thenEnds = false

    /**
     * Whether the streams of [controller]s made from now on never start and never fail, after any
     * failing ones, as from a panel that takes the connection and sends nothing.
     */
    var hanging = false

    /** Whether [controller]s made from now on are the recording player's, for one still being written. */
    var liveRecording = false

    /**
     * Whether [controller]s made from now on give up on a stream that never starts. Off, because [untilReady]
     * jumps the main looper's clock to the limit before a fake stream is ready (see
     * [PlayerController.Options.limitStartUp]); [StartUpLimitTest] turns it on.
     */
    var limitStartUp = false

    /** What [controller]s made from now on tell about their opens and errors. */
    var diagnostics: PlaybackDiagnostics? = null

    /** What [controller]s made from now on time their starts of playback with. */
    var journeys: JourneyTimer? = null

    /** How a controller's failing streams fail: by default, as a dropped connection does. */
    var failure: () -> IOException = { IOException("Connection dropped") }

    /** Every stream the controllers were handed, in order. */
    val played = mutableListOf<String>()

    /**
     * A [PlayerController] whose every stream plays [window], resolved by [resolve] (by default a
     * stream at a placeholder address). The first [failing] streams fail with [failure].
     * [preview] makes it the controller a preview pane uses; [torrentEngine] is what it plays torrents with.
     */
    @Suppress("LongParameterList") // Each is a way a test sets up the player; all default to the usual.
    fun controller(
        window: FakeTimeline.TimelineWindowDefinition = FILM,
        dvr: Boolean = false,
        failing: Int = 0,
        preview: Boolean = false,
        torrentEngine: TorrentEngine? = null,
        resolve: suspend (MediaKey) -> Playable = ::placeholder,
    ) = PlayerController(
        context,
        scope,
        OkHttpClient(),
        resolve = resolve,
        PlayerController.Options(
            preview = preview,
            dvr = dvr,
            liveRecording = liveRecording,
            limitStartUp = limitStartUp,
            diagnostics = diagnostics,
            journeys = journeys,
            buildPlayer = { builder ->
                val starts = window.takeUnless { hanging }
                val sources = FakeSources(starts, played, failing, formats, formatsAt, failure, samples())
                val device = deviceSound
                if (device == null) {
                    TestExoPlayerBuilder(context)
                        .setClock(clock)
                        .setRenderersFactory { handler, video, audio, _, _ ->
                            val events = clock.createHandler(handler.looper, null)
                            arrayOf(
                                PicturingRenderer(events, video, { showPictures }, { decoderStuck }),
                                FakeAudioRenderer(events, audio),
                            )
                        }
                        .setMediaSourceFactory(sources)
                        .build()
                } else {
                    // The controller's own builder, so its own track selector chooses between the two.
                    builder
                        .setClock(clock)
                        .setRenderersFactory { handler, video, audio, _, _ ->
                            val events = clock.createHandler(handler.looper, null)
                            arrayOf(
                                PicturingRenderer(events, video, { showPictures }, { decoderStuck }),
                                SoundRenderer(events, audio, device::contains),
                                SoundRenderer(events, audio) { true },
                            )
                        }
                        .setMediaSourceFactory(sources)
                        .build()
                }
            },
            decoders = decoders,
            torrentEngine = torrentEngine,
        ),
    )

    /**
     * A [PlayerController] on the renderers it has in the app, so real decoders are chosen from the
     * device's codec list. Plays fake H.264 video to [surface]; a decoder only starts when it has one.
     */
    fun realDecoderController(
        preview: Boolean = false,
        surface: Surface,
        resolve: suspend (MediaKey) -> Playable = ::placeholder,
    ) = PlayerController(
        context,
        scope,
        OkHttpClient(),
        resolve = resolve,
        PlayerController.Options(
            preview = preview,
            limitStartUp = limitStartUp,
            buildPlayer = { builder ->
                builder
                    .setClock(FakeClock(true))
                    .setMediaSourceFactory(FakeSources(FILM, played, failing = 0, formats, formatsAt))
                    .build()
                    .apply { setVideoSurface(surface) }
            },
        ),
    )

    /**
     * A [PlayerController] reading [resolve]'s addresses through the app's own data sources rather than fake
     * media, for how a real file fails, over [client] for a web address. Its player runs on [clock], so it only
     * moves on in [until]. [torrentEngine] is what it plays torrents with.
     */
    fun realSourceController(
        client: OkHttpClient = OkHttpClient(),
        torrentEngine: TorrentEngine? = null,
        resolve: suspend (MediaKey) -> Playable,
    ) = PlayerController(
        context,
        scope,
        client,
        resolve = resolve,
        PlayerController.Options(
            limitStartUp = limitStartUp,
            journeys = journeys,
            buildPlayer = { builder -> builder.setClock(clock).build() },
            torrentEngine = torrentEngine,
        ),
    )

    /** Cancels what the controllers left running, such as an automatic restart, so it can't outlive the test. */
    fun close() = scope.cancel()

    /** Starts [controller] on a stream and lets it buffer until it's playing. */
    fun play(controller: PlayerController, isLive: Boolean = false) {
        controller.play(PlayerController.Request(if (isLive) MediaKey.Live(1) else MediaKey.Movie(1)), debounce = false)
        untilReady(controller.player)
    }

    /**
     * Runs the main thread, where the controller's zap delay and restarts wait, until [done]. Moves its
     * clock on in small steps, letting a portal call on another thread come back in between.
     */
    fun until(done: () -> Boolean) {
        repeat(MAX_TICKS) {
            if (done()) return
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TICK_MILLIS * 10))
            clock.advanceTime(TICK_MILLIS)
            Thread.sleep(1)
        }
        error("Gave up waiting on the controller")
    }

    fun untilReady(player: ExoPlayer) {
        repeat(MAX_TICKS) {
            if (player.playbackState == Player.STATE_READY) return
            clock.advanceTime(TICK_MILLIS)
            TestPlayerRunHelper.run(player).untilPendingCommandsAreFullyHandled()
        }
        error("The player never got ready: state ${player.playbackState}")
    }

    /** Moves the main thread's clock on by [millis], running whatever was waiting on it. */
    fun advance(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    /**
     * Plays [player] on for [millis], moving its [clock] and Android's together in [step]s. Unlike [until],
     * which runs the main looper ahead, the two stay level: Media3 times an HLS playlist's refreshes, and
     * decides it's stuck, on Android's clock, while a test's provider publishes on the player's.
     *
     * Media3 loads on its own threads, in real time, so after each step the playback thread is run until
     * every load it has started has finished. Without that, how far the clocks got while a segment loaded
     * depended on how busy the machine was.
     */
    fun playFor(player: ExoPlayer, millis: Long, step: Long = PLAY_STEP_MILLIS) {
        val loads = LoadsUnderway().also(player::addAnalyticsListener)
        try {
            repeat((millis / step).toInt()) {
                advance(step)
                clock.advanceTime(step)
                val giveUpAt = System.nanoTime() + SETTLE_LIMIT_NANOS
                do {
                    check(System.nanoTime() < giveUpAt) { "A load never finished" }
                    TestPlayerRunHelper.run(player).untilPendingCommandsAreFullyHandled()
                } while (loads.count > 0)
            }
        } finally {
            player.removeAnalyticsListener(loads)
        }
    }

    /** Media3's loads started and not yet over, each try of a retried one counted on its own. */
    private class LoadsUnderway : AnalyticsListener {
        var count = 0
            private set

        override fun onLoadStarted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            retryCount: Int,
        ) {
            count++
        }

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            count--
        }

        override fun onLoadCanceled(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            count--
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: IOException,
            wasCanceled: Boolean,
        ) {
            count--
        }
    }

    /**
     * Runs [controller], whose streams keep failing, until it stops restarting them by itself:
     * [AUTO_TRIES] more streams than [before] were handed over and the last one failed. Then waits
     * out [RESTARTS_MILLIS], so a restart that shouldn't happen would have.
     */
    fun untilItStopsRestarting(controller: PlayerController, before: Int = 0) {
        until { played.size == before + AUTO_TRIES && controller.state.value is PlayerController.State.Error }
        advance(RESTARTS_MILLIS)
    }

    /**
     * The fake decoder reports its first frame only on a surface, and a [androidx.media3.ui.PlayerView]
     * has none under Robolectric. So this one reports it by itself, as soon as it has a format.
     */
    private class PicturingRenderer(
        private val events: HandlerWrapper,
        private val listener: VideoRendererEventListener,
        private val showsPictures: () -> Boolean,
        private val stuck: () -> Boolean,
    ) : FakeVideoRenderer(events, listener) {
        override fun isReady() = !stuck() && super.isReady()

        override fun isEnded() = !stuck() && super.isEnded()

        override fun onFormatChanged(format: Format) {
            super.onFormatChanged(format)
            if (showsPictures()) events.post { listener.onRenderedFirstFrame(Any(), 0L) }
        }
    }

    /** An audio renderer that plays only the sound formats [plays] accepts. */
    private class SoundRenderer(
        events: HandlerWrapper,
        listener: AudioRendererEventListener,
        private val plays: (String) -> Boolean,
    ) : FakeAudioRenderer(events, listener) {
        override fun supportsFormat(format: Format): Int {
            val mimeType = format.sampleMimeType
            val handled = mimeType != null && MimeTypes.isAudio(mimeType) && plays(mimeType)
            return RendererCapabilities.create(if (handled) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_SUBTYPE)
        }
    }

    private fun samples(): List<FakeSampleStreamItem>? = sendsOnly?.let { sent ->
        val start = FakeTimeline.TimelineWindowDefinition.DEFAULT_WINDOW_OFFSET_IN_FIRST_PERIOD_US
        sent.map { oneByteSample(start + it * 1000, C.BUFFER_FLAG_KEY_FRAME) } +
            listOfNotNull(END_OF_STREAM_ITEM.takeIf { thenEnds })
    }

    /** With no [window], the player waits for one for ever, buffering, and never reports an error. */
    @Suppress("LongParameterList") // What the controllers' streams do, one property each.
    private class FakeSources(
        private val window: FakeTimeline.TimelineWindowDefinition?,
        private val played: MutableList<String>,
        private var failing: Int,
        private val formats: List<Format>,
        private val formatsAt: Map<String, List<Format>>,
        private val failure: () -> IOException = { IOException("Connection dropped") },
        private val samples: List<FakeSampleStreamItem>? = null,
    ) : MediaSource.Factory {
        override fun createMediaSource(mediaItem: MediaItem): MediaSource {
            val address = mediaItem.localConfiguration?.uri.toString()
            played += address
            if (failing-- > 0) return FailingSource(failure)
            val timeline = window?.let(::FakeTimeline)
            val carried = formatsAt.getOrDefault(address, formats).toTypedArray()
            return if (samples == null) {
                FakeMediaSource(timeline, *carried)
            } else {
                FakeMediaSource(timeline, DrmSessionManager.DRM_UNSUPPORTED, { _, _ -> samples }, *carried)
            }
        }

        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this

        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this

        override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER)
    }

    /** A stream that fails with [failure] before it ever starts. */
    private class FailingSource(private val failure: () -> IOException) : FakeMediaSource(null) {
        override fun maybeThrowSourceInfoRefreshError() = throw failure()
    }

    companion object {
        /** How many times a stream is tried before the player stops restarting it by itself: once, and twice again. */
        const val AUTO_TRIES = 3

        /** Longer than the player waits before restarting by itself, twice over. */
        const val RESTARTS_MILLIS = 10_000L

        private fun placeholder(key: MediaKey) = Playable.Ready(
            key,
            "https://example.com/stream",
            userAgent = "",
            title = "Film",
            isLive = key is MediaKey.Live,
        )

        private const val TICK_MILLIS = 10L
        private const val PLAY_STEP_MILLIS = 100L
        private const val SETTLE_LIMIT_NANOS = 10_000_000_000L
        private const val MAX_TICKS = 500
    }
}
