/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import app.opentv.core.ErrorCode
import app.opentv.core.ViewerError
import app.opentv.data.model.Channel
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.repo.CatalogueRefresh
import app.opentv.data.work.SyncWorker
import app.opentv.ui.settings.SettingsMemory
import app.opentv.ui.settings.SettingsScreen
import app.opentv.ui.settings.SettingsSection
import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

/**
 * Settings › Providers says how each provider's last Catalogue Refresh went, and runs the refresh
 * itself (#464).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = TV_1080P, application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsProvidersRefreshTest {

    private val compose = createComposeRule()

    /** Holds the slow provider's list, until let go, on the thread asking for it; see [SLOW_LIST]. */
    private val slow = TestGraph.Held()

    // Every other address goes out as it is: port 9 refuses at once.
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        if (chain.request().url.encodedPath == SLOW_LIST) {
            slow.await(10)
            throw IOException("The provider closed the connection without answering")
        }
        chain.proceed(chain.request())
    }.build()

    @get:Rule(order = 0)
    val testGraph = TestGraph(
        compose,
        name = "settings-providers-refresh-test",
        http = http,
        crashReportsTo = reportsOffered(),
    )

    @get:Rule(order = 1)
    val secrets = FixedServerSecrets()

    private lateinit var view: View
    private val device = DeviceKeyboard(compose) { view }

    private val graph get() = testGraph.graph

    private fun app() = ApplicationProvider.getApplicationContext<Application>()

    private fun show(memory: SettingsMemory = SettingsMemory()) = compose.setTvContent {
        view = LocalView.current
        SettingsScreen(memory = memory, onBack = {}, openSubtitles = null)
    }

    private fun press(vararg keys: Int) = keys.forEach(device::remote)

    private fun highlighted() = compose.onNode(isFocused())

    private fun waitFor(text: String, substring: Boolean = false) =
        compose.onAllNodes(hasText(text, substring)).onFirst().assertExists()

    /** A provider nothing will reach: port 9 refuses at once. */
    private fun saveProvider(
        name: String,
        failure: ViewerError? = null,
        enabled: Boolean = true,
        url: String = "http://127.0.0.1:9/list.m3u",
    ): Long = runBlocking {
        graph.sourceRepository.save(
            Source(
                name = name,
                kind = SourceKind.M3U,
                url = url,
                enabled = enabled,
                lastRefreshFailure = failure?.stored(),
            ),
        )
    }

    /** Channels from an earlier refresh that worked: a later failure keeps them, so the guide isn't empty. */
    private fun storeChannels(sourceId: Long) = runBlocking {
        graph.database.channels().upsertAll(
            listOf(
                Channel(
                    sourceId = sourceId,
                    streamId = "1",
                    name = "News",
                    categoryId = null,
                    logoUrl = null,
                    epgChannelId = null,
                    number = 1,
                    streamUrl = "http://example.com/1.ts",
                ),
            ),
        )
    }

    private val loginRejected get() = ViewerError(app().getString(R.string.error_login), "LoginRejected")

    @Test
    fun `a provider whose last refresh failed says why under its row, with Refresh again`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
        storeChannels(saveProvider("Fine films on 464"))
        storeChannels(saveProvider("Locked films on 464", loginRejected))
        show()
        waitFor("Locked films on 464")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)

        compose.onNodeWithText("Locked films on 464").requestFocus()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        highlighted().assertTextContains("Refresh again")
        compose.onNodeWithText(app().getString(R.string.error_login)).assertExists()
        compose.onNodeWithText("LoginRejected").assertExists()
        captureScreen("settings_providers_refresh_failed")
        // Under its own row: the Highlight came straight down from it.
        press(KeyEvent.KEYCODE_DPAD_UP)
        highlighted().assertTextContains("Locked films on 464")

        press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        val manual = WorkManager.getInstance(app()).getWorkInfosForUniqueWork(SyncWorker.MANUAL_WORK_NAME).get()
        assertThat(manual).isNotEmpty()
    }

    @Test
    fun `a refresh failure that could be Settee's offers Report, Down from Refresh again`() {
        storeChannels(saveProvider("Broken films on 464", ViewerError("Couldn't load channels.", "HTTP 500")))
        show()
        waitFor("Broken films on 464")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)

        compose.onNodeWithText("Broken films on 464").requestFocus()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        highlighted().assertTextContains("Refresh again")
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        highlighted().assertTextContains(app().getString(R.string.report_button))
        captureScreen("settings_providers_refresh_failed_report")
        press(KeyEvent.KEYCODE_DPAD_UP)
        highlighted().assertTextContains("Refresh again")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        // Saved with no code, as before there were any.
        compose.assertHelpOpens("/docs/troubleshooting")
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        highlighted().assertTextContains("Refresh again")
    }

    @Test
    fun `Help is Right of Refresh again, and Down from it leaves the failure`() {
        storeChannels(saveProvider("Locked films on 464", loginRejected.copy(code = ErrorCode.C1)))
        show()
        waitFor("Locked films on 464")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Refresh again").requestFocus()

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.assertHelpOpens("/docs/troubleshooting#C1")
        captureScreen("settings_providers_refresh_failed_help")
        press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN)
        highlighted().assertTextContains("Add a provider")
    }

    @Test
    fun `when a failure clears from under its Help, the Highlight goes back to its provider`() {
        saveProvider("First films on 464")
        val id = saveProvider("Mended films on 464", loginRejected)
        show()
        waitFor("Mended films on 464")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.helpButton().requestFocus()

        runBlocking { graph.sourceRepository.saveRefreshResult(id, null) }
        compose.onAllNodes(hasText("Help")).assertCountEquals(0)

        highlighted().assertTextContains("Mended films on 464")
    }

    @Test
    fun `the refresh row is under the providers, reads Refreshing while one runs, then says how it went`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app())
        // Answers nothing until it's let go, so the refresh is still running while the row is looked at.
        saveProvider("Slow films on 464", url = "http://127.0.0.1:9$SLOW_LIST")
        show()
        waitFor("Slow films on 464")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        val refreshRow = "Fetch your providers' lists again"
        compose.onNodeWithText(refreshRow).performScrollTo().requestFocus()
        press(KeyEvent.KEYCODE_DPAD_UP)
        highlighted().assertTextContains("Add a provider")
        press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER)
        assertThat(WorkManager.getInstance(app()).getWorkInfosForUniqueWork(SyncWorker.MANUAL_WORK_NAME).get())
            .isNotEmpty()
        assertThat(ShadowToast.shownToastCount()).isEqualTo(0)

        // As the work it queued would: the test's WorkManager doesn't run it.
        testGraph.launch { graph.catalogueRefresh.refresh(CatalogueRefresh.Trigger.Manual) }
        waitFor("Refreshing")
        highlighted().assertTextContains(refreshRow)
        slow.release()
        waitFor("See Providers", substring = true)
        highlighted().assertTextContains(refreshRow)
        // Saved on the provider as the refresh ended, and drawn under its row without leaving the pane.
        compose.onNodeWithText("Refresh again").assertExists()
    }

    @Test
    fun `adding a provider doesn't put its own result on the refresh row`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app())
        saveProvider("Unreachable films on 464")
        show()
        waitFor("Unreachable films on 464")
        runBlocking { graph.catalogueRefresh.refresh(CatalogueRefresh.Trigger.Manual) }
        waitFor("See Providers", substring = true)

        val added = Source(id = 99, name = "Another on 464", kind = SourceKind.M3U, url = "http://127.0.0.1:9/b.m3u")
        runBlocking { graph.catalogueRefresh.refresh(CatalogueRefresh.Trigger.ProviderAdded(added)) }
        compose.waitForIdle()

        compose.onNode(hasText("See Providers", substring = true)).assertExists()
    }

    @Test
    fun `a disabled provider's old failure isn't shown, since it won't be refreshed to clear it`() {
        saveProvider("Switched-off films on 464", loginRejected, enabled = false)
        show()
        waitFor("Switched-off films on 464")

        compose.onNodeWithText(app().getString(R.string.error_login)).assertDoesNotExist()
        compose.onNodeWithText("Refresh again").assertDoesNotExist()
    }

    @Test
    fun `when a failure clears from under Refresh again, the Highlight goes back to its provider`() {
        // Above it, so a Highlight that only fell to the top of the list doesn't pass.
        saveProvider("First films on 464")
        val id = saveProvider("Mended films on 464", loginRejected)
        show()
        waitFor("Mended films on 464")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText("Refresh again").requestFocus()

        runBlocking { graph.sourceRepository.saveRefreshResult(id, null) }
        compose.onAllNodes(hasText("Refresh again")).assertCountEquals(0)

        highlighted().assertTextContains("Mended films on 464")
    }

    @Test
    fun `Display and playback has no refresh row, since it's under the providers`() {
        show(SettingsMemory(SettingsSection.Display))

        compose.onNode(hasText("Fetch your providers' lists again")).assertDoesNotExist()
    }
}

/** The path of the provider's list [SettingsProvidersRefreshTest] holds up, as a panel slow to answer would. */
private const val SLOW_LIST = "/slow.m3u"
