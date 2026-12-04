/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged

/**
 * How a page's row of [PillButton]s shows their labels: whole, or the icon alone where they don't all
 * fit, the one with the Highlight keeping its label (docs/LOOK.md, Details). Each button is known by a
 * key rather than its label, as a label can change under the Highlight, such as Mark watched's.
 */
@Stable
class ButtonRow internal constructor(
    private val keys: List<String>,
    private val fits: List<PillLabel>,
    private val onFocus: (String, Boolean) -> Unit,
) {
    /** How the button [key] shows its label. */
    fun fit(key: String): PillLabel = fits.getOrElse(keys.indexOf(key)) { PillLabel.Whole }

    /** Goes on the button [key], so the row knows when it has the Highlight. */
    fun tracking(key: String): Modifier = Modifier.onFocusChanged { onFocus(key, it.isFocused) }
}

/** The [ButtonRow] for [buttons], each a key and its label, in a row [rowWidth] pixels wide. */
@Composable
fun rememberButtonRow(buttons: List<Pair<String, String>>, rowWidth: Int): ButtonRow {
    var highlighted by remember { mutableStateOf<String?>(null) }
    val keys = buttons.map { it.first }
    val fits = rememberButtonLabels(
        buttons.map { it.second },
        keys.indexOf(highlighted).takeIf { it >= 0 },
        rowWidth,
        SetteeSpace.CardGap,
    )
    return ButtonRow(keys, fits) { key, focused ->
        if (focused) {
            highlighted = key
        } else if (highlighted == key) {
            highlighted = null
        }
    }
}
