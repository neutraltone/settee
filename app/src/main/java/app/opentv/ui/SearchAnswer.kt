/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

/**
 * What a search found, and the [words] it was searching for. Until a search has answered what's
 * typed now, its flow still holds the last answer, tagged with the last words, so a screen can tell
 * "nothing found" from "not looked yet" (#476): an empty list alone can't.
 */
data class SearchAnswer<out T>(val words: String, val rows: List<T>) {
    /** Whether this answers [typed], as the view models trim it. */
    fun answers(typed: String): Boolean = words == typed.trim()

    companion object {
        /** No search yet: answers only an empty box. */
        val None = SearchAnswer("", emptyList<Nothing>())
    }
}

/**
 * [decided], or what was shown last while it's null: a screen whose searches haven't answered yet
 * keeps showing its last results or hint rather than flashing empty. [initial] until anything was decided.
 */
@Composable
internal fun <T : Any> keptUntilDecided(decided: T?, initial: T): T {
    // A plain holder, not state: it only remembers, and changing it mustn't draw anything again.
    val last = remember { arrayOfNulls<Any>(1) }

    @Suppress("UNCHECKED_CAST")
    val shown = decided ?: (last[0] as T?) ?: initial
    SideEffect { last[0] = shown }
    return shown
}
