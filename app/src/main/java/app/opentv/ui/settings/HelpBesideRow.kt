/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import app.opentv.core.ViewerError
import app.opentv.ui.HelpButton

/**
 * Where Left goes from what has the Highlight in a Settings pane, when it isn't the sections: the
 * pane sends Left there before anything in it hears the key.
 */
internal val LocalPaneLeft = staticCompositionLocalOf<MutableState<FocusRequester?>?> { null }

/**
 * A full-width [row] that is [error]'s own action, such as Try again, with its Help beside it, Right
 * from it, and Left from Help back to the row. Under the row it sat on a line of its own and looked
 * forgotten (#283).
 */
@Composable
internal fun HelpBesideRow(error: ViewerError, row: @Composable (Modifier) -> Unit) {
    val help = remember { FocusRequester() }
    val back = remember { FocusRequester() }
    val paneLeft = LocalPaneLeft.current
    // A Help that goes with the Highlight on it (its error cleared) mustn't keep Left.
    DisposableEffect(paneLeft) { onDispose { if (paneLeft?.value === back) paneLeft.value = null } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        row(Modifier.weight(1f).focusRequester(back).focusProperties { right = help })
        Spacer(Modifier.width(ROW_GAP))
        HelpButton(
            error,
            Modifier
                .focusRequester(help)
                .focusProperties { left = back }
                .onFocusChanged {
                    if (paneLeft == null) return@onFocusChanged
                    if (it.isFocused) {
                        paneLeft.value = back
                    } else if (paneLeft.value === back) {
                        paneLeft.value = null
                    }
                },
        )
    }
}

/** Between a row and the Help beside it, as between cards. */
private val ROW_GAP = 12.dp
