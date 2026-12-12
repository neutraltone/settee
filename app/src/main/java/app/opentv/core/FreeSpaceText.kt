/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import java.util.Locale

/**
 * Free space as Android's own storage settings count it, in decimal gigabytes. An add-on's stream sizes
 * are binary instead (`AddonStreamRows`), to match what the add-on writes in its titles.
 */
fun freeSpaceText(bytes: Long, locale: Locale = Locale.getDefault()): String = "${freeSpaceGigabytes(bytes, locale)} GB"

/** [freeSpaceText]'s number alone, for a screen to word its unit (`common_size_gb`). */
fun freeSpaceGigabytes(bytes: Long, locale: Locale = Locale.getDefault()): String =
    String.format(locale, "%.1f", bytes / BYTES_IN_GB)

private const val BYTES_IN_GB = 1e9
