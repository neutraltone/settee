/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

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
