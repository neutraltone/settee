/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.core.ViewerError
import app.opentv.ui.SourcesViewModel
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What a provider's typed details become when they're saved or tested, from the TV's form or a phone's
 * page, which both go through SourceRepository (#505).
 */
@OptIn(ExperimentalCoroutinesApi::class) // getCompleted
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ProviderDetailsTest {

    private val panel = FakePanel("" to """{"user_info": {"auth": 1, "status": "Active"}}""")

    @get:Rule
    val testGraph = TestGraph(name = "provider-details-test", http = panel.http)

    private val app = testGraph.app
    private val graph = testGraph.graph

    @Test
    fun `a login typed with spaces round it is saved without them, but a space inside a password stays`() {
        val stored = runBlocking {
            val id = graph.sourceRepository.save(PANEL_SOURCE.copy(id = 0, username = " u ", password = " p q "))
            graph.sourceRepository.byId(id)!!
        }

        assertThat(stored.username).isEqualTo("u")
        assertThat(stored.password).isEqualTo("p q")
    }

    @Test
    fun `testing a login typed with spaces round it sends it without them`() {
        val result = runBlocking { graph.sourceRepository.test(PANEL_SOURCE.copy(username = " u ", password = " p ")) }

        assertThat(result.isSuccess).isTrue()
        val login = panel.requests.single().url
        assertThat(login.queryParameter("username")).isEqualTo("u")
        assertThat(login.queryParameter("password")).isEqualTo("p")
    }

    @Test
    fun `an Xtream guide address typed without http is saved with it, and fetched there`() {
        val stored = runBlocking {
            val id = graph.sourceRepository.save(PANEL_SOURCE.copy(id = 0, epgUrl = " example.com/epg.xml "))
            graph.sourceRepository.byId(id)!!
        }

        assertThat(stored.epgUrl).isEqualTo("http://example.com/epg.xml")
        val fetched = graph.xtreamApi.epgAddresses(stored).map { it.toString() }
        assertThat(fetched).containsExactly("http://example.com/epg.xml")
    }

    @Test
    fun `an Xtream provider with no guide address still uses the panel's`() {
        assertThat(graph.xtreamApi.epgAddresses(PANEL_SOURCE.copy(epgUrl = null)).map { it.toString() })
            .containsExactly("http://example.com/xmltv.php?username=u&password=p")
    }

    @Test
    fun `testing an Xtream guide address that isn't a web address says so, without asking the panel`() {
        val viewModel = testGraph.viewModel { SourcesViewModel(app, graph) }

        viewModel.test(PANEL_SOURCE.copy(epgUrl = "example .com/epg.xml"))
        testGraph.awaitIdle()

        assertThat(viewModel.ui.value.testError?.sentence).isEqualTo(app.getString(R.string.settings_guide_bad_address))
        assertThat(panel.requests).isEmpty()
    }

    @Test
    fun `saving an Xtream guide address that isn't a web address says so, and saves nothing`() {
        val viewModel = testGraph.viewModel { SourcesViewModel(app, graph) }
        val failure = CompletableDeferred<ViewerError?>()

        viewModel.saveAndSync(
            PANEL_SOURCE.copy(id = 0, epgUrl = "example .com/epg.xml"),
            onChannels = { failure.complete(it) },
        )
        testGraph.awaitIdle()

        val why = app.getString(R.string.settings_guide_bad_address)
        assertThat(failure.getCompleted()?.sentence).isEqualTo(why)
        assertThat(viewModel.ui.value.addFailure?.sentence).isEqualTo(why)
        assertThat(runBlocking { graph.sourceRepository.all() }.filter { it.url == PANEL_SOURCE.url }).isEmpty()
    }
}
