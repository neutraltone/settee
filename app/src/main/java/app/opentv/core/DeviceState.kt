/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import app.opentv.data.db.OpenTvDatabase
import java.io.File

/**
 * What every Crash Report says about the device as it's sent (#848, ADR 0010), crashes included:
 * whether a [vpn] is on, as `yes`, `no` or `unknown`, never which app, server or address, and the
 * [freeStorageBytes] on the partition Settee's files are on and the [databaseBytes] its database
 * takes, either null when it can't be read. Sent rounded to 100 MB ([HandledEvents.withDevice]).
 */
class DeviceState(val vpn: String, val freeStorageBytes: Long?, val databaseBytes: Long?) {
    companion object {
        /** The device's state now. Each part read on its own, so one that fails costs only itself. */
        fun read(context: Context): DeviceState {
            val app = context.applicationContext
            val database = app.getDatabasePath(OpenTvDatabase.FILE_NAME)
            return DeviceState(
                vpn = vpnOf(app),
                freeStorageBytes = runCatching { StatFs(app.filesDir.path).availableBytes }.getOrNull(),
                // With its journal, as the diagnostics count it: the write-ahead log can be most of it.
                databaseBytes = runCatching {
                    listOf(database, File("${database.path}-wal"), File("${database.path}-shm")).sumOf { it.length() }
                }.getOrNull(),
            )
        }

        /** Whether the active network goes through a VPN: `unknown` with none, or none Settee may see. */
        fun vpnOf(context: Context): String = runCatching {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val network = connectivity?.activeNetwork ?: return@runCatching UNKNOWN
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return@runCatching UNKNOWN
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) "yes" else "no"
        }.getOrDefault(UNKNOWN)

        private const val UNKNOWN = "unknown"
    }
}
