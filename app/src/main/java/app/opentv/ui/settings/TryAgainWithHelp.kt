/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.opentv.R
import app.opentv.core.ViewerError
import app.opentv.ui.design.ListRow

/** A server that couldn't start or has stopped: Try again as a row saying why, with Help beside it. */
@Composable
internal fun TryAgainWithHelp(reason: ViewerError, onRetry: () -> Unit) = HelpBesideRow(reason) { modifier ->
    ListRow(
        stringResource(R.string.common_try_again),
        onClick = onRetry,
        modifier = modifier,
        note = reason.sentence,
        detail = reason.detailLine,
    )
}
