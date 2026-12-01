/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player

import android.content.Context
import android.util.Pair
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.MappingTrackSelector

/**
 * Leaves a video track above every decoder's listed size unselected, so no decoder ever starts on it, and
 * prefers sound the device plays itself to sound only FFmpeg can (#685).
 *
 * Not `setExceedRendererCapabilitiesIfNecessary(false)`, the obvious switch: that also refuses on
 * profile, level and frame rate, and streams that play today would stop. Waiting for `onTracksChanged`
 * is too late, because a decoder is already starting by then. A track left unselected raises no
 * error, so [PlayerController] says so itself.
 */
@OptIn(UnstableApi::class)
internal class SizeLimitedTrackSelector(context: Context, private val decoders: DecoderList) :
    DefaultTrackSelector(context) {

    override fun selectVideoTrack(
        mappedTrackInfo: MappingTrackSelector.MappedTrackInfo,
        rendererFormatSupports: Array<Array<IntArray>>,
        mixedMimeTypeSupports: IntArray,
        params: Parameters,
        selectedAudioLanguage: String?,
    ): Pair<ExoTrackSelection.Definition, Int>? {
        // A copy: the player reads the originals back to say which tracks this device supports.
        val limited = Array(rendererFormatSupports.size) { renderer ->
            val supports = rendererFormatSupports[renderer]
            val isVideo = renderer < mappedTrackInfo.rendererCount &&
                mappedTrackInfo.getRendererType(renderer) == C.TRACK_TYPE_VIDEO
            if (isVideo) refusingOversize(mappedTrackInfo, renderer, supports) else supports
        }
        return super.selectVideoTrack(mappedTrackInfo, limited, mixedMimeTypeSupports, params, selectedAudioLanguage)
    }

    /**
     * Within the language the usual rules pick, a track the device decodes or passes through itself wins
     * over one only FFmpeg can play, even one with more channels, to spare a weak box's processor. Language
     * still comes first: FFmpeg's sound in the viewer's language beats the device's in another.
     *
     * ExoPlayer gives each track to the renderer that handles it best, the device's first on a tie, so the
     * tracks on the audio renderers after the first are the ones only FFmpeg can play
     * ([SetteeRenderersFactory]).
     */
    override fun selectAudioTrack(
        mappedTrackInfo: MappingTrackSelector.MappedTrackInfo,
        rendererFormatSupports: Array<Array<IntArray>>,
        rendererMixedMimeTypeAdaptationSupports: IntArray,
        params: Parameters,
    ): Pair<ExoTrackSelection.Definition, Int>? {
        val anyDecoder = super.selectAudioTrack(
            mappedTrackInfo,
            rendererFormatSupports,
            rendererMixedMimeTypeAdaptationSupports,
            params,
        )
        val software = softwareSoundRenderers(mappedTrackInfo)
        if (anyDecoder == null || software.isEmpty()) return anyDecoder
        val device = super.selectAudioTrack(
            mappedTrackInfo,
            refusingAll(rendererFormatSupports, software),
            rendererMixedMimeTypeAdaptationSupports,
            params,
        )
        // Not a track nothing can play, which the usual rules fall back to when nothing else is left.
        val better = device?.takeIf {
            playable(mappedTrackInfo, rendererFormatSupports, it) && languageOf(it) == languageOf(anyDecoder)
        }
        return better ?: anyDecoder
    }

    private fun softwareSoundRenderers(info: MappingTrackSelector.MappedTrackInfo): Set<Int> =
        (0 until info.rendererCount).filter { info.getRendererType(it) == C.TRACK_TYPE_AUDIO }.drop(1).toSet()

    /** A copy of [supports] in which the [renderers] given support nothing. */
    private fun refusingAll(supports: Array<Array<IntArray>>, renderers: Set<Int>) = Array(supports.size) { renderer ->
        val groups = supports[renderer]
        if (renderer in renderers) Array(groups.size) { IntArray(groups[it].size) { UNSUPPORTED } } else groups
    }

    private fun playable(
        info: MappingTrackSelector.MappedTrackInfo,
        supports: Array<Array<IntArray>>,
        selection: Pair<ExoTrackSelection.Definition, Int>,
    ): Boolean {
        val renderer = selection.second
        val definition = selection.first
        val group = info.getTrackGroups(renderer).indexOf(definition.group)
        return definition.tracks.all { track ->
            RendererCapabilities.getFormatSupport(supports[renderer][group][track]) == C.FORMAT_HANDLED
        }
    }

    private fun languageOf(selection: Pair<ExoTrackSelection.Definition, Int>): String? {
        val definition = selection.first
        return definition.group.getFormat(definition.tracks.first()).language?.let(Util::normalizeLanguageCode)
    }

    private fun refusingOversize(
        info: MappingTrackSelector.MappedTrackInfo,
        renderer: Int,
        supports: Array<IntArray>,
    ): Array<IntArray> = Array(supports.size) { group ->
        val trackGroup = info.getTrackGroups(renderer)[group]
        IntArray(supports[group].size) { track ->
            if (decoders.refuses(trackGroup.getFormat(track))) {
                UNSUPPORTED
            } else {
                supports[group][track]
            }
        }
    }

    private companion object {
        val UNSUPPORTED = RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
    }
}
