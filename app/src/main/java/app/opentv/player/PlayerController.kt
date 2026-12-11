/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.opentv.core.JourneyTimer
import app.opentv.core.ReportedSource
import app.opentv.core.ViewerError
import app.opentv.data.model.Source
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Playable
import app.opentv.data.repo.RecordedOn
import app.opentv.data.repo.SubtitlePreference
import app.opentv.diagnostics.PlaybackDiagnostics
import app.opentv.isRunningOnTelevision
import app.opentv.player.torrent.TorrentDataSource
import app.opentv.player.torrent.TorrentEngine
import app.opentv.player.torrent.TorrentPlayback
import app.opentv.player.torrent.TorrentStatus
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Owns the single [ExoPlayer] instance and everything about switching what it is playing.
 *
 * ## Why one player, reused
 *
 * The obvious implementation of "change channel" is release the player and build a new one.
 * On a low-end TV box that takes long enough that a user pressing channel-up four times in a
 * row can queue four constructions and four teardowns, and the codec ends up in a state where
 * nothing plays until the app is killed. That is the "changing channels too quickly causes
 * streams to fail" class of bug, and it is entirely self-inflicted.
 *
 * OpenTV keeps exactly one player for the lifetime of the screen and only ever swaps its
 * media item. Requests are debounced, and an in-flight switch is cancelled the moment a newer
 * one arrives, so holding channel-up costs one actual tune — the one the user stopped on.
 */
@OptIn(UnstableApi::class)
class PlayerController(
    context: Context,
    private val scope: CoroutineScope,
    /**
     * What every stream is read through. Players are given [app.opentv.core.ServiceLocator.Graph.streamingHttpClient]:
     * the catalogue client's call timeout would cut a live channel off after five minutes (#268).
     */
    internal val httpClient: OkHttpClient,
    /**
     * Turns a key into its stream: [app.opentv.data.repo.PlaybackSources.forWatching]. Asked after
     * the zap delay rather than by the caller, so zapping through Stalker channels mints one link,
     * not one per press, and again on each restart, so a link that has expired is minted anew.
     */
    private val resolve: suspend (MediaKey) -> Playable,
    private val options: Options = Options(),
) {

    /** Channel-surf debounce for this controller — longer for the preview so browsing is calm. */
    private val switchDebounceMillis = if (options.preview) PREVIEW_SWITCH_DEBOUNCE_MILLIS else SWITCH_DEBOUNCE_MILLIS

    sealed interface State {
        data object Idle : State
        data class Buffering(val title: String) : State
        data class Playing(val title: String) : State

        /**
         * Playback stopped and retries are exhausted. [reason] is the sentence and detail line to show.
         * [anotherStreamOf] is the title an add-on's stream was of, when another of its streams is worth
         * picking instead; null otherwise.
         */
        data class Error(
            val title: String,
            val reason: ViewerError,
            val canRetry: Boolean,
            val anotherStreamOf: MediaKey.Title? = null,
        ) : State
    }

    /** How this controller's player is set up, for what it will be asked to play. */
    data class Options(
        val subtitlesEnabled: Boolean = true,
        /**
         * Tunes the player for the guide's muted preview pane: a shallow start buffer so a highlighted
         * channel shows a frame quickly, and a longer switch debounce so scrolling the channel list
         * does not tune to every channel passed over. The full-screen players leave this false and keep
         * the deep buffer that rides out a twitchy IPTV source.
         */
        val preview: Boolean = false,
        /**
         * Turns the live player into a shallow DVR: a retained back-buffer so the viewer can pause and
         * rewind live TV within the last few minutes. Off by default because holding minutes of video
         * in memory is a real cost on a cheap box; the recording player and preview never set it.
         */
        val dvr: Boolean = false,
        /**
         * When set, `smb://` media (a recording on a NAS) is read through this source so it plays and
         * seeks in-app. Null for the live/VOD players, which never see an smb URI.
         */
        val smbDataSourceFactory: androidx.media3.datasource.DataSource.Factory? = null,
        /**
         * When set, `optvrec://<id>` media (a recording still being written) is read through this
         * tail-following source so it can be watched while it records. Null everywhere except the
         * recording player.
         */
        val growingDataSourceFactory: androidx.media3.datasource.DataSource.Factory? = null,
        /**
         * Playing a recording that is still being written (watch-while-recording). Playback is held a
         * cushion *behind* the file's growing edge (see the LIVE_REC_* constants) so the bursty arrival
         * of an IPTV source — worst when the recording is read back over SMB from a NAS, where each read
         * is a network round-trip — rides over the gaps instead of stalling on every one.
         */
        val liveRecording: Boolean = false,
        /**
         * Whether a stream that never starts playing is given up on (see [StartUpWatch]). Always on in the
         * app. Tests that wait on the player with Media3's run helpers turn it off: those run the main
         * looper a task at a time, which jumps its clock straight to the limit's delay whenever nothing
         * else is due, so a fake stream that would be ready a moment later is given up on first.
         */
        val limitStartUp: Boolean = true,
        /**
         * Builds the player from the configured builder. Tests swap in a player with fake media sources
         * and a fake clock; everything else keeps the default.
         */
        val buildPlayer: (ExoPlayer.Builder) -> ExoPlayer = ExoPlayer.Builder::build,
        /** What this device can decode, which decides the tracks it refuses. */
        val decoders: DecoderList = DeviceDecoders(),
        /** Told how long each film and episode took to open, and every error shown. None for the preview. */
        val diagnostics: PlaybackDiagnostics? = null,
        /** Times each start of playback, as the `playback-start` journey (ADR 0010). None for the preview. */
        val journeys: JourneyTimer? = null,
        /**
         * What an add-on's torrent plays through (#670): started on one when it's asked for, stopped, which
         * deletes its pieces, when something else is or the player is released. Only the film and episode
         * player has one; nothing else is handed a torrent.
         */
        val torrentEngine: TorrentEngine? = null,
    )

    /**
     * A Quality that playback may step down to: what plays it, what a viewer calls it, and where to
     * start, since a Movie's or Episode's Qualities each keep their own resume point.
     */
    data class Quality(val key: MediaKey, val label: String, val startPositionMillis: Long = 0L)

    /**
     * [startPositionMillis] is ignored for live streams, which are never resumed. [lower] are the
     * Qualities to step down to, best first, should this device turn out not to play this one, which
     * [label] names; none for a Quality the viewer picked themselves. [stepsForSound] also steps down
     * when none of the sound can play: a film is worth nothing silent, where a Channel's picture may be.
     */
    data class Request(
        val key: MediaKey,
        val startPositionMillis: Long = 0L,
        val label: String = "",
        val lower: List<Quality> = emptyList(),
        val stepsForSound: Boolean = false,
    )

    private val opens = OpenTimer(options.diagnostics, options.journeys)
    private val states = PlayerStates(options.diagnostics, opens)
    val state: StateFlow<State> = states.flow

    /** The current stream's tracks (audio/text/video), for the in-player pickers. */
    private val _tracks = MutableStateFlow(Tracks.EMPTY)
    val tracks: StateFlow<Tracks> = _tracks.asStateFlow()

    /**
     * Whether the player means to play. The screens draw "paused" from this rather than keeping their
     * own flag, because the controller resumes playback by itself (a new stream, an automatic restart
     * after a dropped connection) and a copy would then claim the picture is paused while it plays.
     */
    private val _playWhenReady = MutableStateFlow(false)
    val playWhenReady: StateFlow<Boolean> = _playWhenReady.asStateFlow()

    private val strings = context.applicationContext

    /** Decided once, as the app does at launch, so sentences say "this TV" or "this device". */
    private val onTelevision = isRunningOnTelevision(context)

    /**
     * Not for a recording still being written, which waits on the recording growing, from a local file or
     * the viewer's NAS, so the start-up limit's sentence would blame a provider that isn't there.
     */
    private val limitStartUp = options.limitStartUp && !options.liveRecording

    private val playbackLog = if (options.preview) null else PlaybackLog()

    /** Whether the stream on the player is live, for [playbackLog]. */
    private val onAir: Boolean get() = onPlayer?.isLive == true

    private val guard: StreamGuard = StreamGuard(
        strings,
        scope,
        options.decoders,
        moveDown = { forSound ->
            val playing = current?.takeIf { !forSound || it.stepsForSound }
            playing?.lower?.firstOrNull()?.let { next ->
                playbackLog?.steppingDown(forSound, live = onAir)
                gaveUp = true
                player.stop()
                play(
                    Request(
                        next.key,
                        next.startPositionMillis,
                        next.label,
                        playing.lower.drop(1),
                        playing.stepsForSound,
                    ),
                    debounce = false,
                )
                StreamGuard.Step(playing.label, next)
            }
        },
        onTelevision = onTelevision,
    ) { reason, canRetry, torrentStalled ->
        // Before anything reports an error, so none flashes up. The player's stopped and marked so
        // first, so a state it's already reporting can't cover the sentence.
        gaveUp = true
        player.stop()
        // Left running, it would go on fetching, and showing the viewer's address, behind the sentence.
        if (torrentStalled) torrents.play(null)
        val another = (onPlayer?.key as? MediaKey.AddonStream)?.title?.takeIf { torrentStalled }
        states.publish(State.Error(_title.value, reason, canRetry, another))
    }

    /** A short message for the viewer, up for about 5 seconds. It takes no focus. */
    val notice: StateFlow<String?> get() = guard.notice

    /** The Quality this stream stepped down to by itself, so a screen can show it as the one playing. */
    val steppedDownTo: StateFlow<MediaKey?> get() = guard.steppedDownTo

    private var switchJob: Job? = null
    private val streamSubtitles = StreamSubtitles()
    private var current: Request? = null

    /** What [titled] is called, once [resolve] has said. */
    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    // Only the kind, never which Source: all a failure's Error Report may name (ADR 0010).
    private val _reportedSource = MutableStateFlow<ReportedSource?>(null)

    /** The kind of Source the stream on the player comes from, once it's known, for a failure's Error Report. */
    val reportedSource: StateFlow<ReportedSource?> = _reportedSource.asStateFlow()
    private var titled: MediaKey? = null
    private var loaded: MediaKey? = null
    private val counts = RestartCounts()

    /** Whether the stream on the player has played since it loaded, for [PlaybackRecovery]. */
    private var hadPlayed = false

    /** Where the stream on the player is kept, if it's a finished recording, so its failures say so. */
    private var recordedOn: RecordedOn? = null

    /** The stream handed to the player last, for a look at what it sent should the player fail to read it. */
    private var onPlayer: Playable.Ready? = null

    /** Counts [play]s, so a sentence worked out after a failure can tell it's been overtaken. */
    private var tunes = 0

    /** Whether the controller itself has stopped this stream, until the next one starts. */
    private var gaveUp = false

    /**
     * How the app being behind another holds playback back (#356). Every way a stream starts goes through
     * [play], an automatic restart and a step down included, so it's decided there, not by each caller.
     */
    private var hold = Hold.NONE

    /**
     * Held so the User-Agent can be swapped per source before each tune.
     *
     * Providers commonly 403 any client whose UA they do not recognise, and the workaround —
     * "try a different User-Agent" — is useless unless the setting actually reaches the
     * player's HTTP layer. Setting it on the factory applies it to data sources created for
     * subsequent loads, which is exactly the granularity we need.
     */
    private val httpFactory = OkHttpDataSource.Factory(httpClient).apply {
        setDefaultRequestProperties(mapOf("User-Agent" to Source.DEFAULT_USER_AGENT))
    }

    private val dataSourceFactory: androidx.media3.datasource.DataSource.Factory =
        DefaultDataSource.Factory(context, httpFactory).let { default ->
            val custom = buildMap<String, androidx.media3.datasource.DataSource.Factory> {
                options.smbDataSourceFactory?.let { put("smb", it) }
                options.growingDataSourceFactory?.let { put("optvrec", it) }
                options.torrentEngine?.let { put("magnet", TorrentDataSource.Factory(it, options.journeys)) }
            }
            if (custom.isEmpty()) default else RoutingDataSourceFactory(default, custom)
        }

    private val loadErrorPolicy = IptvLoadErrorPolicy()

    /**
     * Where the torrent this player is playing has got to, for the screen to show it connecting and how
     * many people it has found; [TorrentStatus.Idle] when it isn't playing one.
     */
    val torrent: StateFlow<TorrentStatus> get() = torrents.status

    /** Starts the torrent each stream needs, and stops this player's when it plays something else or goes. */
    private val torrents = TorrentPlayback(options.torrentEngine)

    /**
     * Held so captions can be turned on and off at runtime. Prefer the device language when
     * captions are on; [setSubtitlesEnabled] flips the text renderer off entirely.
     */
    private val trackSelector = SizeLimitedTrackSelector(context, options.decoders).apply {
        parameters = buildUponParameters()
            .setPreferredTextLanguage(Locale.getDefault().language)
            .setSelectUndeterminedTextLanguage(true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !options.subtitlesEnabled)
            .build()
    }

    private val bufferPlan = BufferPlan.forPlayer(options.preview, options.dvr, options.liveRecording)

    /** Says when the buffer is full, which is when a live pause has to end. */
    internal val bufferWatch = BufferWatch(bufferPlan.loadControl())

    /** Whether the player has stopped loading because its buffer is full. */
    val bufferFull: StateFlow<Boolean> get() = bufferWatch.full

    /** The longest live TV can stay paused on this device; 0 unless live pause is on. */
    val livePauseMillis: Int get() = bufferPlan.backBufferMillis

    // Fallback is for the full-screen players: a muted preview that can't start says so on its tile
    // rather than spend a cheap box's time trying every decoder for each channel passed over. FFmpeg's sound
    // is only for them too, since the preview is muted.
    val player: ExoPlayer = ExoPlayer.Builder(
        context,
        if (options.preview) {
            DefaultRenderersFactory(context)
        } else {
            SetteeRenderersFactory(context).setEnableDecoderFallback(true)
        },
    )
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(dataSourceFactory)
                .setLoadErrorHandlingPolicy(loadErrorPolicy),
        )
        .setTrackSelector(trackSelector)
        .setLoadControl(bufferWatch)
        .let(options.buildPlayer)
        .apply {
            // Set on the player rather than the builder so it holds however the player was built. A muted
            // preview mustn't take the sound: asking for it would pause the viewer's music in another app.
            val handleAudioFocus = !options.preview
            setAudioAttributes(MEDIA_AUDIO, handleAudioFocus)
            addAnalyticsListener(DecoderLog.listener)
            playbackLog?.let(::addAnalyticsListener)
            addAnalyticsListener(guard.firstFrameListener { isWaitingForData(bufferPlan.forPlaybackMillis) })
            addAnalyticsListener(opens)
            addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    _tracks.value = tracks
                    // What's left of the last stream says nothing about the one on its way.
                    if (!isSwitching) guard.tracksChanged(tracks, soundWanted = audioEnabled)
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    _playWhenReady.value = playWhenReady
                    // Full before a pause says nothing about after it: the player asks again
                    // within a second, and a pause only ends on an answer given while paused.
                    bufferWatch.update(full = false)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (gaveUp) return
                    states.publish(
                        when (playbackState) {
                            Player.STATE_BUFFERING -> State.Buffering(_title.value)
                            Player.STATE_READY -> {
                                counts.played()
                                hadPlayed = true
                                guard.arrived()
                                State.Playing(_title.value)
                            }
                            Player.STATE_IDLE -> states.value
                            // A stream can end without ever being ready, such as one started at its very end.
                            // The last stream ending while the next is on its way says nothing about that one.
                            Player.STATE_ENDED -> {
                                guard.arrived()
                                if (isSwitching) states.value else current?.let(::streamEnded) ?: State.Idle
                            }
                            else -> states.value
                        },
                    )
                }

                override fun onPlayerError(error: PlaybackException) {
                    // The last stream, failing while the next one is on its way: it says nothing about
                    // that one, and restarting `current` would cancel its switch and ask for it again.
                    if (isSwitching) {
                        gaveUp = true
                        player.stop()
                        return
                    }
                    guard.leaving()
                    DecoderLog.logFailure(error)
                    val request = current
                    val recovery = counts.failed(error, hadPlayed, recordedOn)
                    val title = _title.value
                    // The last stream's format lingers until this one's tracks are known, so only a
                    // selected video track's counts.
                    val format = player.videoFormat.takeIf { player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) }
                    val stream = onPlayer
                    val failedRecordedOn = recordedOn
                    fun failed(start: StreamStart?) = State.Error(
                        title = title,
                        reason = PlaybackErrors.describe(
                            strings,
                            error,
                            onTelevision,
                            format,
                            failedRecordedOn,
                            FailedStream(stream?.key, start),
                        ),
                        canRetry = recovery.canRetry,
                        anotherStreamOf = anotherStreamOf(error, stream?.key),
                    )
                    if (stream != null && isUnreadable(error) && stream.isWebAddress) {
                        // Whether it was a web page or a file the player can't read is only in the bytes it sent.
                        val tune = tunes
                        scope.launch {
                            val start = StreamPeek.startOf(httpClient, stream.url, stream.headersSent)
                            // Anything asked for meanwhile, a restart included, has a sentence of its own.
                            if (tune == tunes) states.publish(failed(start))
                        }
                    } else {
                        states.publish(failed(start = null))
                    }
                    if (recovery.canRestart && request != null) {
                        playbackLog?.restartingAfter(error, live = onAir)
                        restartLater(request)
                    }
                }

                /**
                 * A live stream that ends raises no error: the provider closed the connection cleanly (another device
                 * on the account took it, or a session limit), or the playlist was marked ended as the channel went
                 * off air. Left as [State.Idle], the viewer would see the last frame with nothing to say why, so it's
                 * treated as a dropped connection: restarted, then a sentence with Try again.
                 */
                private fun streamEnded(request: Request): State? {
                    val recovery = counts.ended(request.key, player.clock.elapsedRealtime())
                    return when {
                        recovery == null -> null
                        recovery.canRestart -> {
                            playbackLog?.restartingAfterEnd(live = onAir)
                            restartLater(request)
                            State.Buffering(_title.value)
                        }
                        else -> State.Error(
                            _title.value,
                            PlaybackErrors.describe(strings, PlaybackErrors.Stopped.STREAM_ENDED),
                            recovery.canRetry,
                        )
                    }
                }

                private fun restartLater(request: Request) {
                    scope.launch {
                        delay(AUTO_RESTART_DELAY_MILLIS)
                        if (current == request) play(request, debounce = false, restart = true)
                    }
                }
            })
        }

    /**
     * Whether a sound track is selected, for this stream and the ones after it. Off selects no audio
     * track rather than setting the volume to 0: Dolby passed straight through over HDMI can ignore
     * the player's volume, and it spares a cheap box decoding audio nobody is listening to.
     */
    var audioEnabled: Boolean
        get() = C.TRACK_TYPE_AUDIO !in player.trackSelectionParameters.disabledTrackTypes
        set(enabled) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !enabled)
                .build()
        }

    init {
        if (options.preview) audioEnabled = false
    }

    /**
     * Switches playback.
     *
     * @param debounce when true (the default for channel surfing) the switch waits briefly so
     * that rapid presses collapse into a single tune. Pass false for a deliberate selection.
     * @param skipped what the Quality this device isn't going to try is called, if this plays in its place.
     * @param restart only for the controller's own restarts, which keep counting towards their limit.
     */
    fun play(request: Request, debounce: Boolean = true, skipped: String? = null, restart: Boolean = false) {
        // Cancelling here is what makes fast channel-changing safe: the previous switch never
        // reaches the player, so we never stack prepares.
        switchJob?.cancel()
        tunes++
        // An automatic restart keeps counting, so a stream that keeps dropping stops after a couple
        // of restarts rather than retrying (and, on a portal, minting a link) forever. Anything else
        // is asked for, even the same channel picked again, so it gets restarts of its own.
        if (!restart) counts.forget()
        if (request.key != current?.key) guard.forgetNotices()
        current = request
        guard.leaving()
        // Live TV behind another app: nothing connects, and coming back plays the latest one asked for.
        if (hold == Hold.STOPPED) return
        opens.asked(request.key, restart)

        switchJob = scope.launch {
            if (debounce) delay(switchDebounceMillis)

            // A restart keeps its title while it asks again; a new channel has none until it's known.
            if (request.key != titled) {
                _title.value = ""
                _reportedSource.value = null
            }
            states.publish(State.Buffering(_title.value))
            val playable = when (val resolved = resolve(request.key)) {
                is Playable.Ready -> resolved
                is Playable.Failed -> {
                    // The last stream is still on the player. Left playing, it'd be heard behind the
                    // sentence and its next state would cover it.
                    gaveUp = true
                    player.stop()
                    torrents.play(null)
                    loaded = null
                    // Whether stop() empties the player's tracks is ExoPlayer's business; the options
                    // offered under the sentence mustn't be the last stream's.
                    _tracks.value = Tracks.EMPTY
                    val title = resolved.title.ifEmpty { _title.value }
                    val reason = PlaybackErrors.describe(strings, resolved.failure, resolved.cause, onTelevision)
                    states.publish(State.Error(title, reason, true))
                    return@launch
                }
            }
            opens.resolved(playable)
            _reportedSource.value = playable.source
            _title.value = playable.title
            titled = request.key
            // The whole set is replaced, so an add-on's headers never ride along on the next stream.
            httpFactory.setDefaultRequestProperties(playable.headersSent)
            onPlayer = playable
            states.publish(State.Buffering(playable.title))

            val mediaItem = playable.mediaItem()

            with(player) {
                // stop() rather than release(): keeps the codec and the surface alive.
                stop()
                // After the last stream has stopped reading, so a torrent it was waiting on stops under nothing.
                torrents.play(playable.torrent)
                gaveUp = false
                hadPlayed = false
                recordedOn = playable.recordedOn
                guard.started(limitStartUp, recordedOn, torrent = playable.torrent != null)
                clearMediaItems()
                // Each stream starts with text off, then applySubtitlePreference picks its track.
                // Left on from the last stream, the selector would choose a track itself, in the
                // device language, and the Profile's language would only reach the first channel.
                disableText()
                streamSubtitles.newStream()
                setMediaItem(mediaItem)
                loaded = request.key
                if (!playable.isLive && request.startPositionMillis > 0) {
                    seekTo(request.startPositionMillis)
                }
                // Paused behind another app, a stream that starts meanwhile waits there too.
                playWhenReady = hold != Hold.PAUSED
                prepare()
            }
        }
        skipped?.let { guard.steppedDown(it, Quality(request.key, request.label)) }
    }

    /** Whether a [play] hasn't reached the player yet, so [player] still holds the last stream. */
    val isSwitching: Boolean get() = switchJob?.isActive == true

    fun retry() {
        current?.let { play(it, debounce = false) }
    }

    /**
     * Turns subtitles on or off for the current stream. On is *not* merely "allow the text renderer" — that leaves it
     * to the selector to guess a language, which for a lot of IPTV streams guesses nothing and
     * the user sees no captions even though they turned them on. So On explicitly selects a track,
     * in [preferredLanguage] when the stream has it (see [chooseSubtitleTrack]); Off disables text
     * entirely.
     */
    fun setSubtitlesEnabled(enabled: Boolean, preferredLanguage: String? = null) {
        if (!enabled) {
            disableText()
            return
        }
        val candidates = _tracks.value.groups
            .filter { it.type == C.TRACK_TYPE_TEXT }
            .flatMap { group -> (0 until group.length).map { group to it } }
        val choice = chooseSubtitleTrack(
            candidates.map { (group, i) -> SubtitleTrack(group.getTrackFormat(i).language, group.isTrackSupported(i)) },
            preferred = preferredLanguage,
            device = Locale.getDefault().language,
        )
        if (choice != null) {
            val (group, i) = candidates[choice]
            selectTrack(group, i)
        } else {
            // Nothing to select yet — allow the renderer so a track that arrives later can be
            // picked up, and re-assert once tracks change.
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        }
    }

    /**
     * Applies a Profile's Subtitle Preference to the current stream, once its text tracks are known
     * (see [StreamSubtitles]). Safe to call on every tracks or preference change.
     *
     * A film or episode passes its Downloaded Subtitles ([downloaded], their languages) to be among
     * the choices (see [chooseSubtitle]). The pick is returned when it's one of those, for the screen
     * to show: those are drawn by the screen, so the stream's text goes off. With some, it waits until
     * the stream's tracks are known, or a Downloaded Subtitle would win over a track in the same
     * language that just hadn't arrived yet.
     */
    fun applySubtitlePreference(
        preference: SubtitlePreference?,
        downloaded: List<String> = emptyList(),
    ): SubtitlePick.Downloaded? {
        val groups = _tracks.value.groups
        val hasText = groups.any { it.type == C.TRACK_TYPE_TEXT } || (groups.isNotEmpty() && downloaded.isNotEmpty())
        if (!streamSubtitles.shouldTurnOn(preference, hasText)) return null
        val candidates = groups
            .filter { it.type == C.TRACK_TYPE_TEXT }
            .flatMap { group -> (0 until group.length).map { group to it } }
        val pick = chooseSubtitle(
            candidates.map { (group, i) -> SubtitleTrack(group.getTrackFormat(i).language, group.isTrackSupported(i)) },
            downloaded,
            preferred = preference?.language,
            device = Locale.getDefault().language,
        )
        return when (pick) {
            is SubtitlePick.Stream -> {
                val (group, i) = candidates[pick.index]
                selectTrack(group, i)
                null
            }
            is SubtitlePick.Downloaded -> {
                disableText()
                pick
            }
            null -> {
                setSubtitlesEnabled(true, preference?.language)
                null
            }
        }
    }

    /** The stream's text tracks' languages, as [AutoSubtitles] needs them. */
    val streamSubtitleLanguages: List<String?>
        get() = _tracks.value.groups.filter { it.type == C.TRACK_TYPE_TEXT }
            .flatMap { group -> (0 until group.length).map { group.getTrackFormat(it).language } }

    /** Force a specific audio or text track on (used by the in-player pickers). */
    fun selectTrack(group: Tracks.Group, trackIndex: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
            .setTrackTypeDisabled(group.type, false)
            .build()
    }

    /** Turn subtitles off entirely. */
    fun disableText() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    fun seekBackward() = player.seekBy(-SEEK_INCREMENT_MILLIS)

    fun seekForward() = player.seekBy(SEEK_INCREMENT_MILLIS)

    val isSeekable: Boolean get() = player.isCurrentMediaItemSeekable

    /**
     * How far through what was asked for playback is. While the next stream resolves, the player still
     * reports the last one's position, and a seek bar reading that would show the wrong title's place.
     */
    val positionMillis: Long
        get() = current?.takeIf { it.key != loaded }?.startPositionMillis
            ?: player.currentPosition.coerceAtLeast(0)

    fun stop() {
        switchJob?.cancel()
        guard.leaving()
        guard.forgetNotices()
        current = null
        loaded = null
        player.stop()
        player.clearMediaItems()
        torrents.play(null)
        states.publish(State.Idle)
    }

    /**
     * Whether the app is behind another one, outside picture-in-picture (#356). Going behind, a film or
     * episode pauses and stays paused, whatever starts meanwhile (a restart after a dropped connection,
     * a step down, the next episode), and coming back doesn't play it. Live TV stops instead and closes
     * its connection, so a single-connection account is free for another TV; nothing asked for meanwhile
     * connects, and coming back tunes in the latest. An error on screen stays there for the viewer.
     *
     * A property rather than functions, as [audioEnabled] is: it's a state the screen sets.
     */
    var behindAnotherApp: Boolean = false
        set(behind) {
            if (behind == field) return
            field = behind
            // Paused, a stream needn't play; stopped, none is on its way. Either way, not its fault.
            guard.held = behind
            if (behind) {
                // Nothing playing yet counts as live: then nothing connects unseen.
                val live = current?.key.let { it == null || it is MediaKey.Live }
                hold = if (live) Hold.STOPPED else Hold.PAUSED
                if (!live) {
                    player.playWhenReady = false
                } else if (states.value !is State.Error) {
                    switchJob?.cancel()
                    guard.leaving()
                    loaded = null
                    player.stop()
                    player.clearMediaItems()
                    states.publish(State.Idle)
                }
            } else {
                val was = hold
                hold = Hold.NONE
                if (was == Hold.STOPPED && states.value !is State.Error) {
                    // Asked for afresh, as a portal's link may have expired meanwhile.
                    current?.let { play(it, debounce = false) }
                }
            }
        }

    fun release() {
        switchJob?.cancel()
        guard.release()
        player.release()
        torrents.play(null)
    }

    private enum class Hold { NONE, PAUSED, STOPPED }

    companion object {
        /** How far rewind and fast-forward skip, on screen and on the remote. */
        const val SEEK_INCREMENT_MILLIS = 15_000L

        /** How long a full-screen player's switch waits for another before it tunes. */
        const val SWITCH_DEBOUNCE_MILLIS = 350L
        private const val AUTO_RESTART_DELAY_MILLIS = 1_500L

        // Debounce channel-surfing in the guide preview harder, so scrolling the list doesn't tune
        // to every channel in passing.
        private const val PREVIEW_SWITCH_DEBOUNCE_MILLIS = 700L

        /** Live TV, films and episodes alike: the system treats them all as a film's sound. */
        private val MEDIA_AUDIO = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
    }
}

// Seeks by our own step rather than the player's seekBack()/seekForward(), so the step is
// PlayerController's constant whichever way the player was built. Clamped the same way ExoPlayer clamps.
private fun Player.seekBy(deltaMillis: Long) {
    if (!isCurrentMediaItemSeekable) return
    val end = duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
    seekTo((currentPosition + deltaMillis).coerceIn(0L, end))
}

// No live offset of our own, live or not. A fixed 10 s used to be set here, and on HLS it overrides the
// playlist's: its HOLD-BACK, or else three segments' worth, about 30 s for an IPTV panel's 10 s segments.
// Playing 10 s behind the edge keeps no more than 10 s buffered, whatever BufferPlan allows, so a provider
// that stopped publishing for 15 to 30 s stalled the picture for 5 to 19 s; with the playlist's own, it
// doesn't (#129, LiveStallTest). A raw TS stream never used the offset.
private fun Playable.Ready.mediaItem(): MediaItem = MediaItem.fromUri(url)

/** Every header the stream is fetched with: what an add-on asks for, and the User-Agent. */
private val Playable.Ready.headersSent: Map<String, String> get() = requestHeaders + ("User-Agent" to userAgent)

/** Whether [Playable.Ready.url] is fetched over the web, rather than from a file or a NAS. */
private val Playable.Ready.isWebAddress: Boolean
    get() = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
