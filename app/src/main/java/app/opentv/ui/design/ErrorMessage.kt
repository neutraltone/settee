/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.design

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The detail line's test tag, so tests can find it apart from the sentence. */
const val ERROR_DETAIL_TAG = "error_detail"

/**
 * An error as Voice writes it (docs/LOOK.md): the [sentence] saying what happened and what to do,
 * with the [detail] (code · kind · status · format) in a small quiet line under it for anyone who wants it.
 * Takes plain strings, so it never decides what a failure says: docs/ERRORS.md lists that.
 *
 * [actions] are the error's own buttons, such as Try again, as one row under the detail line.
 * An error that could be Settee's adds Report, and once it's been reported its caller says so at the
 * end of the [detail] (ADR 0010): neither is this one's to word.
 *
 * [help] ends the detail line, beside the code it explains, rather than joining the buttons: they
 * are what to do, and Help is an aside, so it stays out of their row (#283). It's Up from them.
 */
@Composable
fun ErrorMessage(
    sentence: String,
    detail: String,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center,
    /** For a small space such as the Live Preview tile; the detail line always keeps to one line. */
    maxLines: Int = Int.MAX_VALUE,
    help: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    val horizontal = if (textAlign == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start
    val buttons = remember { FocusRequester() }
    // Help is above the buttons, so the remote coming Down onto the error would reach it first; coming
    // in from anywhere lands on the buttons instead, and Help is Up from them.
    val entering = if (help != null && actions != null) {
        Modifier.focusProperties { onEnter = { runCatching { buttons.requestFocus() } } }.focusGroup()
    } else {
        Modifier
    }
    Column(
        modifier.then(entering),
        horizontalAlignment = horizontal,
        verticalArrangement = Arrangement.spacedBy(DETAIL_GAP),
    ) {
        Text(sentence, style = SetteeType.Synopsis, textAlign = textAlign, maxLines = maxLines)
        // Left out rather than drawn empty, so an error with nothing known keeps its spacing.
        if (detail.isNotBlank() || help != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (detail.isNotBlank()) {
                    Text(
                        detail,
                        style = SetteeType.Body,
                        color = SetteeColors.QuietText,
                        textAlign = textAlign,
                        maxLines = 1,
                        // Not filling: a long line gives way, so Help is never pushed off the end.
                        modifier = Modifier.weight(1f, fill = false).testTag(ERROR_DETAIL_TAG),
                    )
                }
                help?.let {
                    if (detail.isNotBlank()) Spacer(Modifier.width(HELP_GAP))
                    it()
                }
            }
        }
        actions?.let {
            Spacer(Modifier.height(ACTIONS_GAP))
            Box(Modifier.focusRequester(buttons).focusGroup(), propagateMinConstraints = true) { it() }
        }
    }
}

/** Close enough to read as one message, apart enough that the quiet line stays quiet. */
private val DETAIL_GAP = 6.dp

/** With a quiet button's own room for its pill, its icon is 24 dp after the detail line's words. */
private val HELP_GAP = 6.dp

/** With the column's own gap, the space Message leaves between an error and its buttons. */
private val ACTIONS_GAP = 10.dp
