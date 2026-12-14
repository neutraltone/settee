/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.opentv.R
import app.opentv.core.ServiceLocator
import app.opentv.data.repo.CatalogueRefresh
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Runs a Catalogue Refresh in the background: the periodic one, and the one a viewer asks for.
 *
 * Runs on WorkManager rather than a foreground timer so it survives the app being killed,
 * which on a TV box happens constantly. Failures return [Result.retry] with WorkManager's
 * exponential backoff — the app never hammers a provider that is already struggling.
 *
 * Runs in a foreground service ([inForeground]): as ordinary work it's a JobScheduler job, which
 * Android stops after ten minutes, and a big guide on a Fire TV Stick takes longer than that (#817).
 *
 * Named SyncWorker though it isn't device sync: WorkManager stores the class name for the periodic
 * job already scheduled on devices, and renaming it would break that job.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val graph = ServiceLocator.get(applicationContext)
        if (graph.sourceRepository.enabled().isEmpty()) return Result.success()
        inForeground()

        val manual = inputData.getBoolean(KEY_MANUAL, false)
        val pressedAt = inputData.getLong(KEY_PRESSED_AT, 0L)
        val trigger = when {
            !manual -> CatalogueRefresh.Trigger.Periodic
            // Run again after Android stopped it: what it already downloaded is as fresh as was asked for.
            runAttemptCount > 0 && pressedAt > 0 -> CatalogueRefresh.Trigger.ManualAgain(pressedAt)
            else -> CatalogueRefresh.Trigger.Manual
        }
        val outcome = graph.catalogueRefresh.refresh(trigger)
        Log.i(TAG, "Refreshed ${outcome.channels} channels, ${outcome.problems} problem(s)")

        // A partial failure is still a retry — but the user keeps everything already on disk. Not one
        // the viewer asked for: each provider's failure is saved on it, where Settings › Providers and
        // Home's banner show it, and Refresh again is theirs to press.
        return if (outcome.problems > 0 && !manual) Result.retry() else Result.success()
    }

    /**
     * Asks to run in WorkManager's foreground service, outside JobScheduler's ten-minute limit. Android
     * 12 and later refuse that from the background, as the periodic refresh on a phone may be: it then
     * refreshes as ordinary work, as it did before.
     */
    private suspend fun inForeground() {
        try {
            setForeground(foregroundInfo())
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Refreshing without a foreground service: ${e.message}")
        }
    }

    private fun foregroundInfo(): ForegroundInfo {
        val context = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.refresh_channel_name),
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply { description = context.getString(R.string.refresh_channel_desc) },
                )
            }
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.refresh_notification))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "SyncWorker"
        internal const val WORK_NAME = "opentv-periodic-sync"
        internal const val MANUAL_WORK_NAME = "opentv-manual-sync"
        private const val KEY_MANUAL = "manual"
        private const val KEY_PRESSED_AT = "pressedAt"
        private const val CHANNEL_ID = "catalogue_refresh"
        private const val NOTIFICATION_ID = 4211

        internal fun manualInput(pressedAt: Long) = workDataOf(KEY_MANUAL to true, KEY_PRESSED_AT to pressedAt)

        internal fun periodicInput() = workDataOf()

        /**
         * Kick a manual Catalogue Refresh now, off the UI, as one-time work, which means it survives
         * the viewer leaving the screen that asked for it. No network constraint, so with no network
         * it fails and says so rather than sitting queued with nothing on screen. KEEP so repeated
         * taps join the running refresh instead of cancelling its downloads.
         */
        fun refreshNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(manualInput(pressedAt = ServiceLocator.get(context).clock()))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                MANUAL_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .setBackoffCriteria(
                    androidx.work.BackoffPolicy.EXPONENTIAL,
                    15,
                    TimeUnit.MINUTES,
                )
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
