/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.opentv.core.ServerProblem
import app.opentv.pairing.PairingServer
import app.opentv.ui.onboarding.PhonePairingScreen
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Try again on the phone pairing screen once pairing has stopped (#378): the phone gets what the screen was
 * opened for, as if the first go had worked. Placeholder playlist address only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhonePairingRetryTest {

    private val compose = createComposeRule()

    @get:Rule
    val testGraph = TestGraph(compose)

    private val server get() = testGraph.graph.pairingServer

    /**
     * Opens the screen for [mode], lets its code run out, presses Try again, and sends a playlist from the
     * phone: the page the phone is shown once the TV has the channels.
     */
    private fun pageAfterTryingAgain(mode: PairingServer.Mode): String {
        compose.setTvContent {
            // The TV loads the channels at once, as Setup does once they're proven.
            PhonePairingScreen(onReceived = { it.answer(error = null) }, onCancel = {}, mode = mode)
        }
        compose.waitForIdle()
        assumeTrue("needs a private LAN address to serve on", server.state.value is PairingServer.State.Listening)

        // How the session's timer ends a code left on screen.
        compose.runOnIdle { server.stop(PairingServer.State.Failed(ServerProblem.TIMED_OUT)) }
        compose.onNodeWithText("Try again").assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()

        val session = (server.state.value as? PairingServer.State.Listening)?.session
        assertThat(session).isNotNull()
        val reply = CompletableFuture.supplyAsync { submitPlaylist(session!!) }
        compose.waitUntil(timeoutMillis = 20_000) { reply.isDone }
        return reply.get()
    }

    private fun submitPlaylist(session: PairingServer.Session): String {
        val form = FormBody.Builder()
            .add("t", session.url.substringAfter("t="))
            .add("code", session.confirmCode)
            .add("kind", "m3u")
            .add("url", "http://example.com/list.m3u")
            .build()
        val request = Request.Builder().url("http://${session.host}:${session.port}/submit").post(form).build()
        return OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
            .newCall(request).execute().use { it.body.string() }
    }

    @Test
    fun `after Try again, a first provider still carries on to OpenSubtitles' sign-in`() {
        val page = pageAfterTryingAgain(PairingServer.Mode.Provider(thenOpenSubtitles = true))

        assertThat(page).contains("action=\"/signin\"")
    }

    @Test
    fun `after Try again, a later provider still leaves the phone all done`() {
        val page = pageAfterTryingAgain(PairingServer.Mode.Provider())

        assertThat(page).contains("All done")
        assertThat(page).doesNotContain("action=\"/signin\"")
    }
}
