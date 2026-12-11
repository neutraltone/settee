/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import app.opentv.core.JourneyTimer

/**
 * Drawn by a prompt that can stand between a launch and Home (Who's watching?, the crash question):
 * a launch that asks isn't timed as a cold start at all, since the time the viewer spends answering
 * isn't Settee's (#684). Neither prompt is a navigation destination, so the app's destination listener,
 * which cancels the cold start for other screens, never sees them.
 *
 * Cancelled once the prompt is on screen, before the remote can answer it: a LaunchedEffect would wait
 * for a frame. Choosing opens Home in a new navigation, which would otherwise end the start it timed.
 */
@Composable
internal fun AskingBeforeHome(journeys: JourneyTimer) {
    SideEffect { journeys.cancel(JourneyTimer.Journey.COLD_START) }
}
