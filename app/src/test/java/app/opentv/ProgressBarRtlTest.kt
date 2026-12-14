/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.opentv.ui.design.ProgressBar
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A working progress bar's heartbeat runs back from the fill's leading edge in right-to-left too (#681). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProgressBarRtlTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** How bright the bar is [fraction] of the way across its width from the left, as seen on screen. */
    private fun brightnessAt(fraction: Float): Float {
        val pixels = compose.onNodeWithTag("bar").captureToImage().toPixelMap()
        val pixel = pixels[(pixels.width * fraction).toInt(), pixels.height / 2]
        return pixel.red + pixel.green + pixel.blue
    }

    private fun showHalfwayAndBeat(direction: LayoutDirection) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.width(800.dp).testTag("bar")) {
                    ProgressBar(progress = 0.5f, working = true)
                }
            }
        }
        // Just after the beat starts, while the band is near the fill's leading edge.
        compose.mainClock.advanceTimeBy(BEAT_STARTED_MILLIS)
    }

    @Test
    fun `in left-to-right the beat starts at the fill's leading edge, its right end`() {
        showHalfwayAndBeat(LayoutDirection.Ltr)

        assertThat(brightnessAt(0.47f)).isGreaterThan(brightnessAt(0.03f))
    }

    @Test
    fun `in right-to-left the beat starts at the fill's leading edge, its left end`() {
        showHalfwayAndBeat(LayoutDirection.Rtl)

        assertThat(brightnessAt(0.53f)).isGreaterThan(brightnessAt(0.97f))
    }

    private companion object {
        const val BEAT_STARTED_MILLIS = 50L
    }
}
