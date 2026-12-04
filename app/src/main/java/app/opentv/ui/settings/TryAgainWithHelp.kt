/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.opentv.R
import app.opentv.core.ViewerError
import app.opentv.ui.HelpButton
import app.opentv.ui.design.ListRow
import app.opentv.ui.design.ListRowInset

/** A server that couldn't start or has stopped: Try again as a row saying why, and Help the next thing Down. */
@Composable
internal fun TryAgainWithHelp(reason: ViewerError, onRetry: () -> Unit) {
    val help = remember { FocusRequester() }
    ListRow(
        stringResource(R.string.common_try_again),
        onClick = onRetry,
        modifier = Modifier
            // Said outright: left to itself, Down picks whatever row is most in line with it.
            .focusProperties { down = help },
        note = reason.sentence,
        detail = reason.detailLine,
    )
    Box(Modifier.padding(horizontal = ListRowInset, vertical = HELP_GAP)) {
        HelpButton(reason, Modifier.focusRequester(help))
    }
}

private val HELP_GAP = 6.dp
