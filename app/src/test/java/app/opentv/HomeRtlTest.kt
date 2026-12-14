/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.opentv.data.model.Movie
import app.opentv.data.repo.VodTitle
import app.opentv.ui.Cover
import app.opentv.ui.HomeContent
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home in Arabic (#803): mirrored, its rows start at the right. [HomeContentTest] has the rest of Home. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeRtlTest {

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val artwork = PlaceholderArtwork()

    private fun movie(id: Long) = Movie(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = "Film $id",
        categoryId = null,
        posterUrl = "https://example.com/$id.jpg",
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mp4",
        streamUrl = "",
    )

    /** Home with one row, Recently Added's eight films, "Film 1" first. */
    private fun setHome() = compose.setTvContent {
        HomeContent(
            continueWatching = emptyList(),
            favouriteShows = emptyList(),
            favouriteMovies = emptyList(),
            favouriteChannels = emptyList(),
            recentMovies = (1L..8L).map { Cover(VodTitle.OfMovie(movie(it))) },
            onResume = {},
            onOpenSeries = {},
            onOpenMovie = {},
            onPlayChannel = {},
            takeFocus = true,
        )
    }

    @Test
    @Config(qualifiers = ARABIC)
    fun `in Arabic, Home opens on the first card at the right, and cards moved past it fade out at the right edge`() {
        setHome()
        compose.onNodeWithText("Film 1").assertIsFocused()
        assertThat(compose.onNodeWithText("Film 1").getUnclippedBoundsInRoot().right).isGreaterThan(TV_WIDTH / 2)
        captureScreen("home_rtl")

        repeat(7) {
            compose.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
            compose.waitForIdle()
        }

        compose.onNodeWithText("Film 8").assertIsFocused()
        // The cards scrolled past the margin fade into the background towards the row's right end,
        // darker nearer the edge, rather than stopping there as a hard fragment of art.
        val card = compose.onNodeWithText("Film 8").getUnclippedBoundsInRoot()
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val dp = pixels.width / TV_WIDTH.value
        val y = ((card.top.value + card.bottom.value) / 2 * dp).toInt()
        fun fromRight(x: Int) = pixels[pixels.width - 1 - (x * dp).toInt(), y].luminance()
        assertThat(fromRight(22)).isLessThan(fromRight(40))
    }
}
