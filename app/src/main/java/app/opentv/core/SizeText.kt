/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import java.util.Locale

/** A size as Android's own storage settings count it: decimal gigabytes or megabytes, in the viewer's digits. */
fun sizeText(bytes: Long, locale: Locale = Locale.getDefault()): String = if (bytes >= BYTES_IN_GB) {
    String.format(locale, "%.1f GB", bytes / BYTES_IN_GB)
} else {
    String.format(locale, "%.0f MB", bytes / BYTES_IN_MB)
}

private const val BYTES_IN_GB = 1e9
private const val BYTES_IN_MB = 1e6
