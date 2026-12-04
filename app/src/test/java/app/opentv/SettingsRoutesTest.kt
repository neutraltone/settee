/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.requestFocus
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.espresso.Espresso
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.ui.SourcesViewModel
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.settings.SettingsMemory
import app.opentv.ui.settings.SettingsSection
import app.opentv.ui.settings.SettingsTags
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Settings is one route, and the rows that open something bigger than a row open its own screen,
 * through the app's real routes. Back comes back to the row that opened it (#168).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsRoutesTest {

    private val compose = createComposeRule()

    /** A panel answering a playlist, for the tests that save a provider. */
    private val panel = FakePanel("" to "#EXTM3U\n#EXTINF:-1,BBC One\nhttp://example.com/1.ts\n")

    @get:Rule
    val testGraph = TestGraph(compose, http = panel.http)

    private lateinit var nav: NavHostController
    private lateinit var view: View
    private val device = DeviceKeyboard(compose) { view }
    private val app = testGraph.app

    private fun setApp(memory: SettingsMemory, start: String = Routes.SETTINGS) {
        val sources = testGraph.viewModel { SourcesViewModel(app, testGraph.graph) }
        compose.setTvContent {
            view = LocalView.current
            nav = rememberNavController()
            NavHost(nav, startDestination = start) {
                settingsRoutes(nav, memory)
                providerRoutes(nav, sources, onAdded = memory::providerAdded)
                composable(Routes.CHANNELS) { Text("Channel manager", SetteeType.Body) }
                composable(Routes.MAIN) { Text("Main", SetteeType.Body) }
            }
        }
    }

    private fun route() = compose.runOnIdle { nav.currentDestination?.route }

    private fun press(vararg keys: Int) = keys.forEach(device::remote)

    private fun openFrom(row: String) {
        compose.onAllNodes(hasText(row)).onFirst().assertExists()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText(row).requestFocus()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    private fun backReturnsTo(row: String) {
        Espresso.pressBack()
        assertThat(route()).isEqualTo(Routes.SETTINGS)
        compose.onAllNodes(hasText(row) and isFocused()).onFirst().assertExists()
    }

    @Test
    fun `Add a provider opens the page first run opens on, and Back returns to its row`() {
        setApp(SettingsMemory(SettingsSection.Providers))

        openFrom("Add a provider")

        compose.onNodeWithText("Add your provider").assertExists()
        assertThat(route()).isEqualTo(Routes.ADD_SOURCE)
        backReturnsTo("Add a provider")
    }

    /** Saves a playlist from the add page, as the viewer would on the TV. */
    private fun savePlaylist() {
        compose.onNodeWithText("M3U playlist").performClick()
        device.type("http://example.com/list.m3u", device.box(1))
        compose.onNodeWithText("Save and load").performClick()
        compose.waitForIdle()
    }

    /** Settings is showing with the Highlight on the Providers section, not inside its pane. */
    private fun onProvidersSection() {
        assertThat(route()).isEqualTo(Routes.SETTINGS)
        compose.onNode(hasTestTag(SettingsTags.SECTION) and isFocused()).assertTextContains("Providers")
    }

    @Test
    fun `a provider added from Settings comes back to Settings on its sections, and Back leaves Settings`() {
        runBlocking { testGraph.graph.sourceRepository.save(PANEL_SOURCE.copy(id = 0, lastCatalogSyncMillis = 1)) }
        setApp(SettingsMemory(SettingsSection.Providers), start = Routes.MAIN)
        compose.runOnIdle { nav.navigate(Routes.SETTINGS) }

        openFrom("Add a provider")
        savePlaylist()

        onProvidersSection()
        captureScreen("settings_after_adding_provider")
        Espresso.pressBack()
        assertThat(route()).isEqualTo(Routes.MAIN)
    }

    @Test
    fun `a first provider added from Settings comes back to Settings after Setup, and Back leaves Settings`() {
        setApp(SettingsMemory(SettingsSection.Providers), start = Routes.MAIN)
        compose.runOnIdle { nav.navigate(Routes.SETTINGS) }

        openFrom("Add a provider")
        savePlaylist()
        compose.onAllNodes(hasText("Take me to Settee")).onFirst().performClick()

        onProvidersSection()
        Espresso.pressBack()
        assertThat(route()).isEqualTo(Routes.MAIN)
    }

    @Test
    fun `a provider's row opens Edit provider for that provider`() {
        val id = runBlocking {
            testGraph.graph.sourceRepository.save(
                Source(name = "Routes 168", kind = SourceKind.M3U, url = "http://127.0.0.1:9/list.m3u"),
            )
        }
        setApp(SettingsMemory(SettingsSection.Providers))

        openFrom("Routes 168")

        compose.onAllNodes(hasText("Edit provider")).onFirst().assertExists()
        assertThat(compose.runOnIdle { nav.currentBackStackEntry?.arguments?.getString("sourceId") })
            .isEqualTo(id.toString())
    }

    @Test
    fun `Show, hide and star channels opens the channel manager, and Back returns to its row`() {
        setApp(SettingsMemory(SettingsSection.Channels))

        openFrom("Show, hide and star channels")

        assertThat(route()).isEqualTo(Routes.CHANNELS)
        backReturnsTo("Show, hide and star channels")
    }

    @Test
    fun `Display's Home rows, noted with the Profile, opens on a screen of its own, and Back returns to its row`() {
        setApp(SettingsMemory(SettingsSection.Display))
        // A Profile's setting, noted with its name, whichever that is.
        compose.onAllNodes(hasText("Home rows") and hasText("For ", substring = true)).onFirst().assertExists()

        openFrom("Home rows")

        assertThat(route()).isEqualTo(Routes.HOME_ROWS)
        compose.onAllNodes(hasText("Restore the usual order")).onFirst().assertExists()
        backReturnsTo("Home rows")
    }

    @Test
    fun `Parental lock's Locked categories opens them on a screen of their own, and Back returns to its row`() {
        testGraph.graph.settings.clearPin()
        setApp(SettingsMemory(SettingsSection.Parental))

        openFrom("Locked categories")

        assertThat(route()).isEqualTo(Routes.LOCKED_CATEGORIES)
        backReturnsTo("Locked categories")
    }

    @Test
    fun `About's Licences row opens every licence on a screen, and Back returns to it`() {
        setApp(SettingsMemory(SettingsSection.About))

        openFrom("Licences")

        assertThat(route()).isEqualTo(Routes.LICENCES)
        compose.onNode(hasText("Young Serif 3.003")).assertExists()
        // Only what's in view is laid out: all 124,000 characters at once froze the Stick for 5 seconds.
        compose.onNode(hasText("Mozilla Public License Version 2.0", substring = true)).assertDoesNotExist()
        listOf(
            "Alegreya Sans 2.004",
            "FFmpeg",
            "GNU Lesser General Public License, version 2.1 or later",
            "github.com/jellyfin/jellyfin-androidx-media",
            "GNU LESSER GENERAL PUBLIC LICENSE",
            "anacrolix/torrent",
            "Mozilla Public License Version 2.0",
            "TMDB",
            "not endorsed or certified by TMDB",
        ).forEach { text ->
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
            compose.onAllNodes(hasText(text, substring = true)).onFirst().assertExists()
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0)
        compose.onAllNodes(hasText("SIL OPEN FONT LICENSE", substring = true)).onFirst().assertExists()
        captureScreen("licences")
        backReturnsTo("Licences")
        compose.onNode(isFocused()).assertTextContains("Licences", substring = true)
    }
}
