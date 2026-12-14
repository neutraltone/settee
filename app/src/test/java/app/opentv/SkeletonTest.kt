/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.SKELETON_BUTTONS
import app.opentv.ui.design.SKELETON_CARD
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.SetteeSpace
import app.opentv.ui.design.SkeletonButton
import app.opentv.ui.design.SkeletonButtons
import app.opentv.ui.design.SkeletonCards
import app.opentv.ui.design.SkeletonGrid
import app.opentv.ui.design.SkeletonGuide
import app.opentv.ui.design.SkeletonShelf
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settee's skeleton, the waiting pattern for row and grid screens (#581): a row's real title over
 * blank cards, pulsing slowly as one, from the first frame.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkeletonTest {

    @get:Rule
    val compose = createComposeRule(effectContext = AnimationsOff)

    @Test
    fun `it keeps pulsing with the system's animations turned off`() {
        compose.mainClock.autoAdvance = false
        compose.setTvContent {
            ScreenFrame {
                Box(Modifier.fillMaxWidth().testTag("skeleton")) { SkeletonShelf("Recently Added") }
            }
        }
        val frames = (1..12).map {
            compose.mainClock.advanceTimeBy(250)
            val image = compose.onNodeWithTag("skeleton").captureToImage()
            IntArray(image.width * image.height).also { image.readPixels(it) }.contentHashCode()
        }

        assertThat(frames.distinct().size).isGreaterThan(1)
    }

    @Test
    fun `measured with no limit, as inside something that scrolls, each skeleton still draws`() {
        compose.mainClock.autoAdvance = false
        compose.setTvContent {
            ScreenFrame {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        SkeletonShelf("Row")
                        Box(Modifier.width(800.dp)) { SkeletonGrid() }
                        SkeletonGuide(header = 32.dp, rowHeight = 56.dp, channelColumn = 220.dp, halfHour = 120.dp)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)

        assertThat(compose.onAllNodesWithTag(SKELETON_CARD).fetchSemanticsNodes()).isNotEmpty()
    }

    @Test
    fun `covers fill the screen's width, and no more`() {
        assertFillsTheWidth(SkeletonCards.Covers)
    }

    @Test
    fun `Continue Watching's cards fill the screen's width, and no more`() {
        assertFillsTheWidth(SkeletonCards.ContinueWatching(largeFirst = true))
    }

    @Test
    fun `button pills are the size of the buttons they hold the place of`() {
        compose.mainClock.autoAdvance = false
        compose.setTvContent {
            ScreenFrame {
                Column {
                    SkeletonButtons(
                        listOf(
                            SkeletonButton("Play", Icons.Filled.PlayArrow),
                            SkeletonButton("Favourite", Icons.Filled.Star),
                        ),
                    )
                    Row(
                        Modifier.testTag("buttons"),
                        horizontalArrangement = Arrangement.spacedBy(SetteeSpace.CardGap),
                    ) {
                        PillButton("Play", onClick = {}, icon = Icons.Filled.PlayArrow)
                        PillButton("Favourite", onClick = {}, icon = Icons.Filled.Star)
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)

        val pills = compose.onNodeWithTag(SKELETON_BUTTONS).fetchSemanticsNode().size
        assertThat(pills).isEqualTo(compose.onNodeWithTag("buttons").fetchSemanticsNode().size)
    }

    @Test
    fun `in a row too narrow for their labels, button pills shrink as the buttons do and stay inside it`() {
        compose.mainClock.autoAdvance = false
        val labels = listOf("A rather long first label", "Another long label", "And a third long one")
        compose.setTvContent {
            ScreenFrame {
                Box(Modifier.width(NARROW_ROW)) {
                    SkeletonButtons(labels.map { SkeletonButton(it, Icons.Filled.Star) })
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)

        val width = compose.onNodeWithTag(SKELETON_BUTTONS).fetchSemanticsNode().size.width
        assertThat(width).isAtMost(with(compose.density) { NARROW_ROW.roundToPx() })
    }

    private fun assertFillsTheWidth(cards: SkeletonCards) {
        compose.mainClock.autoAdvance = false
        compose.setTvContent { ScreenFrame { SkeletonShelf("Row", cards = cards) } }
        compose.mainClock.advanceTimeBy(100)
        val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.right
        val cards = compose.onAllNodesWithTag(SKELETON_CARD).fetchSemanticsNodes()
        val rights = cards.map { it.positionInRoot.x + it.size.width }

        // The last card reaches the screen's edge; the one before it doesn't, or the last is wasted.
        assertThat(rights.last()).isAtLeast(width)
        assertThat(rights[rights.size - 2]).isLessThan(width)
    }

    private companion object {
        val NARROW_ROW = 400.dp
    }
}
