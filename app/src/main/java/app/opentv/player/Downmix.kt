/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player

import androidx.annotation.OptIn
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi

/**
 * How sound FFmpeg decodes is mixed for a stereo screen (#685). Media3 1.5.0's
 * `ChannelMixingMatrix.create(6, 2)` throws, and Fire OS's own mixing of what reaches it isn't relied on,
 * so the coefficients are Settee's: fronts and centre at [CENTRE] so dialogue stays clear, surrounds at
 * [SURROUND], the bass channel dropped, each side scaled so every channel at full scale can't clip.
 * Tuned by ear on the Stick: change the weights here.
 */
@OptIn(UnstableApi::class)
internal object Downmix {

    const val CENTRE = 1f
    const val SURROUND = 0.5f

    /** The most channels FFmpeg decodes to (TrueHD's 7.1); the mixer needs a matrix for every count up to it. */
    const val MAX_CHANNELS = 8

    /**
     * The mix for sound with [channels] channels, in FFmpeg's (and Android's) order. Mono and stereo are
     * left as they are; 5.0, 5.1, 6.1 and 7.1 follow their layouts. Any other count (3 and 4 have more than
     * one common layout, so which channel is the centre can't be known) folds its extra channels evenly into
     * both sides rather than fail, because the mixer throws on a count it has no matrix for.
     */
    fun forChannels(channels: Int): ChannelMixingMatrix {
        val layout = SURROUND_LAYOUTS[channels]
        return when {
            channels <= 2 -> identity(channels)
            layout != null -> normalised(channels, layout.map { it.weights })
            else -> evenFold(channels)
        }
    }

    private fun identity(channels: Int): ChannelMixingMatrix {
        val coefficients = FloatArray(channels * channels)
        for (channel in 0 until channels) coefficients[channel * channels + channel] = 1f
        return ChannelMixingMatrix(channels, channels, coefficients)
    }

    /** A surround channel and its weight on the left and on the right. */
    private enum class Speaker(val weights: Pair<Float, Float>) {
        FrontLeft(1f to 0f),
        FrontRight(0f to 1f),
        Centre(CENTRE to CENTRE),
        Bass(0f to 0f),
        BackCentre(SURROUND to SURROUND),
        SurroundLeft(SURROUND to 0f),
        SurroundRight(0f to SURROUND),
    }

    private val FRONTS = listOf(Speaker.FrontLeft, Speaker.FrontRight, Speaker.Centre)
    private val SURROUNDS = listOf(Speaker.SurroundLeft, Speaker.SurroundRight)

    /** Each layout by its channel count: 5.0, 5.1, 6.1 (DTS-ES) and 7.1. */
    private val SURROUND_LAYOUTS: Map<Int, List<Speaker>> =
        listOf(
            FRONTS + SURROUNDS,
            FRONTS + Speaker.Bass + SURROUNDS,
            FRONTS + Speaker.Bass + Speaker.BackCentre + SURROUNDS,
            FRONTS + Speaker.Bass + SURROUNDS + SURROUNDS,
        ).associateBy { it.size }

    private fun evenFold(channels: Int): ChannelMixingMatrix {
        val weights = List(channels) { channel ->
            when (channel) {
                0 -> 1f to 0f
                1 -> 0f to 1f
                else -> SURROUND to SURROUND
            }
        }
        return normalised(channels, weights)
    }

    private fun normalised(channels: Int, weights: List<Pair<Float, Float>>): ChannelMixingMatrix {
        val left = weights.sumOf { it.first.toDouble() }.toFloat()
        val right = weights.sumOf { it.second.toDouble() }.toFloat()
        val coefficients = FloatArray(channels * 2)
        weights.forEachIndexed { channel, (l, r) ->
            coefficients[channel * 2] = l / left
            coefficients[channel * 2 + 1] = r / right
        }
        return ChannelMixingMatrix(channels, 2, coefficients)
    }
}
