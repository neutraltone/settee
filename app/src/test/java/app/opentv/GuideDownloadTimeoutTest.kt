/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.opentv.core.ErrorWording
import app.opentv.core.ViewerError
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.remote.XtreamApi
import app.opentv.data.repo.EpgRepository
import com.google.common.truth.Truth.assertThat
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okio.Throttler
import okio.buffer
import okio.sink
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A big provider's guide takes longer to download, parse and write than the catalogue client's
 * call timeout allows on a Fire TV Stick (#747). The guide has no call timeout, only the read
 * timeout, so a guide that keeps arriving finishes and one that stops still fails. The timeouts are
 * shortened, as the client the guide is given carries them, so nothing waits minutes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GuideDownloadTimeoutTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val catalogue = TestCatalog(context)
    private val server = DrippingServer()

    @After
    fun close() {
        server.close()
        catalogue.close()
    }

    /** A guide over [client], as ServiceLocator gives it the catalogue client. */
    private fun guideOver(client: OkHttpClient) = EpgRepository(
        programmeDao = catalogue.db.programmes(),
        refreshDao = catalogue.db.guideRefresh(),
        feedDao = catalogue.db.epgFeeds(),
        aliasDao = catalogue.db.epgAliases(),
        channelDao = catalogue.db.channels(),
        sourceDao = catalogue.db.sources(),
        api = XtreamApi(client),
        http = client,
        wording = ErrorWording(context, onTelevision = false),
        selfEnabledGuide = EpgRepository.SelfEnabledGuide.InMemory(),
    )

    private fun client(callTimeoutMillis: Long, readTimeoutMillis: Long) = OkHttpClient.Builder()
        .callTimeout(callTimeoutMillis, TimeUnit.MILLISECONDS)
        .readTimeout(readTimeoutMillis, TimeUnit.MILLISECONDS)
        .build()

    private val provider get() = Source(
        id = 1,
        name = "Test",
        kind = SourceKind.XTREAM,
        url = server.address,
        username = "u",
        password = "p",
    )

    @Test
    fun `an own guide that keeps arriving for longer than the call timeout finishes`() = testing {
        server.send(GUIDE, bytesPerSecond = SLOW_LINK)
        val guide = guideOver(client(callTimeoutMillis = 300, readTimeoutMillis = 2_000))
        guide.addCustomFeed("Own guide", "${server.address}/guide.xml")

        val summary = guide.syncAll(nowUtcMillis = NOW, force = true)

        assertThat(summary.failure).isNull()
        assertThat(summary.feedsFailed).isEqualTo(0)
        assertThat(guide.programmeOnNow("news", NOW + 10 * HOUR + 1)?.title).isEqualTo("News")
    }

    @Test
    fun `a provider's guide that keeps arriving for longer than the call timeout finishes`() = testing {
        server.send(GUIDE, bytesPerSecond = SLOW_LINK)
        catalogue.db.sources().insert(provider)
        val guide = guideOver(client(callTimeoutMillis = 300, readTimeoutMillis = 2_000))

        val summary = guide.syncAll(nowUtcMillis = NOW, force = true)

        assertThat(summary.failure).isNull()
        assertThat(summary.feedsFailed).isEqualTo(0)
        assertThat(guide.programmeOnNow("news", NOW + 10 * HOUR + 1)?.title).isEqualTo("News")
    }

    @Test
    fun `a guide that stops arriving fails on the read timeout, keeping the guide it had`() = testing {
        server.send(GUIDE)
        val guide = guideOver(client(callTimeoutMillis = 10_000, readTimeoutMillis = 300))
        guide.addCustomFeed("Own guide", "${server.address}/guide.xml")
        guide.syncAll(nowUtcMillis = NOW, force = true)

        server.stallAfter(GUIDE.take(GUIDE.length / 2))
        val summary = guide.syncAll(nowUtcMillis = NOW, force = true)

        assertThat(summary.feedsFailed).isEqualTo(1)
        val feed = checkNotNull(guide.savedFeed("${server.address}/guide.xml"))
        val failure = checkNotNull(ViewerError.fromStored(feed.lastResult))
        assertThat(failure.detail).contains("SocketTimeout")
        assertThat(guide.programmeOnNow("news", NOW + 10 * HOUR + 1)?.title).isEqualTo("News")
    }

    /**
     * A server on this machine that answers every request with one reply, over a link as slow as
     * [send] says, as a provider sending a big guide is, or stopping for good after [stallAfter]'s
     * first part, as a provider that's hung does. The slow link is the provider's: OkHttp's timeouts
     * run on real time, with no clock a test can move.
     */
    private class DrippingServer : AutoCloseable {
        private val socket = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        val address = "http://127.0.0.1:${socket.localPort}"

        @Volatile private var reply = ""

        @Volatile private var bytesPerSecond = 0L

        @Volatile private var stall = false

        private val closed = CountDownLatch(1)

        private val connections = java.util.Collections.synchronizedList(mutableListOf<Socket>())

        /** Answers with [reply] at [bytesPerSecond], or as fast as it goes when that's 0. */
        fun send(reply: String, bytesPerSecond: Long = 0) {
            this.reply = reply
            this.bytesPerSecond = bytesPerSecond
            stall = false
        }

        fun stallAfter(part: String) {
            reply = part
            bytesPerSecond = 0
            stall = true
        }

        private val thread = Thread {
            while (!socket.isClosed) {
                val connection = runCatching { socket.accept() }.getOrNull() ?: break
                connections += connection
                Thread { answer(connection) }.apply { isDaemon = true }.start()
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun answer(connection: Socket) = runCatching {
            connection.use {
                val reader = it.getInputStream().bufferedReader()
                while (reader.readLine().orEmpty().isNotEmpty()) Unit
                val out = it.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Type: application/xml\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                val throttler = Throttler().apply {
                    // A few bytes at a time, so the link never pauses for long between them.
                    bytesPerSecond(bytesPerSecond, waitByteCount = 16, maxByteCount = 16)
                }
                // Flushed, not closed: closing would end the reply, and a hung provider's never ends.
                throttler.sink(out.sink()).buffer().writeUtf8(reply).flush()
                // Hung: sends nothing more until the test ends.
                if (stall) closed.await()
            }
        }

        override fun close() {
            closed.countDown()
            socket.close()
            connections.forEach { runCatching { it.close() } }
            thread.join(1_000)
        }
    }

    private companion object {
        const val HOUR = 3_600_000L

        /** About a second for [GUIDE]: past the call timeout, never a pause near the read timeout. */
        const val SLOW_LINK = 400L

        /** 2026-01-01. */
        const val NOW = 1_767_225_600_000L

        const val GUIDE = """<?xml version="1.0"?><tv><channel id="news"><display-name>News</display-name>""" +
            """</channel><programme start="20260101090000 +0000" stop="20260101100000 +0000" channel="news">""" +
            """<title>Breakfast</title></programme><programme start="20260101100000 +0000" """ +
            """stop="20260101110000 +0000" channel="news"><title>News</title></programme></tv>"""
    }
}
