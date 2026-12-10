/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.remote.XtreamApi
import com.google.common.truth.Truth.assertThat
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Test

/**
 * A page left while the panel is slow stops its request: the socket closes and the caller hears a
 * cancel straight away, whether the panel hadn't answered yet or was halfway through its reply (#760).
 * Coroutine cancellation alone can't stop OkHttp's blocking execute(), so this needs a real socket.
 */
class XtreamCancellationTest {

    private val server = ServerSocket(0)
    private val accepted = CountDownLatch(1)
    private val closedByClient = CountDownLatch(1)
    private var client: Socket? = null

    @After
    fun stop() {
        client?.close()
        server.close()
    }

    /** Reads each request's headers, sends [reply] (nothing, or headers and part of a body), then stalls. */
    private fun stalling(reply: String) {
        thread(isDaemon = true) {
            val socket = server.accept().also { client = it }
            val input = socket.getInputStream()
            val seen = StringBuilder()
            while (!seen.endsWith("\r\n\r\n")) seen.append(input.read().toChar())
            socket.getOutputStream().apply {
                write(reply.toByteArray())
                flush()
            }
            accepted.countDown()
            // Settee sends nothing more, so the read ends only when it closes its end.
            runCatching { if (input.read() == -1) closedByClient.countDown() }
                .onFailure { closedByClient.countDown() }
        }
    }

    private val source get() = PANEL_SOURCE.copy(url = "http://127.0.0.1:${server.localPort}")

    private fun cancelsPromptly(reply: String, ask: suspend (XtreamApi) -> Any?) = runBlocking {
        stalling(reply)
        val reported = mutableListOf<Throwable>()
        // The catalogue client's minutes-long limits: anything that ends this quickly wasn't a timeout.
        val api = XtreamApi(OkHttpClient(), reportParseFailure = { reported += it })
        val asking = async(Dispatchers.IO, start = CoroutineStart.DEFAULT) { ask(api) }
        assertThat(accepted.await(10, TimeUnit.SECONDS)).isTrue()

        asking.cancel()

        val outcome = withTimeout(5_000) { runCatching { asking.await() } }
        assertThat(outcome.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
        assertThat(closedByClient.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(reported).isEmpty()
    }

    @Test
    fun `leaving while the panel is halfway through its reply stops the request`() =
        cancelsPromptly(HEADERS + """{"info": {"plot": "A""") { it.seriesInfo(source, "7") }

    @Test
    fun `leaving before the panel has answered at all stops the request`() =
        cancelsPromptly("") { it.seriesInfo(source, "7") }

    @Test
    fun `a film's details stop too, and the cancel isn't taken for a panel that didn't answer`() =
        cancelsPromptly(HEADERS + """{"info": {"plot": "A""") { it.movieInfo(source, "7") }

    @Test
    fun `a panel that runs out of time still fails as a timeout, not a cancel`() = runBlocking {
        stalling(HEADERS + """{"info": {"plot": "A""")
        val impatient = OkHttpClient.Builder().callTimeout(1, TimeUnit.SECONDS).build()
        val api = XtreamApi(impatient, pageHttp = impatient)

        val failure = runCatching { api.seriesInfo(source, "7") }.exceptionOrNull()

        assertThat(failure).isInstanceOf(java.io.InterruptedIOException::class.java)
        assertThat(failure).isNotInstanceOf(CancellationException::class.java)
    }

    @Test
    fun `a title's details ask with the page limits, and lists with the catalogue's`() = runBlocking {
        val limits = mutableMapOf<String, Pair<Long, Int>>()
        val catalogue = OkHttpClient.Builder()
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.MINUTES)
            .addInterceptor { chain ->
                val action = chain.request().url.queryParameter("action").orEmpty()
                limits[action] = chain.call().timeout().timeoutNanos() to chain.readTimeoutMillis()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("[]".toResponseBody()).build()
            }
            .build()
        val api = XtreamApi(catalogue)

        api.seriesInfo(PANEL_SOURCE, "7")
        api.movieInfo(PANEL_SOURCE, "7")
        api.movies(PANEL_SOURCE).close()
        api.series(PANEL_SOURCE).close()
        api.liveStreams(PANEL_SOURCE).close()

        val page = TimeUnit.SECONDS.toNanos(30) to 15_000
        val list = TimeUnit.MINUTES.toNanos(5) to 60_000
        assertThat(limits["get_series_info"]).isEqualTo(page)
        assertThat(limits["get_vod_info"]).isEqualTo(page)
        assertThat(limits["get_vod_streams"]).isEqualTo(list)
        assertThat(limits["get_series"]).isEqualTo(list)
        assertThat(limits["get_live_streams"]).isEqualTo(list)
    }

    private companion object {
        const val HEADERS = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 100000\r\n\r\n"
    }
}
