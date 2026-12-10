/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.repo.CatalogueRefresh
import com.google.common.truth.Truth.assertThat
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What Search finds for what's typed, whatever the accents, case, quotes or dashes (#501), with every
 * name written as the app writes it: a Catalogue Refresh, and a Channel's rename and its reset.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SearchMatchingTest {

    @get:Rule
    val testGraph = TestGraph(name = "search-matching-test")

    private val test = TestCatalog(testGraph.app, testGraph.database, dispatchers = testGraph.graph.dispatchers) {
        1_000_000_000L
    }
    private val catalog = test.catalog
    private val panel = test.panel
    private val refresher = test.refresh()
    private val deviceLocale = Locale.getDefault()

    init {
        panel.replies[""] = """{"user_info": {"status": "Active"}}"""
        panel.replies["get_live_streams"] = streams(
            "Élan Sport",
            "Матрица HD",
            "Ελληνική TV",
            "İstanbul TV",
            "Kırmızı Film",
            "Straße Kanal",
            "Spider–Man Channel",
            "100% Hits",
            "Radio 100",
            "s_w news",
            "Sow News",
            """back\\slash""",
            "Backslash",
            "Quokka News",
        )
        panel.replies["get_vod_streams"] = streams("Amélie", "Amelie Returns", "The “Quoted” Film", "Quiet Film")
        panel.replies["get_series"] = """[
            {"series_id": 1, "name": "Grey’s Anatomy"},
            {"series_id": 2, "name": "Greys Pasture"},
            {"series_id": 3, "name": "Matrix \"Reloaded\""}
        ]"""
    }

    @Before
    fun refresh(): Unit = runBlocking {
        test.db.sources().insert(PANEL_SOURCE)
        refresher.refresh(CatalogueRefresh.Trigger.Manual)
        test.awaitRefresh()
    }

    @After
    fun close() {
        Locale.setDefault(deviceLocale)
        test.settings.forgetDatabaseRows()
        test.close()
    }

    @Test
    fun `a search without accents finds a name with them, and the reverse`() {
        assertThat(films("amelie")).containsExactly("Amelie Returns", "Amélie").inOrder()
        assertThat(films("Amélie")).containsExactly("Amelie Returns", "Amélie").inOrder()
    }

    @Test
    fun `a straight apostrophe finds a curly one`() {
        assertThat(shows("grey's")).containsExactly("Grey’s Anatomy")
    }

    @Test
    fun `straight and curly double quotes find each other`() {
        assertThat(films("\"quoted\"")).containsExactly("The “Quoted” Film")
        assertThat(shows("“reloaded”")).containsExactly("Matrix \"Reloaded\"")
    }

    @Test
    fun `a hyphen finds a dash`() {
        assertThat(channels("spider-man")).containsExactly("Spider–Man Channel")
    }

    @Test
    fun `case is ignored in every script`() {
        assertThat(channels("ÉLAN")).containsExactly("Élan Sport")
        assertThat(channels("élan")).containsExactly("Élan Sport")
        assertThat(channels("матрица")).containsExactly("Матрица HD")
        assertThat(channels("ΕΛΛΗΝΙΚΗ")).containsExactly("Ελληνική TV")
    }

    @Test
    fun `istanbul finds İstanbul with the app in Turkish and in English`() {
        Locale.setDefault(Locale.forLanguageTag("tr-TR"))
        assertThat(channels("istanbul")).containsExactly("İstanbul TV")
        assertThat(channels("ISTANBUL")).containsExactly("İstanbul TV")

        Locale.setDefault(Locale.UK)
        assertThat(channels("istanbul")).containsExactly("İstanbul TV")
    }

    @Test
    fun `a dotless ı is found by a plain i`() {
        assertThat(channels("kirmizi")).containsExactly("Kırmızı Film")
    }

    @Test
    fun `matches keep the order the viewer gave the Channels`(): Unit = runBlocking {
        val rows = test.db.channels().everyRow().associateBy { it.name }
        catalog.setChannelOrder(listOf("Sow News", "Quokka News", "s_w news").map { rows.getValue(it).id })

        assertThat(channels("news")).containsExactly("Sow News", "Quokka News", "s_w news").inOrder()
    }

    @Test
    fun `strasse finds Straße`() {
        assertThat(channels("strasse")).containsExactly("Straße Kanal")
    }

    @Test
    fun `a percent sign, an underscore and a backslash each mean only themselves`() {
        assertThat(channels("100%")).containsExactly("100% Hits")
        assertThat(channels("s_w")).containsExactly("s_w news")
        assertThat(channels("""k\s""")).containsExactly("""back\slash""")
    }

    @Test
    fun `spaces around the words are ignored`() {
        assertThat(channels("  quokka  ")).containsExactly("Quokka News")
    }

    @Test
    fun `a renamed Channel is found by its new name at once, and by its provider's name still`(): Unit = runBlocking {
        val quokka = test.db.channels().everyRow().single { it.name == "Quokka News" }

        catalog.setChannelCustomName(quokka.id, "Wombat Télé")

        assertThat(channels("wombat tele")).containsExactly("Quokka News")
        assertThat(channels("quokka")).containsExactly("Quokka News")

        catalog.setChannelCustomName(quokka.id, null)

        assertThat(channels("wombat")).isEmpty()
        assertThat(channels("quokka")).containsExactly("Quokka News")
    }

    @Test
    fun `a rename outlives the next Catalogue Refresh and is still found by its new name`(): Unit = runBlocking {
        val quokka = test.db.channels().everyRow().single { it.name == "Quokka News" }
        catalog.setChannelCustomName(quokka.id, "Wombat")

        refresher.refresh(CatalogueRefresh.Trigger.Manual)
        test.awaitRefresh()

        assertThat(channels("wombat")).containsExactly("Quokka News")
    }

    @Test
    fun `a hidden Channel stays out of Search but is found by the channel manager`(): Unit = runBlocking {
        val elan = test.db.channels().everyRow().single { it.name == "Élan Sport" }

        catalog.setChannelHidden(elan.id, hidden = true)

        assertThat(channels("elan")).isEmpty()
        assertThat(catalog.searchChannelsIncludingHidden("elan").first().map { it.name }).containsExactly("Élan Sport")
    }

    private fun channels(words: String): List<String> = runBlocking {
        catalog.searchChannels(words).first().map { it.name }
    }

    private fun films(words: String): List<String> = runBlocking { catalog.searchMovies(words).first().map { it.name } }

    private fun shows(words: String): List<String> = runBlocking { catalog.searchSeries(words).first().map { it.name } }

    private fun streams(vararg names: String): String =
        names.mapIndexed { i, name -> """{"stream_id": ${i + 1}, "name": "$name", "added": "100"}""" }
            .joinToString(prefix = "[", postfix = "]")
}
