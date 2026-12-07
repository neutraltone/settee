/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import android.util.Log

/**
 * Says in the log when a screen has drawn what a measurement waits for, for
 * `tools/perf/stick_baseline.py home` to time from logcat's own clock, in a release build too
 * (docs/PERFORMANCE.md). Its frame timings alone can only say when drawing stopped, which artwork
 * arriving late or a Live Preview pushes back. A line names only the screen and what it drew, never a
 * title or anything of the provider's, since logs end up in bug reports.
 */
internal object DrawnLog {
    private const val TAG = "Drawn"

    enum class Screen(val tag: String) {
        HOME("home"),
        MOVIES("movies"),
        SHOWS("shows"),
    }

    enum class What(val tag: String) {
        /** The first row with its cards, or Home's hint that it has none: where its journey ends. */
        FIRST_ROW("first-row"),

        /** Recommended or the genre rows, worked out after the rest, with their cards. */
        SUGGESTIONS("suggestions"),
    }

    fun drawn(screen: Screen, what: What) {
        Log.i(TAG, "screen=${screen.tag} drawn=${what.tag}")
    }
}
