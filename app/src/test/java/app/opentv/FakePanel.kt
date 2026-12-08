/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Timeout
import okio.buffer

/** Runs [block] off the test's virtual clock, with the panel's real threads, once [hold] is reached. */
suspend fun <T> during(hold: FakePanel.Hold, block: suspend () -> T): T = withContext(Dispatchers.Default) {
    assertThat(hold.reached.await(10, TimeUnit.SECONDS)).isTrue()
    block()
}

/** An Xtream source at a placeholder address, for [FakePanel] to answer. */
val PANEL_SOURCE =
    Source(id = 1, name = "Test", kind = SourceKind.XTREAM, url = "http://example.com", username = "u", password = "p")

/**
 * An Xtream panel that answers `player_api.php?action=…` with whatever JSON [replies] holds for
 * that action (`get_series_info` and `get_vod_info` can be keyed by title too, as
 * `get_series_info:<id>`), and `[]` otherwise. A reply of `"!"` fails the request, as a panel timing
 * out would (`"!timeout"` with a `SocketTimeoutException`, as a read that ran out of time), and
 * `"!host"` fails it as an address that can't be found, with the request's own address, login and a
 * MAC in the exception's message, as some clients put them there. `"!503"`
 * (any three digits) answers with that HTTP status, and `"!oom"` with a body that runs out of memory
 * as it's read, as a list too big for the device would; `"!crash"` with a body that throws an
 * [IllegalStateException] as it's read, as a reply the client trips over would. A reply keyed
 * `<username>/<action>` answers only that login's requests, so two providers on one panel can be told
 * apart. An action in [streamed] answers with the body it makes instead, for a reply too big to hold.
 */
class FakePanel(vararg initial: Pair<String, String>) {
    val replies = initial.toMap().toMutableMap()

    /** Actions answered with a fresh body made for each request, such as a [GeneratedList], before [replies]. */
    val streamed: MutableMap<String, () -> okio.Source> = java.util.concurrent.ConcurrentHashMap()

    /** Every `action` (with its series or movie id, where it has one) asked for, in order. */
    val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    /** Every request made, in order, for what [asked] leaves out: headers and every query parameter. */
    val requests: MutableList<okhttp3.Request> = java.util.Collections.synchronizedList(mutableListOf())

    /** Every Stalker `cmd` a link was asked for, in order. */
    val cmds = mutableListOf<String>()

    private val holds = java.util.concurrent.ConcurrentHashMap<String, Hold>()

    /** Actions whose replies are sent gzipped, with nothing in the headers to say so. */
    val gzipped: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())

    /** Actions whose replies don't say how big they are, as a server streaming them wouldn't. */
    val unsized: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())

    /** Keeps requests for [action] waiting until [Hold.release], so a test can act during a download. */
    fun hold(action: String) = Hold().also { holds[action] = it }

    class Hold {
        val reached = java.util.concurrent.CountDownLatch(1)

        // Held, not a plain latch: on a TestGraph's thread the waiting request isn't counted as work
        // in flight, so a screen can be checked during the download.
        private val gate = TestGraph.Held()

        /** Whether the held request has gone on, released or let through when its wait ran out. */
        @Volatile
        var passed = false
            private set

        fun release() = gate.release()

        internal fun pass() {
            reached.countDown()
            // Bounded, so a test that fails before releasing this fails rather than hangs.
            gate.await(10)
            passed = true
        }
    }

    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        requests += request
        // A provider's guide has no action, so it answers to its file name instead.
        val guide = request.url.encodedPath.endsWith("xmltv.php")
        // TMDB shares the client, so it answers to its path, keyed by what was searched for.
        val tmdb = request.url.host == "api.themoviedb.org"
        val action = when {
            guide -> "xmltv.php"
            tmdb -> request.url.encodedPath
            else -> request.url.queryParameter("action").orEmpty()
        }
        val keyed = listOf("series_id", "vod_id", "query")
            .firstNotNullOfOrNull { request.url.queryParameter(it) }
            ?.let { "$action:$it" }
        asked += keyed ?: action
        if (action == "create_link") cmds += request.url.queryParameter("cmd").orEmpty()
        val user = request.url.queryParameter("username")
        streamed[action]?.let { body ->
            return@addInterceptor Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body().buffer().asResponseBody("application/json".toMediaType()))
                .build()
        }
        val body = keyed?.let { replies[it] } ?: replies["$user/$action"] ?: replies[action] ?: "[]"
        (keyed?.let { holds[it] } ?: holds[action])?.pass()
        if (body == "!") throw java.io.IOException("Panel timed out")
        if (body == "!timeout") throw java.net.SocketTimeoutException("timeout")
        if (body == "!host") throw java.net.UnknownHostException("${request.url} mac=00:1A:79:00:00:01")
        val status = Regex("!(\\d{3})").matchEntire(body)?.groupValues?.get(1)?.toInt()
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(status ?: 200)
            .message(if (status == null) "OK" else "Error")
            .body(
                body.encoded(gzip = action in gzipped).let { sized ->
                    if (body == "!oom") {
                        OutOfMemorySource().buffer().asResponseBody("application/json".toMediaType())
                    } else if (body == "!crash") {
                        CrashingSource().buffer().asResponseBody("application/json".toMediaType())
                    } else if (action !in unsized) {
                        sized
                    } else {
                        object : okhttp3.ResponseBody() {
                            override fun contentType() = sized.contentType()

                            override fun contentLength() = -1L

                            override fun source() = sized.source()
                        }
                    }
                },
            )
            .build()
    }.build()
}

/** A body that runs out of memory the first time anything reads it. */
private class OutOfMemorySource : okio.Source {
    override fun read(sink: Buffer, byteCount: Long): Long = throw OutOfMemoryError("Fake portal's list")

    override fun timeout(): Timeout = Timeout.NONE

    override fun close() = Unit
}

/** A body that throws something other than an [java.io.IOException] the first time anything reads it. */
private class CrashingSource : okio.Source {
    override fun read(sink: Buffer, byteCount: Long): Long = error("Fake reply")

    override fun timeout(): Timeout = Timeout.NONE

    override fun close() = Unit
}

/** A Stalker portal at a placeholder address and MAC, for [FakePanel] to answer (`handshake`, `create_link`). */
val STALKER_SOURCE =
    Source(
        id = 2,
        name = "Portal",
        kind = SourceKind.STALKER,
        url = "http://example.com",
        macAddress = "00:1A:79:00:00:01",
    )

private fun String.encoded(gzip: Boolean): okhttp3.ResponseBody {
    if (!gzip) return toResponseBody("application/json".toMediaType())
    val bytes = java.io.ByteArrayOutputStream()
    java.util.zip.GZIPOutputStream(bytes).use { it.write(toByteArray()) }
    return bytes.toByteArray().toResponseBody("application/octet-stream".toMediaType())
}
