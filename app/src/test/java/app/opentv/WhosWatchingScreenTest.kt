/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.opentv.core.JourneyTimer
import app.opentv.core.JourneyTimer.Journey
import app.opentv.core.ThreadSamples
import app.opentv.data.model.Profile
import app.opentv.ui.WhosWatchingScreen
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Plain Application: OpenTvApp schedules WorkManager on start, which lone composables don't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class WhosWatchingScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val profiles = listOf(
        Profile(id = 1, name = "Tony"),
        Profile(id = 2, name = "Sam"),
        Profile(id = 3, name = "Kids"),
    )

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val chosen = mutableListOf<Long>()

    // Kids has played nothing yet, so their card shows the letter alone.
    private val stills = mapOf(1L to "https://example.com/tony.jpg", 2L to "https://example.com/sam.jpg")

    private var clock = 0L
    private val slow = mutableListOf<JourneyTimer.SlowJourney>()

    // Started as the process starts, as the app does.
    private val journeys = JourneyTimer(now = { clock }, slow = { slow += it }).apply { start(Journey.COLD_START) }

    private fun setScreen(lastActive: Long) = compose.setTvContent {
        WhosWatchingScreen(
            profiles = profiles,
            lastActiveId = lastActive,
            stills = stills,
            coldStart = journeys.SampledJourney(Journey.COLD_START, ThreadSamples(on = { false })),
            onChoose = { chosen += it },
        )
    }

    @Test
    fun `the highlight starts on whoever was watching last`() {
        setScreen(lastActive = 2)

        compose.onNodeWithContentDescription("Sam").assertIsFocused()
        compose.waitForIdle()
        assertThat(artwork.hasLoaded).isTrue()
        captureScreen("whos_watching_initial")
    }

    @Test
    fun `right then OK on the remote chooses the next Profile along`() {
        setScreen(lastActive = 2)

        compose.onRoot().performKeyInput {
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionCenter)
        }

        compose.onNodeWithContentDescription("Kids").assertIsFocused()
        assertThat(chosen).containsExactly(3L)
    }

    @Test
    fun `a launch that asks who's watching doesn't time a cold start, so choosing slowly isn't a slow start`() {
        setScreen(lastActive = 2)
        assertThat(journeys.running(Journey.COLD_START)).isFalse()

        clock += 30_000
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }

        assertThat(chosen).containsExactly(2L)
        assertThat(journeys.running(Journey.COLD_START)).isFalse()
        // What Home does when its first row has drawn.
        journeys.end(Journey.COLD_START)
        assertThat(slow).isEmpty()
    }

    @Test
    fun `a name starting with an emoji shows the whole emoji as its initial`() {
        compose.setTvContent {
            WhosWatchingScreen(
                profiles = listOf(Profile(id = 1, name = "\uD83D\uDC4D\uD83C\uDFFDBo"), Profile(id = 2, name = "Sam")),
                lastActiveId = 1,
                stills = emptyMap(),
                onChoose = {},
            )
        }

        compose.onNodeWithText("\uD83D\uDC4D\uD83C\uDFFD").assertExists()
        captureScreen("whos_watching_emoji_initial")
    }
}
