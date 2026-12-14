/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import app.opentv.R

/**
 * Every notification channel Settee posts on. The ids are stored on the device with the viewer's
 * settings for each channel, so they never change.
 */
enum class NotificationChannels(
    private val id: String,
    @param:StringRes private val title: Int,
    @param:StringRes private val description: Int,
    private val importance: Int,
) {
    RECORDINGS("recordings", R.string.rec_channel_name, R.string.rec_channel_desc, IMPORTANCE_LOW),
    RECORDING_SWITCH(
        "recording_switch",
        R.string.rec_switch_channel_name,
        R.string.rec_switch_channel_desc,
        IMPORTANCE_HIGH,
    ),
    REMINDERS("reminders", R.string.reminder_channel_name, R.string.reminder_channel_desc, IMPORTANCE_HIGH),
    CATALOGUE_REFRESH(
        "catalogue_refresh",
        R.string.refresh_channel_name,
        R.string.refresh_channel_desc,
        IMPORTANCE_LOW,
    ),
    ;

    /** Makes the channel if it isn't there yet (Android 8 on), and gives its id to post on. */
    fun ensure(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (manager.getNotificationChannel(id) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(id, context.getString(title), importance)
                        .apply { description = context.getString(this@NotificationChannels.description) },
                )
            }
        }
        return id
    }
}

private const val IMPORTANCE_LOW = NotificationManagerCompat.IMPORTANCE_LOW
private const val IMPORTANCE_HIGH = NotificationManagerCompat.IMPORTANCE_HIGH

/**
 * Every notification id Settee posts, in one place so two never clash. A base has the row's id added,
 * one notification per recording or reminder.
 */
object NotificationIds {
    const val RECORDING = 4210
    const val CATALOGUE_REFRESH = 4211
    const val REMINDER_BASE = 5000
    const val RECORDING_SWITCH_BASE = 6000
    const val RECORDING_WARN_BASE = 6500
}
