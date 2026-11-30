/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.test.utils.ExoPlayerTestRunner
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.repo.MediaKey
import app.opentv.player.PlayerController
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Sound no decoder on the device can play (AC-3, E-AC-3, DTS, TrueHD) is decoded by FFmpeg and mixed down
 * to stereo, so it plays on a stereo-only screen (#685). Robolectric can't load FFmpeg's native library, so
 * this checks where the renderer sits, not what it decodes.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SoftwareSoundTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val players = TestPlayers(context)
    private val surface = Surface(SurfaceTexture(0))

    @After
    fun close() {
        players.close()
        surface.release()
    }

    private fun sound(mimeType: String, channels: Int, language: String) = Format.Builder()
        .setId("$mimeType-$language")
        .setSampleMimeType(mimeType)
        .setChannelCount(channels)
        .setSampleRate(48_000)
        .setLanguage(language)
        .build()

    private fun selectedSound(controller: PlayerController): Format? = controller.tracks.value.groups
        .filter { it.type == C.TRACK_TYPE_AUDIO }
        .flatMap { group -> (0 until group.length).filter(group::isTrackSelected).map(group::getTrackFormat) }
        .singleOrNull()

    private fun audioRenderersOf(controller: PlayerController) = with(controller.player) {
        (0 until rendererCount).filter { getRendererType(it) == C.TRACK_TYPE_AUDIO }.map { getRenderer(it) }
    }

    @Test
    fun `a full-screen player tries the device's own decoders first and FFmpeg after them`() {
        val audio = audioRenderersOf(players.realDecoderController(surface = surface))

        assertThat(audio.map { it.javaClass }).containsExactly(
            MediaCodecAudioRenderer::class.java,
            FfmpegAudioRenderer::class.java,
        ).inOrder()
    }

    @Test
    fun `of two in one language, the sound the device plays itself beats surround only FFmpeg can play`() {
        players.deviceSound = setOf(MimeTypes.AUDIO_AAC)
        players.formats =
            listOf(
                ExoPlayerTestRunner.VIDEO_FORMAT,
                sound(MimeTypes.AUDIO_AAC, 2, "en"),
                sound(MimeTypes.AUDIO_AC3, 6, "en"),
            )
        val controller = players.controller()

        players.play(controller)

        assertThat(selectedSound(controller)?.sampleMimeType).isEqualTo(MimeTypes.AUDIO_AAC)
    }

    @Test
    fun `language comes first, so FFmpeg's sound in the viewer's language beats the device's in another`() {
        // Robolectric's device language is English.
        players.deviceSound = setOf(MimeTypes.AUDIO_AAC)
        players.formats =
            listOf(
                ExoPlayerTestRunner.VIDEO_FORMAT,
                sound(MimeTypes.AUDIO_AAC, 2, "fr"),
                sound(MimeTypes.AUDIO_AC3, 6, "en"),
            )
        val controller = players.controller()

        players.play(controller)

        assertThat(selectedSound(controller)?.language).isEqualTo("en")
    }

    @Test
    fun `sound only FFmpeg can play counts as playable, so there's no notice and no other Version`() {
        players.deviceSound = setOf(MimeTypes.AUDIO_AAC)
        players.formats = listOf(ExoPlayerTestRunner.VIDEO_FORMAT, sound(MimeTypes.AUDIO_AC3, 6, "en"))
        val controller = players.controller()
        val notices = mutableListOf<String>()
        players.scope.launch { controller.notice.filterNotNull().collect { notices += it } }

        controller.play(
            PlayerController.Request(
                MediaKey.Movie(1),
                lower = listOf(PlayerController.Quality(MediaKey.Movie(2), "720p")),
                stepsForSound = true,
            ),
            debounce = false,
        )
        players.untilReady(controller.player)
        players.advance(1_000)

        assertThat(players.played).hasSize(1)
        assertThat(controller.steppedDownTo.value).isNull()
        assertThat(notices).isEmpty()
    }

    @Test
    fun `a muted preview never decodes sound in software`() {
        val audio = audioRenderersOf(players.realDecoderController(preview = true, surface = surface))

        assertThat(audio.none { it is FfmpegAudioRenderer }).isTrue()
    }
}
