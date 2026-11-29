/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * The full-screen players' renderers: the device's own, then FFmpeg's audio decoder for sound none of
 * them can play or pass through (#685), mixed down to stereo by [Downmix].
 *
 * FFmpeg goes last, never `EXTENSION_RENDERER_MODE_PREFER`: ExoPlayer gives each track to the first
 * renderer that handles it best, so AC-3 still passes through to a TV that takes it, and a box with its
 * own Dolby decoder still uses it. Not `EXTENSION_RENDERER_MODE_ON` either, which would add FFmpeg on the
 * shared sink, without the downmix. The muted Live Preview never gets this factory.
 */
@OptIn(UnstableApi::class)
internal class SetteeRenderersFactory(context: Context) : DefaultRenderersFactory(context) {

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        super.buildAudioRenderers(
            context,
            extensionRendererMode,
            mediaCodecSelector,
            enableDecoderFallback,
            audioSink,
            eventHandler,
            eventListener,
            out,
        )
        out += FfmpegAudioRenderer(eventHandler, eventListener, downmixingSink(context))
    }

    // Its own sink, so the downmix only ever touches what FFmpeg decoded. FFmpeg gives it 16-bit PCM, the
    // only encoding the mixer takes, because float output is left off.
    private fun downmixingSink(context: Context): AudioSink {
        val mixer = ChannelMixingAudioProcessor()
        for (channels in 1..Downmix.MAX_CHANNELS) mixer.putChannelMixingMatrix(Downmix.forChannels(channels))
        return DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(mixer)).build()
    }
}
