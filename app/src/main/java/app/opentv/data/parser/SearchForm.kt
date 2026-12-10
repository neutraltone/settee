/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.parser

import java.text.Normalizer
import java.util.Locale

/**
 * The search form of a name: what's stored beside it and what a viewer's words are made into, so
 * accents, case in any script, and curly or straight quotes don't decide what's found (#501).
 * SQLite's LIKE folds A–Z only, and Android's SQLite takes no function of ours to fold with, so the
 * folded form is stored. The only place folding is defined: names and words must fold alike.
 */
object SearchForm {

    /** [text] folded for search. */
    fun of(text: String): String {
        // Most names are plain ASCII, and a refresh folds every one: those need only lower case.
        if (text.all { it.code < ASCII_END }) return text.lowercase(Locale.ROOT).replace(WHITESPACE, " ").trim()
        val plain = text
            .replace(SINGLE_QUOTES, "'")
            .replace(DOUBLE_QUOTES, "\"")
            .replace(DASHES, "-")
        // Upper then lower, with the root locale, never the device's: lower-casing alone leaves ß and
        // the Turkish dotless ı as they are, which upper-casing makes SS and I. Marks are stripped
        // before and after, since İ lower-cases to an i with a combining dot.
        val cased = withoutMarks(plain).uppercase(Locale.ROOT).lowercase(Locale.ROOT)
        return withoutMarks(cased).replace(WHITESPACE, " ").trim()
    }

    /**
     * A channel's search form: the provider's name and its tidied display name, apart by a line break,
     * which [of] makes a space in the viewer's words, so no search can match across the two.
     */
    fun ofChannel(name: String, displayName: String): String {
        val raw = of(name)
        val shown = of(displayName)
        return if (raw == shown || shown.isEmpty()) raw else "$raw$SEPARATOR$shown"
    }

    /** What to put between `LIKE '%' ||` and `|| '%' ESCAPE '\'` to find names whose form holds [words]. */
    fun likePatternOf(words: String): String = escapedForLike(of(words))

    /** [text] with LIKE's wildcards made to mean themselves, for a query that says `ESCAPE '\'`. */
    fun escapedForLike(text: String): String = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    private fun withoutMarks(text: String): String =
        COMBINING_MARKS.replace(Normalizer.normalize(text, Normalizer.Form.NFKD), "")

    private const val SEPARATOR = "\n"
    private const val ASCII_END = 0x80
    private val COMBINING_MARKS = Regex("\\p{M}+")

    // ‘ ’ ‚ ‛ ′ ‵, the fullwidth apostrophe and the modifier letter apostrophe ʼ. Replaced before NFKD,
    // which would make a double prime two primes.
    private val SINGLE_QUOTES = Regex("[‘’‚‛′‵＇ʼ]")
    private val DOUBLE_QUOTES = Regex("[“”„‟″‶＂]")

    // Hyphen, non-breaking hyphen, figure dash, en and em dashes, horizontal bar, minus sign.
    private val DASHES = Regex("[‐‑‒–—―−]")
    private val WHITESPACE = Regex("\\s+")
}
