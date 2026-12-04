/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.test.espresso.Espresso
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Playable
import app.opentv.data.repo.RecordedOn
import app.opentv.player.DecoderSize
import app.opentv.player.PlayerController
import app.opentv.ui.design.ERROR_DETAIL_TAG
import app.opentv.ui.player.SubtitlePicks
import app.opentv.ui.vod.VodPlayerContent
import app.opentv.ui.vod.VodPlayerViewModel
import com.google.common.truth.Truth.assertThat
import java.io.File
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A film that can't go on leaves the remote somewhere to go: the viewer was stuck on the sentence (#180). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class, UnstableApi::class)
class PlayerErrorPanelTest {

    private val compose = createComposeRule()

    // Offers Report at the end of the panel's buttons, as a release build does.
    @get:Rule
    val testGraph = TestGraph(compose, crashReportsTo = reportsOffered())

    private val app = testGraph.app
    private val players = TestPlayers(app)
    private val graph = testGraph.graph
    private val viewModel by lazy { testGraph.viewModel { VodPlayerViewModel(app, graph) } }
    private val noPicks = SubtitlePicks(onOff = {}, onPicked = {})
    private val toRelease = mutableListOf<PlayerController>()

    @After
    fun release() {
        toRelease.forEach { it.release() }
        players.close()
    }

    private fun show(controller: PlayerController, onBack: () -> Unit = {}) {
        toRelease += controller
        compose.setTvContent { VodPlayerContent(controller, viewModel, false, noPicks, onBack) }
        controller.play(PlayerController.Request(MediaKey.Movie(1)), debounce = false)
    }

    private fun refused(): PlayerController {
        players.decoders = FakeDecoders(MimeTypes.VIDEO_H265 to DecoderSize(1920, 1088))
        players.formats = listOf(
            Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).setWidth(3840).setHeight(2160).build(),
        )
        return players.controller()
    }

    private fun waitForSentence(text: String) = waitFor(hasText(text, substring = true))

    /** Runs the player, as its own clocks would, until [shown] is: each look settles the screen first. */
    private fun waitFor(shown: SemanticsMatcher) = players.until {
        compose.onAllNodes(shown).fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `a video this device can't play offers Back alone, with focus on it, and OK goes back`() {
        var wentBack = false
        show(refused()) { wentBack = true }
        waitForSentence("too big for this device")

        compose.onNodeWithText("Back").assertIsFocused()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        compose.onNodeWithText("Pause").assertDoesNotExist()
        compose.onNodeWithTag(ERROR_DETAIL_TAG).assertExists()
        compose.helpButton().assertExists()
        captureScreen("vod_player_cant_play")

        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertThat(wentBack).isTrue()
    }

    @Test
    fun `Back leaves at once when a picker was open as the stream failed`() {
        val fine = "https://example.com/1"
        val tooBig = "https://example.com/2"
        players.decoders = FakeDecoders(MimeTypes.VIDEO_H265 to DecoderSize(1920, 1088))
        val hevc = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265)
        players.formatsAt[fine] = listOf(hevc.setWidth(1920).setHeight(1080).build())
        players.formatsAt[tooBig] = listOf(hevc.setWidth(3840).setHeight(2160).build())
        val controller = players.controller { key ->
            val url = if (key == MediaKey.Movie(1)) fine else tooBig
            Playable.Ready(key, url, userAgent = "", title = "Film", isLive = false)
        }
        var backs = 0
        toRelease += controller
        compose.setTvContent { VodPlayerContent(controller, viewModel, false, noPicks, onBack = { backs++ }) }
        players.play(controller)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Audio").performClick()
        compose.waitForIdle()

        controller.play(PlayerController.Request(MediaKey.Movie(2)), debounce = false)
        waitForSentence("too big for this device")
        Espresso.pressBack()
        compose.waitForIdle()

        assertThat(backs).isEqualTo(1)
    }

    @Test
    fun `one Back leaves, with focus on the panel's button`() {
        var backs = 0
        val controller = refused()
        toRelease += controller
        compose.setTvContent { VodPlayerContent(controller, viewModel, false, noPicks, onBack = { backs++ }) }
        controller.play(PlayerController.Request(MediaKey.Movie(1)), debounce = false)
        waitForSentence("too big for this device")

        Espresso.pressBack()
        compose.waitForIdle()

        assertThat(backs).isEqualTo(1)
    }

    @Test
    fun `a failure trying again could fix lands on Try again, with Back beside it`() {
        show(players.controller { key -> Playable.Failed(key, Playable.Failure.GONE, "Film") })
        waitFor(hasText("Try again"))

        compose.onNodeWithText("Try again").assertIsFocused()
        compose.onNodeWithText("Back").assertExists()
        captureScreen("vod_player_retry")
    }

    @Test
    fun `Report ends the row after Try again and Back, and Try again keeps the Highlight it lands on`() {
        show(players.controller { key -> Playable.Failed(key, Playable.Failure.GONE, "Film") })
        waitFor(hasText("Try again"))
        compose.onNodeWithText("Try again").assertIsFocused()

        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()

        compose.onNode(hasText(app.getString(R.string.report_button)) and hasClickAction()).assertIsFocused()
        captureScreen("vod_player_retry_report")

        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.assertHelpOpens("/docs/troubleshooting#")
    }

    @Test
    fun `a movie that fails until it stops restarting ends on Try again, and pressing it plays the movie again`() {
        val controller = players.controller(failing = TestPlayers.AUTO_TRIES)
        show(controller)
        players.untilItStopsRestarting(controller)
        waitFor(hasText("Try again"))
        compose.onNodeWithText("Try again").assertIsFocused()

        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        players.until { controller.state.value is PlayerController.State.Playing }

        assertThat(players.played).hasSize(4)
    }

    @Test
    fun `a recording whose file has gone from this device says so at once, with Back alone and no restarts`() {
        val gone = File(app.filesDir, "recordings/gone.ts")
        var resolves = 0
        val controller = players.realSourceController { key ->
            resolves++
            Playable.Ready(key, Uri.fromFile(gone).toString(), "", "Film", isLive = false, RecordedOn.DEVICE)
        }
        toRelease += controller
        compose.setTvContent { VodPlayerContent(controller, viewModel, false, noPicks, onBack = {}) }
        val asked = SystemClock.uptimeMillis()

        controller.play(PlayerController.Request(MediaKey.Recording(1)), debounce = false)
        players.until { controller.state.value is PlayerController.State.Error }

        val error = controller.state.value as PlayerController.State.Error
        assertThat(error.reason.sentence).isEqualTo("This recording's file isn't there any more.")
        assertThat(error.canRetry).isFalse()
        // Not after the load's backoff, which would keep the spinner up for 15 seconds first.
        assertThat(SystemClock.uptimeMillis() - asked).isLessThan(SOON_MILLIS)
        waitForSentence("isn't there any more")
        compose.onNodeWithText("Back").assertIsFocused()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        captureScreen("vod_player_recording_missing")

        players.advance(TestPlayers.RESTARTS_MILLIS)
        assertThat(resolves).isEqualTo(1)
    }

    /** Every request [serving] was asked, the player's and the look at what it sent alike. */
    private val asked = mutableListOf<Request>()

    /** A web host that answers every request with [body], whatever it's labelled. */
    private fun serving(body: ByteArray) = OkHttpClient.Builder().addInterceptor { chain ->
        synchronized(asked) { asked += chain.request() }
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("video/mp2t".toMediaType()))
            .build()
    }.build()

    /** Plays [key] from [body] through the app's own data sources until it fails, and returns why. */
    private fun failOn(key: MediaKey, body: ByteArray): PlayerController.State.Error {
        val controller = players.realSourceController(serving(body)) { asked ->
            val headers = if (asked is MediaKey.AddonStream) asked.headers else emptyMap()
            Playable.Ready(asked, STREAM, "Settee", "Film", isLive = false, requestHeaders = headers)
        }
        toRelease += controller
        compose.setTvContent { VodPlayerContent(controller, viewModel, false, noPicks, onBack = {}) }
        controller.play(PlayerController.Request(key), debounce = false)
        players.until { controller.state.value is PlayerController.State.Error }
        return controller.state.value as PlayerController.State.Error
    }

    @Test
    fun `a provider's web page sent instead of video still says so, with no other stream to pick`() {
        val error = failOn(MediaKey.Movie(1), WEB_PAGE)

        assertThat(error.reason.sentence).isEqualTo(app.getString(R.string.error_web_page))
        assertThat(error.anotherStreamOf).isNull()
        waitForSentence("web page")
        compose.onNodeWithText("Pick another stream").assertDoesNotExist()
    }

    @Test
    fun `a provider's file the player can't read says it's in a format Settee can't play, not a web page`() {
        val error = failOn(MediaKey.Movie(1), NOT_VIDEO)

        assertThat(error.reason.sentence).isEqualTo(app.getString(R.string.error_unplayable_file))
        assertThat(error.reason.sentence).doesNotContain("web page")
    }

    @Test
    fun `an add-on's web page blames its link, not the provider, and lands on Pick another stream`() {
        val title = MediaKey.Movie(1)
        val key = MediaKey.AddonStream(title, STREAM, mapOf("Referer" to "https://example.com/"), "Torrentio")

        val error = failOn(key, WEB_PAGE)

        assertThat(error.reason.sentence).isEqualTo(app.getString(R.string.error_addon_web_page))
        assertThat(error.anotherStreamOf).isEqualTo(title)
        // The look at what it sent goes as the stream did, or a host that checks would answer it otherwise.
        val look = synchronized(asked) { asked.last() }
        assertThat(look.header("Referer")).isEqualTo("https://example.com/")
        assertThat(look.header("User-Agent")).isEqualTo("Settee")
        waitFor(hasText("Pick another stream"))
        compose.onNodeWithText("Pick another stream").assertIsFocused()
        compose.onNodeWithText("Back").assertExists()
        captureScreen("vod_player_addon_web_page")

        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertThat(viewModel.addonPick.value).isEqualTo(title)
    }

    @Test
    fun `an add-on's file the player can't read says so, and offers another stream`() {
        val title = MediaKey.Episode(3)
        val error = failOn(MediaKey.AddonStream(title, STREAM, addonName = "Torrentio"), NOT_VIDEO)

        assertThat(error.reason.sentence).isEqualTo(app.getString(R.string.error_addon_unplayable_file))
        assertThat(error.anotherStreamOf).isEqualTo(title)
    }

    private companion object {
        /** Well under the 15 seconds the load's backoffs add up to, and over handing a stream to the player. */
        const val SOON_MILLIS = 3_000L

        const val STREAM = "https://example.com/film"

        /** What an expired account's panel sends with a 200: a byte order mark, a blank line, then HTML. */
        val WEB_PAGE = "﻿\n  <!doctype HTML><html><body>Account expired</body></html>".toByteArray()

        /** Bytes no extractor knows, as a file in a container the player can't read starts. */
        val NOT_VIDEO = ByteArray(4096) { (it * 31 + 7).toByte() }
    }
}
