/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.opentv.R
import app.opentv.core.CrashReports
import app.opentv.core.JourneyTimer
import app.opentv.core.ServiceLocator
import app.opentv.ui.design.PanelBody
import app.opentv.ui.design.PanelRow
import app.opentv.ui.design.PanelTitle
import app.opentv.ui.design.SidePanel

/**
 * After a crash or freeze while Crash Reports were off, asks over the first screen whether to send
 * the report that was held (ADR 0009), when [crashReports] says to ask.
 *
 * The Highlight starts on Send, unlike Setup's "Not now": this is about the one report of a crash the
 * viewer just saw, not a standing yes. Back answers nothing, and the question comes back next launch.
 *
 * Asking stops [journeys] timing the cold start: Home goes on drawing under the question, and the
 * time the viewer spends answering isn't Settee's (#684).
 */
@Composable
fun CrashQuestion(
    crashReports: CrashReports,
    journeys: JourneyTimer = ServiceLocator.get(LocalContext.current).journeys,
) {
    val ask by crashReports.askAboutHeld.collectAsState()
    if (!ask) return
    // Once it's on screen, before the remote can answer: a LaunchedEffect would wait for a frame.
    SideEffect { journeys.cancel(JourneyTimer.Journey.COLD_START) }
    SidePanel(onBack = crashReports::askLater) {
        PanelTitle(stringResource(R.string.crash_question_title))
        // What a report holds is the Privacy pane's own sentence, so the two can't promise different things.
        PanelBody(stringResource(R.string.crash_question_body))
        PanelBody(stringResource(R.string.settings_privacy_crash_reports_note))
        PanelRow(stringResource(R.string.crash_question_send), onClick = {
            crashReports.answer(CrashReports.Answer.SEND)
        })
        PanelRow(
            stringResource(R.string.crash_question_dont_send),
            onClick = { crashReports.answer(CrashReports.Answer.DONT_SEND) },
        )
        PanelRow(
            stringResource(R.string.crash_question_always_send),
            onClick = { crashReports.answer(CrashReports.Answer.ALWAYS_SEND) },
        )
    }
}
