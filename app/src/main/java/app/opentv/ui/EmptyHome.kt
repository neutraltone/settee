/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import app.opentv.R
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text

/**
 * Home with no rows: with no provider, the way to add one, whose button takes the highlight; otherwise
 * a hint, which can't, so the highlight goes to the side menu rather than leave the remote with nothing
 * to move. Either waits a frame, as the request for the first card does in Home's rows.
 */
@Composable
internal fun EmptyHome(
    takeFocus: Boolean,
    anyHidden: Boolean,
    /** Null while there's a provider. */
    onAddProvider: (() -> Unit)?,
    onNothingToShow: () -> Unit,
) {
    val addProvider = remember { FocusRequester() }
    val noProvider = onAddProvider != null
    LaunchedEffect(noProvider) {
        if (!takeFocus) return@LaunchedEffect
        withFrameNanos {}
        if (noProvider) runCatching { addProvider.requestFocus() } else onNothingToShow()
    }
    if (onAddProvider != null) {
        NoProvider(onAddProvider, Modifier.focusRequester(addProvider))
        return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Rows with something in them that the Profile hid would otherwise leave it wondering where its
        // Favourites went.
        val hint = if (anyHidden) R.string.home_hidden_rows_hint else R.string.home_empty_hint
        Text(stringResource(hint), style = SetteeType.Body, color = SetteeColors.QuietText)
    }
}
