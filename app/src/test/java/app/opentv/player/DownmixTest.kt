/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player

import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Surround sound only FFmpeg can decode is mixed down to stereo by Settee's own coefficients (#685):
 * dialogue kept clear, the bass channel dropped, and nothing louder than full scale.
 */
@UnstableApi
class DownmixTest {

    @Test
    fun `5_1 keeps the fronts and centre at full weight, the surrounds at half, and drops the bass`() {
        // FL FR FC LFE BL BR, each side summing to 1 + 1 + 0.5 = 2.5 before scaling to full scale.
        val mix = Downmix.forChannels(6)

        assertThat(mix.outputChannelCount).isEqualTo(2)
        assertThat(rowsOf(mix)).isEqualTo(
            listOf(
                listOf(0.4f, 0f),
                listOf(0f, 0.4f),
                listOf(0.4f, 0.4f),
                listOf(0f, 0f),
                listOf(0.2f, 0f),
                listOf(0f, 0.2f),
            ),
        )
    }

    @Test
    fun `7_1 does the same with both pairs of surrounds`() {
        // FL FR FC LFE BL BR SL SR, each side summing to 1 + 1 + 0.5 + 0.5 = 3.
        val mix = Downmix.forChannels(8)

        val third = 1f / 3
        val sixth = 1f / 6
        assertThat(mix.outputChannelCount).isEqualTo(2)
        assertThat(rowsOf(mix)).isEqualTo(
            listOf(
                listOf(third, 0f),
                listOf(0f, third),
                listOf(third, third),
                listOf(0f, 0f),
                listOf(sixth, 0f),
                listOf(0f, sixth),
                listOf(sixth, 0f),
                listOf(0f, sixth),
            ),
        )
    }

    @Test
    fun `5_0 keeps its centre at full weight, as 5_1 does`() {
        // FL FR FC SL SR: 5.1 without the bass channel, common in AC-3 and DTS.
        val mix = Downmix.forChannels(5)

        assertThat(rowsOf(mix)).isEqualTo(
            listOf(
                listOf(0.4f, 0f),
                listOf(0f, 0.4f),
                listOf(0.4f, 0.4f),
                listOf(0.2f, 0f),
                listOf(0f, 0.2f),
            ),
        )
    }

    @Test
    fun `6_1 drops the bass and puts the back centre on both sides`() {
        // FL FR FC LFE BC SL SR (DTS-ES), each side summing to 1 + 1 + 0.5 + 0.5 = 3.
        val mix = Downmix.forChannels(7)

        val third = 1f / 3
        val sixth = 1f / 6
        assertThat(rowsOf(mix)).isEqualTo(
            listOf(
                listOf(third, 0f),
                listOf(0f, third),
                listOf(third, third),
                listOf(0f, 0f),
                listOf(sixth, sixth),
                listOf(sixth, 0f),
                listOf(0f, sixth),
            ),
        )
    }

    @Test
    fun `stereo and mono pass through untouched`() {
        assertThat(Downmix.forChannels(2).isIdentity).isTrue()
        assertThat(Downmix.forChannels(1).isIdentity).isTrue()
    }

    @Test
    fun `every channel count FFmpeg can produce gets a mix that can't clip`() {
        for (channels in 1..Downmix.MAX_CHANNELS) {
            val mix = Downmix.forChannels(channels)
            assertThat(mix.inputChannelCount).isEqualTo(channels)
            for (output in 0 until mix.outputChannelCount) {
                val gain = (0 until channels).sumOf { mix.getMixingCoefficient(it, output).toDouble() }
                assertThat(gain).isAtMost(1.0 + TOLERANCE)
            }
        }
    }

    private fun rowsOf(mix: ChannelMixingMatrix) = (0 until mix.inputChannelCount).map { input ->
        (0 until mix.outputChannelCount).map { output -> mix.getMixingCoefficient(input, output) }
    }

    private companion object {
        const val TOLERANCE = 1e-6
    }
}
