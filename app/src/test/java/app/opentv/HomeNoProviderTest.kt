/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.opentv.data.repo.HomeArrangement
import app.opentv.data.repo.HomeRowKind
import app.opentv.data.repo.MediaKey
import app.opentv.ui.HomeContent
import app.opentv.ui.ResumeItem
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home after the last provider has gone (#482): it says so and offers to add one, as Live does. */
// Plain Application: OpenTvApp schedules WorkManager on start, which lone composables don't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class HomeNoProviderTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val artwork = PlaceholderArtwork()

    /** What a test's Home asked for, in order: the side menu to take the highlight, or Add a provider. */
    private val events = mutableListOf<String>()

    private val resume = listOf(
        ResumeItem(
            MediaKey.Movie(9),
            "Collateral",
            posterUrl = "https://example.com/9.jpg",
            progress = 0.4f,
            titleKey = "movie:1:9",
        ),
    )

    private fun setHome(
        hasProvider: Boolean,
        takeFocus: Boolean = true,
        continueWatching: List<ResumeItem> = emptyList(),
        arrangement: HomeArrangement = HomeArrangement.USUAL,
    ) = compose.setTvContent {
        HomeContent(
            continueWatching = continueWatching,
            favouriteShows = emptyList(),
            favouriteMovies = emptyList(),
            favouriteChannels = emptyList(),
            onResume = {},
            onOpenSeries = {},
            onOpenMovie = {},
            onPlayChannel = {},
            takeFocus = takeFocus,
            onNothingToShow = { events += "side menu" },
            arrangement = arrangement,
            onAddProvider = { events += "add provider" }.takeUnless { hasProvider },
        )
    }

    @Test
    fun `with no provider and nothing to show, Home offers to add one, with the highlight on it`() {
        setHome(hasProvider = false)

        compose.onNodeWithText("No channels yet").assertExists()
        compose.onNodeWithText(
            "Your provider's channels will show up here. Add your provider to get started.",
        ).assertExists()
        compose.onNodeWithText("What you watch and favourite will show up here.").assertDoesNotExist()
        compose.onNodeWithText("Add a provider").assertIsFocused()
        captureScreen("home_no_provider")

        compose.onNodeWithText("Add a provider").performKeyInput { pressKey(Key.DirectionCenter) }

        // The button kept the highlight rather than Home handing it to the side menu.
        assertThat(events).containsExactly("add provider")
    }

    @Test
    fun `with no provider, Home picked in the side menu leaves the highlight there`() {
        setHome(hasProvider = false, takeFocus = false)

        compose.onNodeWithText("Add a provider").assertIsNotFocused()
        assertThat(events).isEmpty()
    }

    @Test
    fun `with a provider and nothing to show, Home keeps its hint and hands the highlight to the side menu`() {
        setHome(hasProvider = true)

        compose.onNodeWithText("What you watch and favourite will show up here.").assertExists()
        compose.onNodeWithText("Add a provider").assertDoesNotExist()
        assertThat(events).containsExactly("side menu")
    }

    @Test
    fun `with a provider and its full rows hidden, Home says so and hands the highlight to the side menu`() {
        setHome(
            hasProvider = true,
            continueWatching = resume,
            arrangement = HomeArrangement.USUAL.withShown(HomeRowKind.CONTINUE_WATCHING, false),
        )

        compose.onNodeWithText(
            "You've hidden Home's rows. Turn them back on in Settings → Display → Home rows.",
        ).assertExists()
        compose.onNodeWithText("Add a provider").assertDoesNotExist()
        assertThat(events).containsExactly("side menu")
    }

    @Test
    fun `with no provider but rows to show, Home shows its rows`() {
        setHome(hasProvider = false, continueWatching = resume)

        compose.onNodeWithText("Add a provider").assertDoesNotExist()
        compose.onNodeWithText("Collateral").assertIsFocused()
        assertThat(events).isEmpty()
    }
}
