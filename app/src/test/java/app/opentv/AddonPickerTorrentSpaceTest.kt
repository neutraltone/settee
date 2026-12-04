/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.opentv.data.model.StreamLink
import app.opentv.data.model.StremioStream
import app.opentv.data.repo.RankedStream
import app.opentv.player.torrent.TorrentEngineConfig
import app.opentv.player.torrent.TorrentSpace
import app.opentv.ui.vod.AddonSearch
import app.opentv.ui.vod.AddonStreamPicker
import app.opentv.ui.vod.rememberAddonPickerState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Which of a title's torrents the picker greys on a box short of free space, and what it says (#698). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class)
class AddonPickerTorrentSpaceTest {
    @get:Rule
    val compose = createComposeRule()

    private var picked: RankedStream? = null

    private fun torrent(hash: String, title: String, sizeBytes: Long?) = RankedStream(
        StremioStream(StreamLink.Torrent(hash, 1), title, "Torrents add-on"),
        qualityRank = 300,
        qualityLabel = "FHD",
        sizeBytes = sizeBytes,
        playable = true,
        sharers = 45,
    )

    private val bigTorrent = torrent("def456", "The Quiet Road 2160p REMUX", 40L shl 30)
    private val torrent = torrent("abc123", "The Quiet Road 1080p WEB", 2L shl 30)

    private fun showPicker(offered: List<RankedStream>, room: Long, torrentsOn: Boolean = true) {
        val space = TorrentSpace(room, TorrentEngineConfig())
        val found = flowOf(AddonSearch.Results(offered, finished = true, torrentsOn = torrentsOn, torrentSpace = space))
        compose.setTvContent {
            val state = rememberAddonPickerState(Unit)
            LaunchedEffect(Unit) { state.ask { found } }
            AddonStreamPicker(state, find = { found }) { picked = it }
        }
        settle()
    }

    // The picker places its highlight a moment after its window appears.
    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
    }

    @Test
    fun `torrents there's too little space for are greyed and passed over, with a line saying the space they need`() {
        val small = torrent("aaa111", "The Quiet Road 480p", 200L shl 20)
        val unknownSize = torrent("789abc", "The Quiet Road 720p", null)
        showPicker(listOf(bigTorrent, small, unknownSize), room = 300L shl 20)

        val big = compose.onNode(hasText("The Quiet Road 2160p REMUX") and hasClickAction())
        big.assertIsNotEnabled()
        // One that fits stays, and so does one whose size nobody said. The Highlight starts on the first of them.
        compose.onNode(hasText("The Quiet Road 480p") and hasClickAction()).assertIsEnabled()
        compose.onNode(hasText("The Quiet Road 720p") and hasClickAction()).assertIsEnabled()
        compose.onNodeWithText(NEEDS_SPACE).assertIsDisplayed()
        val inPicker = isFocused() and hasAnyAncestor(isDialog())
        compose.onNode(hasText("The Quiet Road 480p") and inPicker).assertExists()
        captureScreen("movie_detail_addon_picker_torrents_some_greyed")

        compose.onNode(inPicker).performKeyInput { pressKey(Key.DirectionUp) }
        settle()
        compose.onNode(hasText("The Quiet Road 480p") and inPicker).assertExists()
        big.performClick()
        settle()
        assertThat(picked).isNull()
    }

    @Test
    fun `when there's too little space for any of the torrents, they're all greyed`() {
        showPicker(listOf(bigTorrent, torrent.copy(sizeBytes = 8L shl 30)), room = 0)

        compose.onNode(hasText("The Quiet Road 2160p REMUX") and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText("The Quiet Road 1080p WEB") and hasClickAction()).assertIsNotEnabled()
        compose.onNodeWithText(NEEDS_SPACE).assertIsDisplayed()
        captureScreen("movie_detail_addon_picker_torrents_all_greyed")
    }

    @Test
    fun `with room for the window, no torrent is greyed, however big`() {
        showPicker(listOf(bigTorrent, torrent), room = 448L shl 20)

        compose.onNode(hasText("The Quiet Road 2160p REMUX") and hasClickAction()).assertIsEnabled()
        compose.onNode(hasText("The Quiet Road 1080p WEB") and hasClickAction()).assertIsEnabled()
        compose.onNodeWithText(NEEDS_SPACE).assertDoesNotExist()
        captureScreen("movie_detail_addon_picker_torrents_none_greyed")
    }

    @Test
    fun `while Torrents is off, only the line about turning it on shows`() {
        showPicker(listOf(bigTorrent), room = 0, torrentsOn = false)

        compose.onNodeWithText("Torrents are off", substring = true).assertIsDisplayed()
        compose.onNodeWithText(NEEDS_SPACE).assertDoesNotExist()
    }

    private companion object {
        const val NEEDS_SPACE = "This device needs 1.0 GB free to play the greyed torrents."
    }
}
