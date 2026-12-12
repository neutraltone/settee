/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.opentv.ui.MainShell
import app.opentv.ui.Tab
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.visibleTabs
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The rail in Arabic (#803): on the right, sliding open from the screen's right edge. [MainShellTest]
 * has the rest of the rail, and its keys in Arabic.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class MainShellRtlTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** The rail with Home open beside one title, which takes the Highlight, in a content area tagged "content". */
    private fun setPlainShell() = compose.setTvContent {
        MainShell(
            tabs = visibleTabs(liveEnabled = true, moviesEnabled = true, seriesEnabled = true),
            current = Tab.HOME,
            onSelect = {},
            onOpenSearch = {},
            onOpenSettings = {},
            onOpenProfiles = {},
            activeProfileName = "Sam",
            onExit = {},
            modifier = Modifier.fillMaxSize(),
        ) { _, takeFocus, _ ->
            val title = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                withFrameNanos {}
                if (takeFocus) title.requestFocus()
            }
            Box(Modifier.fillMaxSize().testTag("content")) {
                BasicText("Title", Modifier.focusRequester(title).clickable {})
            }
        }
    }

    private fun railItem(name: String) = compose.onNode(hasContentDescription(name) or hasText(name))

    @Test
    @Config(qualifiers = ARABIC)
    fun `in Arabic, the rail slides open from the right edge and pushes the tab to the left`() {
        setPlainShell()
        compose.onNodeWithText("Title").assertIsFocused()
        compose.mainClock.autoAdvance = false

        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        repeat(MID_SLIDE_FRAMES) { compose.mainClock.advanceTimeByFrame() }

        // Partway open, the tab has moved left of where it sat beside the closed rail.
        val content = compose.onNodeWithTag("content").getUnclippedBoundsInRoot()
        assertThat(content.right).isLessThan(TV_WIDTH - 104.dp)
        assertThat(content.right).isGreaterThan(TV_WIDTH - 236.dp)
        // The rail's panel shows at the screen's right edge, and hasn't reached its far side yet.
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val dp = pixels.width / TV_WIDTH.value
        assertThat(pixels[(950 * dp).toInt(), (400 * dp).toInt()]).isEqualTo(SetteeColors.Surface)
        assertThat(pixels[(728 * dp).toInt(), (400 * dp).toInt()]).isEqualTo(SetteeColors.Background)

        repeat(SETTLE_FRAMES) { compose.mainClock.advanceTimeByFrame() }
        railItem(compose.activity.getString(Tab.HOME.labelRes)).assertIsFocused()
        compose.onNodeWithTag("content").assertLeftPositionInRootIsEqualTo(0.dp)
        assertThat(compose.onNodeWithTag("content").getUnclippedBoundsInRoot().right).isEqualTo(TV_WIDTH - 236.dp)
    }

    private companion object {
        /** A few frames into the rail's slide, partway open. */
        const val MID_SLIDE_FRAMES = 4

        /** About a second of frames: longer than any slide. */
        const val SETTLE_FRAMES = 60
    }
}
