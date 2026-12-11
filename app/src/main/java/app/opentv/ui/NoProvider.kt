/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.opentv.R
import app.opentv.ui.design.ActionButton
import app.opentv.ui.design.Message

/**
 * What Live, and Home with nothing to show, say when there's no provider: one message in both places,
 * so they never disagree about it. [buttonModifier] lets a screen put the highlight on the button.
 */
@Composable
internal fun NoProvider(onAddProvider: () -> Unit, buttonModifier: Modifier = Modifier) {
    Message(
        stringResource(R.string.guide_add_provider_desc),
        title = stringResource(R.string.guide_no_channels_title),
    ) { ActionButton(stringResource(R.string.guide_add_provider_button), onAddProvider, buttonModifier) }
}
