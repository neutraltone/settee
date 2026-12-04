/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

/**
 * The website's pages that Help links to, each by its [slug]: its address under /docs, with an #anchor
 * if it's for one heading. The app only shows these addresses, and never contacts the site.
 *
 * Installed versions can't be updated when the site changes, so a released slug never disappears: a
 * page that moves gets a redirect in site/netlify.toml.
 *
 * The Site job reads this table as text (site/scripts/check-help.mjs), so keep each topic on one line
 * with its slug written out, and the closing `;` on a line of its own.
 */
enum class HelpTopic(val slug: String) {
    XTREAM("providers/xtream"),
    M3U("providers/m3u"),
    STALKER("providers/stalker"),
    STREMIO("providers/stremio"),
    SETTINGS("settings"),
    TROUBLESHOOTING("troubleshooting"),
    ;

    val url: String get() = "$BASE_ADDRESS/docs/$slug"

    companion object {
        /** The only place the app writes the site's address. */
        const val BASE_ADDRESS = "https://settee.netlify.app"

        /** The troubleshooting entry for [code], or the top of that page for an error saved without one. */
        fun urlFor(code: ErrorCode?): String = TROUBLESHOOTING.url + code?.let { "#${it.name}" }.orEmpty()
    }
}
