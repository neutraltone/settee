/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import androidx.work.ForegroundInfo
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.impl.foreground.SystemForegroundService
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.opentv.data.work.SyncWorker
import com.google.common.truth.Truth.assertThat
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Catalogue Refresh as WorkManager runs it (#817): in a foreground service, so JobScheduler's
 * ten-minute limit doesn't stop it part way through, and a manual refresh Android stopped anyway
 * doesn't download again the guides it already had.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SyncWorkerTest {

    private var now = 1_000_000_000L

    private val panel = FakePanel(
        "" to """{"user_info": {"status": "Active"}}""",
        "get_live_streams" to """[{"stream_id": 1, "name": "BBC One"}]""",
        "xmltv.php" to GUIDE,
    )

    @get:Rule
    val testGraph = TestGraph(name = "sync-worker-test", http = panel.http, clock = { now })

    /** What the panel had been asked for each time the worker went into the foreground. */
    private val foregrounds = mutableListOf<List<String>>()

    private val recording = object : ForegroundUpdater {
        override fun setForegroundAsync(context: Context, id: UUID, info: ForegroundInfo): ListenableFuture<Void?> {
            foregrounds += panel.asked.toList()
            return Futures.immediateVoidFuture()
        }
    }

    private fun run(
        input: androidx.work.Data,
        attempt: Int = 0,
        foreground: ForegroundUpdater = recording,
    ): ListenableWorker.Result {
        val worker = TestListenableWorkerBuilder<SyncWorker>(testGraph.app)
            .setInputData(input)
            .setRunAttemptCount(attempt)
            .setForegroundUpdater(foreground)
            .build()
        return runBlocking { worker.doWork() }.also { testGraph.awaitIdle() }
    }

    private fun guideDownloads() = panel.asked.count { it == "xmltv.php" }

    @Test
    fun `a refresh goes into the foreground before it asks the provider for anything`() {
        runBlocking { testGraph.database.sources().insert(PANEL_SOURCE) }

        run(SyncWorker.manualInput(pressedAt = now))

        assertThat(foregrounds).containsExactly(emptyList<String>())
        assertThat(panel.asked).contains("get_live_streams")
    }

    @Test
    fun `a refresh Android won't let into the foreground still refreshes`() {
        runBlocking { testGraph.database.sources().insert(PANEL_SOURCE) }
        val refused = object : ForegroundUpdater {
            override fun setForegroundAsync(
                context: Context,
                id: UUID,
                info: ForegroundInfo,
            ): ListenableFuture<Void?> = Futures.immediateFailedFuture(
                ForegroundServiceStartNotAllowedException("startForegroundService() not allowed"),
            )
        }

        val result = run(workDataOf(), foreground = refused)

        assertThat(result).isEqualTo(ListenableWorker.Result.success())
        assertThat(panel.asked).containsAtLeast("get_live_streams", "xmltv.php")
    }

    @Test
    fun `a manual refresh Android stopped and ran again doesn't download again a guide it already had`() {
        runBlocking { testGraph.database.sources().insert(PANEL_SOURCE) }
        val pressed = now
        run(SyncWorker.manualInput(pressed))
        now += MINUTE
        panel.asked.clear()

        run(SyncWorker.manualInput(pressed), attempt = 1)

        assertThat(guideDownloads()).isEqualTo(0)
        assertThat(panel.asked).contains("get_live_streams")
    }

    @Test
    fun `a manual refresh still downloads every guide when it first runs, and on a rerun the ones it hadn't got`() {
        runBlocking { testGraph.database.sources().insert(PANEL_SOURCE) }
        run(SyncWorker.manualInput(now))
        now += MINUTE
        val pressed = now
        panel.asked.clear()

        run(SyncWorker.manualInput(pressed))
        assertThat(guideDownloads()).isEqualTo(1)

        // Stamped before this press: as if Android stopped the first run before the guide was done.
        now += MINUTE
        panel.asked.clear()
        run(SyncWorker.manualInput(now), attempt = 1)
        assertThat(guideDownloads()).isEqualTo(1)
    }

    @Test
    fun `WorkManager's foreground service is declared as a data sync, as Android 14 asks`() {
        val app = testGraph.app
        val service = app.packageManager.getServiceInfo(ComponentName(app, SystemForegroundService::class.java), 0)
        val permissions = app.packageManager
            .getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()

        assertThat(service.foregroundServiceType).isEqualTo(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        assertThat(permissions).asList().contains(Manifest.permission.FOREGROUND_SERVICE_DATA_SYNC)
    }

    private companion object {
        const val MINUTE = 60_000L

        val GUIDE = """
            <tv><programme start="20260101000000 +0000" stop="20260101010000 +0000" channel="bbc1">
            <title>News</title></programme></tv>
        """.trimIndent()
    }
}
