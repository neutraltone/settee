/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.opentv.R
import app.opentv.core.HelpTopic
import app.opentv.core.ViewerError
import app.opentv.ui.design.ActionButton
import app.opentv.ui.design.ListRow
import app.opentv.ui.design.PanelBody
import app.opentv.ui.design.PanelRow
import app.opentv.ui.design.PanelTitle
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.SidePanel
import app.opentv.ui.design.Text
import app.opentv.ui.settings.PhoneQrCode

/** Help for [error], always the last of its buttons, so the Highlight starts on the error's own action. */
@Composable
fun HelpButton(error: ViewerError, modifier: Modifier = Modifier) =
    HelpPill(error.helpUrl, R.string.help_error, modifier)

/** Help for what the screen is about. */
@Composable
fun HelpButton(topic: HelpTopic, modifier: Modifier = Modifier) = HelpPill(topic.url, topic.description, modifier)

/** A screen's [title], with Help for [topic], if there is any, at the other end of its line. */
@Composable
fun TitleWithHelp(title: String, topic: HelpTopic?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, SetteeType.ScreenTitle, modifier = Modifier.weight(1f))
        topic?.let { HelpButton(it) }
    }
}

/** [HelpButton] in a row of [ActionButton]s, as a `Message` has. */
@Composable
fun HelpActionButton(error: ViewerError, modifier: Modifier = Modifier) =
    WithHelp(error.helpUrl, R.string.help_error) { open ->
        ActionButton(stringResource(R.string.help_button), open, modifier)
    }

/** [HelpButton] as the last row of an error's own Side Panel. */
@Composable
fun HelpPanelRow(error: ViewerError) = WithHelp(error.helpUrl, R.string.help_error) { open ->
    PanelRow(stringResource(R.string.help_button), onClick = open)
}

/** [HelpButton] as a row of a settings pane. */
@Composable
fun HelpListRow(topic: HelpTopic) = WithHelp(topic.url, topic.description) { open ->
    ListRow(stringResource(R.string.help_button), onClick = open, opens = true)
}

@Composable
private fun HelpPill(url: String, @StringRes description: Int, modifier: Modifier) =
    WithHelp(url, description) { open ->
        PillButton(stringResource(R.string.help_button), onClick = open, modifier = modifier)
    }

/** [button], and over it the panel that its press opens. */
@Composable
private fun WithHelp(url: String, @StringRes description: Int, button: @Composable (open: () -> Unit) -> Unit) {
    var showing by remember { mutableStateOf(false) }
    button { showing = true }
    if (showing) HelpPanel(url, description, onClose = { showing = false })
}

/**
 * The page at [url] for the viewer to open on their phone, so they can read it with the remote in hand.
 * Settee only draws the address: it never opens the page itself.
 */
@Composable
private fun HelpPanel(url: String, @StringRes description: Int, onClose: () -> Unit) {
    SidePanel(onBack = onClose) {
        PanelTitle(stringResource(R.string.help_button))
        PanelBody(stringResource(description))
        PhoneQrCode(url, stringResource(R.string.help_qr_desc))
        Text(
            stringResource(R.string.help_scan),
            SetteeType.Body,
            color = SetteeColors.QuietText,
            modifier = Modifier.padding(top = GAP),
        )
        // Without the scheme, which browsers add themselves: there's less to type.
        Text(url.substringAfter("://"), SetteeType.Body, modifier = Modifier.padding(bottom = GAP))
        PanelRow(stringResource(R.string.update_close), onClick = onClose)
    }
}

private val ViewerError.helpUrl get() = HelpTopic.urlFor(code)

private val HelpTopic.description
    @StringRes get() = when (this) {
        HelpTopic.XTREAM -> R.string.help_xtream
        HelpTopic.M3U -> R.string.help_m3u
        HelpTopic.STALKER -> R.string.help_stalker
        HelpTopic.SETTINGS -> R.string.help_settings
        HelpTopic.TROUBLESHOOTING -> R.string.help_error
    }

private val GAP = 12.dp
