/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.content.Context
import androidx.annotation.StringRes

/**
 * A failure as the viewer sees it: one [sentence] saying what happened and what to do, and a quiet
 * line under it: the problem's [code], then the [detail] (kind · status · format). Sentence and detail
 * are written for the screen, so neither ever holds an exception's own message, which can carry a
 * provider URL, login or MAC. See docs/ERRORS.md.
 *
 * [code] is kept apart from [detail], which Error Reports are made from: an error is only reported when
 * it has a detail, and its kind is the detail's first part. It's null only on a failure saved before
 * codes existed.
 */
data class ViewerError(val sentence: String, val detail: String = "", val code: ErrorCode? = null) {
    /** The line drawn under [sentence]. The code is first, because the line can't wrap and may be cut off. */
    val detailLine: String get() = detailOf(code?.name, detail)

    /** As one string, for a column that holds either this or a plain line of text: see [fromStored]. */
    fun stored(): String = listOfNotNull(sentence, detail, code?.name).joinToString(SEPARATOR)

    companion object {
        /** A unit separator: no sentence or detail line ever holds one. */
        private const val SEPARATOR = "\u001F"

        /** [sentence] in words, with its code. */
        fun of(context: Context, @StringRes sentence: Int, detail: String = "") =
            ViewerError(context.getString(sentence), detail, ErrorCode.of(sentence))

        /** What [stored] wrote, with or without a code, or null for text that was stored as it is. */
        fun fromStored(text: String): ViewerError? {
            val parts = text.split(SEPARATOR)
            if (parts.size < 2) return null
            return ViewerError(parts[0], parts[1], ErrorCode.named(parts.getOrNull(2)))
        }

        /** Joins the detail line's parts, leaving out any that aren't known. */
        fun detailOf(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
    }
}
