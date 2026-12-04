/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import org.gradle.api.GradleException
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// The SHA-256 of the text "abc", from FIPS 180-2's worked example.
private const val SHA_OF_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

class TorrentLibraryTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val statuses = ArrayDeque<Int>()
    private val requests = mutableListOf<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            requests += exchange.requestURI.path
            val body = "abc".toByteArray()
            exchange.sendResponseHeaders(statuses.removeFirstOrNull() ?: 200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }
    private val file by lazy { File(temp.root, "library/torrentlib.aar") }

    @After
    fun stopServer() = server.stop(0)

    private fun fetch(sha256: String) =
        fetchTorrentLibrary("http://127.0.0.1:${server.address.port}/torrentlib.aar", sha256, file, retryMillis = 0)

    @Test
    fun `a download with the wrong SHA-256 stops the build and is not kept`() {
        val e = assertThrows(GradleException::class.java) { fetch("0".repeat(64)) }
        assertThat(e).hasMessageThat().contains("0".repeat(64))
        assertThat(e).hasMessageThat().contains(SHA_OF_ABC)
        assertThat(temp.root.walk().filter { it.isFile }.toList()).isEmpty()
    }

    @Test
    fun `a library already fetched is not downloaded again`() {
        fetch(SHA_OF_ABC)
        fetch(SHA_OF_ABC)
        assertThat(file.readText()).isEqualTo("abc")
        assertThat(requests).hasSize(1)
    }

    @Test
    fun `a damaged library is downloaded again`() {
        fetch(SHA_OF_ABC)
        file.writeText("damaged")
        fetch(SHA_OF_ABC)
        assertThat(file.readText()).isEqualTo("abc")
    }

    @Test
    fun `a busy server is tried again`() {
        statuses += listOf(503, 503)
        fetch(SHA_OF_ABC)
        assertThat(file.readText()).isEqualTo("abc")
        assertThat(requests).hasSize(3)
    }

    @Test
    fun `a server that stays busy stops the build`() {
        statuses += List(5) { 503 }
        val e = assertThrows(GradleException::class.java) { fetch(SHA_OF_ABC) }
        assertThat(e).hasMessageThat().contains("503")
        assertThat(requests).hasSize(3)
    }

    @Test
    fun `a version that was never published says so at once`() {
        statuses += 404
        val e = assertThrows(GradleException::class.java) { fetch(SHA_OF_ABC) }
        assertThat(e).hasMessageThat().contains("torrentlib.properties")
        assertThat(requests).hasSize(1)
    }

    @Test
    fun `the pin file names the release the library comes from`() {
        val pin = torrentLibraryPin("# a comment\nversion=0123456789ab\nsha256=$SHA_OF_ABC\n")
        assertThat(pin.sha256).isEqualTo(SHA_OF_ABC)
        assertThat(pin.url).isEqualTo(
            "https://github.com/neutraltone/settee/releases/download/torrentlib-0123456789ab/torrentlib.aar",
        )
    }

    @Test
    fun `a pin file without a full SHA-256 is refused`() {
        for (sha in listOf("", "abc", SHA_OF_ABC.uppercase())) {
            assertThrows(GradleException::class.java) { torrentLibraryPin("version=0123456789ab\nsha256=$sha") }
        }
        assertThrows(GradleException::class.java) { torrentLibraryPin("sha256=$SHA_OF_ABC") }
    }
}
