/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.remote.StalkerApi
import app.opentv.data.remote.XtreamApi
import app.opentv.data.repo.SourceRepository
import app.opentv.pairing.ManagerServer
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Adding a provider from a phone does what adding one on the TV does (#106). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ManagerAddSourceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val test = TestCatalog(context, clock = { 1_000_000_000L })
    private val panel = test.panel
    private val scope = CoroutineScope(Dispatchers.Default)
    private val server = ManagerServer(
        scope,
        test.catalog,
        test.settings,
        SourceRepository(
            test.db.sources(),
            XtreamApi(panel.http),
            StalkerApi(panel.http),
            panel.http,
            test.providerRenames,
        ),
        test.lineup,
        test.refresh { panel.asked += RESCAN },
    )

    @After
    fun close() {
        server.stop()
        scope.cancel()
        test.close()
    }

    private fun addProvider(username: String = "u"): String = sendProvider("/source", username)

    private fun sendProvider(
        path: String,
        username: String = "u",
        body: String =
            """{"kind":"xtream","name":"Test","url":"http://example.com","username":"$username","password":"p"}""",
    ): String {
        server.start()
        val session = (server.state.value as? ManagerServer.State.Listening)?.session
        assumeTrue("needs a private LAN address to serve on", session != null)
        val add = Request.Builder()
            .url(session!!.url.replace("/?", "$path?"))
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        return OkHttpClient().newCall(add).execute().use { it.body.string() }
    }

    @Test
    fun `a provider added from a phone gets its channels at once, then its guide and series rules`() = runBlocking {
        panel.replies[""] = """{"user_info": {"status": "Active"}}"""
        panel.replies["get_live_streams"] = """[{"stream_id": 1, "name": "BBC One"}]"""
        panel.replies["xmltv.php"] = """
            <tv><programme start="20260101000000 +0000" stop="20260101010000 +0000" channel="bbc1">
            <title>News</title></programme></tv>
        """.trimIndent()

        val reply = addProvider()
        test.awaitRefresh()

        assertThat(reply).contains("\"ok\":true")
        assertThat(reply).contains("\"channels\":1")
        assertThat(panel.asked).containsExactly(
            "",
            "get_live_categories",
            "get_live_streams",
            "xmltv.php",
            RESCAN,
        ).inOrder()
    }

    @Test
    fun `testing a login from a phone says what the TV says, about the account, and nothing about channels`() {
        panel.replies[""] = """{"user_info": {"status": "Active", "username": "u", "max_connections": "2"}}"""

        val reply = sendProvider("/source/test")

        assertThat(reply).contains("\"ok\":true")
        assertThat(reply).contains("Your login works. Signed in as u. Watch on 2 screens at a time.")
        assertThat(reply).doesNotContain("Loading channels")
    }

    @Test
    fun `a login sent from a phone with spaces round it is tested and saved without them`() = runBlocking {
        panel.replies[""] = """{"user_info": {"status": "Active"}}"""
        panel.replies["get_live_streams"] = """[{"stream_id": 1, "name": "BBC One"}]"""
        val spaced = """{"kind":"xtream","name":"Test","url":"http://example.com","username":" u ","password":" p "}"""

        sendProvider("/source/test", body = spaced)
        sendProvider("/source", body = spaced)
        test.awaitRefresh()

        val logins = panel.requests.map { it.url.queryParameter("username") to it.url.queryParameter("password") }
        assertThat(logins.distinct()).containsExactly("u" to "p")
        val stored = test.db.sources().all().single()
        assertThat(stored.username to stored.password).isEqualTo("u" to "p")
    }

    @Test
    fun `a provider sent from a phone without the details its kind needs says so in the app's words`() {
        val missingLogin = """{"kind":"xtream","name":"Test","url":"http://example.com"}"""

        val tested = sendProvider("/source/test", body = missingLogin)
        val added = sendProvider("/source", body = missingLogin)

        val sentence = context.getString(R.string.manager_page_provider_required)
        assertThat(tested).contains(sentence)
        assertThat(added).contains(sentence)
    }

    @Test
    fun `a provider whose channels won't load from a phone says why and goes no further`() = runBlocking {
        panel.replies[""] = """{"user_info": {"status": "Active"}}"""

        val reply = addProvider()
        test.awaitRefresh()

        assertThat(reply).contains("\"ok\":false")
        assertThat(reply).contains("no channels")
        assertThat(panel.asked).doesNotContain("xmltv.php")
    }

    @Test
    fun `a provider whose channels won't load from a phone isn't kept, so sending it again corrected stores one`() =
        runBlocking {
            panel.replies[""] = """{"user_info": {"status": "Active"}}"""
            panel.replies["v/get_live_streams"] = """[{"stream_id": 1, "name": "BBC One"}]"""

            addProvider(username = "w")
            test.awaitRefresh()
            val afterFailure = test.db.sources().all()
            val reply = addProvider(username = "v")
            test.awaitRefresh()

            assertThat(afterFailure).isEmpty()
            assertThat(reply).contains("\"ok\":true")
            assertThat(test.db.sources().all().map { it.username }).containsExactly("v")
            Unit
        }

    private companion object {
        const val RESCAN = "rescan series rules"
    }
}
