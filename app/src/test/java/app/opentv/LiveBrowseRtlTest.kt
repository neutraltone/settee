/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.model.Category
import app.opentv.data.model.Channel
import app.opentv.data.model.EpgFeed
import app.opentv.data.model.Programme
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.StreamKind
import app.opentv.ui.ChannelsViewModel
import app.opentv.ui.MainShell
import app.opentv.ui.Tab
import app.opentv.ui.channels.LiveScreen
import app.opentv.ui.visibleTabs
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Live TV in Arabic (#802): the screen mirrors, so the sidebar and rail are to the right and Left
 * and Right go the way they look. [LiveBrowseTest] has the rest of Live TV on the remote; the guide's
 * strip in right-to-left is in [GuideScrollingTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveBrowseRtlTest {

    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val artwork = PlaceholderArtwork()

    private val app: Application = ApplicationProvider.getApplicationContext()

    // Midday, so the programme on now runs from an hour before it to an hour after.
    private val now = java.util.Calendar.getInstance().apply {
        clear()
        set(2026, java.util.Calendar.JUNE, 15, 12, 0)
    }.timeInMillis

    @get:Rule
    val testGraph = TestGraph(compose, clock = { now })

    private val graph = testGraph.graph
    private val viewModel by lazy { testGraph.viewModel { ChannelsViewModel(app, graph) } }

    private var tab by mutableStateOf(Tab.HOME)

    /** Three channels in News, each with a programme on now. */
    private fun library() = runBlocking {
        val db = graph.database
        db.sources().insert(Source(id = 1, name = "Provider A", kind = SourceKind.XTREAM, url = "https://example.com"))
        db.categories().upsertAll(listOf(Category("10", 1, "News", StreamKind.LIVE, sortIndex = 0)))
        db.channels().replaceCatalogue(
            1,
            listOf("One", "Two", "Three").mapIndexed { i, name ->
                val id = i + 1L
                Channel(
                    id = id,
                    sourceId = 1,
                    streamId = "$id",
                    name = "Channel $name",
                    categoryId = "10",
                    logoUrl = null,
                    epgChannelId = "epg$id",
                    number = id.toInt(),
                    streamUrl = "https://example.com/$id.ts",
                )
            },
            syncStamp = 1,
        )
        graph.catalogRepository.renormalizeAll()
        val feed = db.epgFeeds().insert(EpgFeed(name = "Feed"))
        db.programmes().insertOrReplace(
            (1L..3L).map { id ->
                Programme(
                    feedId = feed,
                    epgChannelId = "epg$id",
                    startUtcMillis = now - HOUR,
                    endUtcMillis = now + HOUR,
                    title = "Now on $id",
                )
            },
        )
    }

    /** Live TV open from the rail, with the Highlight on its first channel once the rows come. */
    private fun openLive() {
        library()
        graph.settings.setGuidePreviewVideo(false)
        compose.setTvContent {
            MainShell(
                tabs = visibleTabs(liveEnabled = true, moviesEnabled = true, seriesEnabled = true),
                current = tab,
                onSelect = { tab = it },
                onOpenSearch = {},
                onOpenSettings = {},
                onOpenProfiles = {},
                activeProfileName = "Sam",
                onExit = {},
                modifier = Modifier.fillMaxSize(),
            ) { open, takeFocus, _ ->
                if (open == Tab.LIVE) {
                    LiveScreen(
                        isTelevision = true,
                        hasSources = true,
                        isSyncing = false,
                        onPlayChannel = {},
                        onAddSource = {},
                        onRefresh = {},
                        takeFocus = takeFocus,
                        viewModel = viewModel,
                    )
                }
            }
        }
        val live = app.getString(Tab.LIVE.labelRes)
        compose.onNode((hasContentDescription(live) or hasText(live)) and hasClickAction()).requestFocus()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertThat(viewModel.guideRows.value.rows.any { it.programmes.isNotEmpty() }).isTrue()
        compose.waitForIdle()
        channelCell("Channel One").assertIsFocused()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun channelCell(name: String) = compose.onNode(hasText(name) and hasClickAction())

    @Test
    @Config(qualifiers = ARABIC)
    fun `Right from the first column opens the sidebar on its side, and Left goes back to the channel`() {
        openLive()

        press(Key.DirectionRight)
        val allChannels = compose.onNode(hasText(app.getString(R.string.guide_all_channels)) and hasClickAction())
        allChannels.assertIsFocused()
        captureScreen("live_sidebar_rtl")

        press(Key.DirectionLeft)
        channelCell("Channel One").assertIsFocused()
        allChannels.assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = ARABIC)
    fun `Left from a channel moves into its programmes, and Right comes back to it`() {
        openLive()

        press(Key.DirectionLeft)
        compose.onNode(hasText("Now on 1") and hasClickAction()).assertIsFocused()
        captureScreen("live_guide_rtl")

        press(Key.DirectionRight)
        channelCell("Channel One").assertIsFocused()
    }

    @Test
    @Config(qualifiers = ARABIC)
    fun `picking a category and pressing Left goes to its first channel, at the start of its row`() {
        openLive()
        press(Key.DirectionRight)
        press(Key.DirectionDown)
        compose.onNode(hasText("News") and hasClickAction()).assertIsFocused()

        press(Key.DirectionCenter)
        compose.waitForIdle()
        press(Key.DirectionLeft)

        channelCell("Channel One").assertIsFocused()
        compose.onNode(hasText("News") and hasClickAction()).assertDoesNotExist()
        captureScreen("live_category_picked_rtl")
    }

    @Test
    @Config(qualifiers = ARABIC)
    fun `the sidebar slides in from the right edge and pushes the guide to the left`() {
        openLive()
        compose.mainClock.autoAdvance = false
        val allChannels = app.getString(R.string.guide_all_channels)
        val guideRights = mutableListOf<Float>()
        val sidebarRights = mutableListOf<Float>()

        press(Key.DirectionRight)
        repeat(SLIDE_FRAMES) {
            compose.mainClock.advanceTimeByFrame()
            guideRights += compose.onNodeWithTag("live-content").getUnclippedBoundsInRoot().right.value
            if (compose.onAllNodesWithText(allChannels).fetchSemanticsNodes().isNotEmpty()) {
                sidebarRights += compose.onNodeWithText(allChannels).getUnclippedBoundsInRoot().right.value
            }
        }

        assertThat(sidebarRights.distinct().size).isAtLeast(3)
        assertThat(sidebarRights.first()).isGreaterThan(sidebarRights.last())
        assertThat(guideRights.max()).isAtMost(TV_WIDTH.value)
        assertThat(guideRights.last()).isLessThan(guideRights.first())
    }

    private companion object {
        const val HOUR = 60 * 60 * 1000L

        /** Longer than the sidebar's slide. */
        const val SLIDE_FRAMES = 40
    }
}
