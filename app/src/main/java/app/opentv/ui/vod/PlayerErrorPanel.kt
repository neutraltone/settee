/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.opentv.R
import app.opentv.core.ReportedSource
import app.opentv.data.repo.MediaKey
import app.opentv.player.PlayerController
import app.opentv.ui.HelpButton
import app.opentv.ui.ReportButton
import app.opentv.ui.design.ButtonFlow
import app.opentv.ui.design.ErrorMessage
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.player.isBack
import app.opentv.ui.rememberErrorReport

/**
 * Why a film or episode can't go on, with somewhere to go. Takes focus itself: a remote has no other way
 * to reach these buttons, and with the bar hidden behind them the viewer would be left with nothing lit.
 * Where the failure could be Settee's, Report follows them (ADR 0010), from a Source of [reportedSource]'s kind.
 * Help ends the row.
 * An add-on's stream that another of its streams could stand in for starts the row with Pick another stream,
 * which [onPickAnother] opens the picker for.
 */
@Composable
internal fun PlayerErrorPanel(
    error: PlayerController.State.Error,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    reportedSource: ReportedSource? = null,
    onPickAnother: (MediaKey.Title) -> Unit = {},
) {
    val report = rememberErrorReport(error.reason, reportedSource)
    val first = remember { FocusRequester() }
    LaunchedEffect(error) { runCatching { first.requestFocus() } }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f))
            // Left to itself, Compose spends the first Back on taking focus off the button, so the
            // press would seem to do nothing.
            .onPreviewKeyEvent { event ->
                val isBack = event.isBack()
                if (isBack && event.type == KeyEventType.KeyUp) onBack()
                isBack
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(48.dp)) {
            Text(error.title, SetteeType.ScreenTitle)
            Spacer(Modifier.height(12.dp))
            ErrorMessage(
                error.reason.sentence,
                report?.detail ?: error.reason.detailLine,
                help = { HelpButton(error.reason) },
            ) {
                Spacer(Modifier.height(14.dp))
                ButtonFlow(gap = 16.dp) {
                    val another = error.anotherStreamOf
                    if (another != null) {
                        PanelButton(
                            R.string.playback_pick_another_stream,
                            { onPickAnother(another) },
                            Modifier.focusRequester(first),
                        )
                        if (error.canRetry) PanelButton(R.string.common_try_again, onRetry)
                        PanelButton(R.string.common_back, onBack)
                    } else if (error.canRetry) {
                        PanelButton(R.string.common_try_again, onRetry, Modifier.focusRequester(first))
                        PanelButton(R.string.common_back, onBack)
                    } else {
                        PanelButton(R.string.common_back, onBack, Modifier.focusRequester(first))
                    }
                    ReportButton(report, returnTo = first)
                }
            }
        }
    }
}

@Composable
private fun PanelButton(label: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PillButton(stringResource(label), onClick = onClick, modifier = modifier)
}
