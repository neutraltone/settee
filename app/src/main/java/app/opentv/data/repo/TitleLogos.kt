/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import java.util.Locale

/*
 * A Movie's or Series' Title Logo: its name drawn as artwork, from TMDB, which the four Heroes show in place
 * of the written title (docs/LOOK.md). The background TMDB pass stores up to three candidates, in the
 * language in use and TMDB's order ([joinTitleLogos]); the first time a Hero shows the title it looks at
 * them in turn ([chooseTitleLogo]) and the choice is remembered on the row. Looking at them in the pass
 * instead would mean downloading a logo for every title in the catalogue, on a 1 GB Stick.
 */

/** Which table a title with Title Logos is a row of. */
enum class TitleKind { MOVIE, SERIES }

/**
 * A Movie's or Series' Title Logos as a Hero asks for them: which title ([kind], [id]), its stored
 * candidates ([logos]) and the choice remembered among them ([chosen]), as on its row.
 */
data class TitleLogoSubject(val kind: TitleKind, val id: Long, val logos: String?, val chosen: String?)

/** A Movie or Series by its kind and local row id, as the titles to choose Title Logos for ahead are listed. */
data class TitleRef(val kind: TitleKind, val id: Long)

val TitleLogoSubject.ref: TitleRef get() = TitleRef(kind, id)

val Movie.titleLogoSubject: TitleLogoSubject get() = TitleLogoSubject(TitleKind.MOVIE, id, titleLogos, titleLogo)

val Series.titleLogoSubject: TitleLogoSubject get() = TitleLogoSubject(TitleKind.SERIES, id, titleLogos, titleLogo)

val VodTitle.titleLogoSubject: TitleLogoSubject
    get() = when (this) {
        is VodTitle.OfMovie -> movie.titleLogoSubject
        is VodTitle.OfSeries -> series.titleLogoSubject
    }

/** A title's stored Title Logos and the Hero's choice among them, as a TMDB answer leaves them. */
internal data class StoredTitleLogos(val logos: String, val chosen: String?)

/**
 * What a title stores of TMDB's latest [fresh] logos, it having stored [logos] and the Hero's [chosen] among
 * them: TMDB's latest, as with its recommendations, and the choice only while they're the same ones.
 */
internal fun titleLogosAfterTmdb(fresh: List<String>, logos: String?, chosen: String?): StoredTitleLogos {
    val now = joinTitleLogos(fresh)
    return StoredTitleLogos(now, chosen.takeIf { logos == now })
}

/** How a title stores its candidate logo paths: comma-separated, empty for none, null for TMDB not asked. */
fun joinTitleLogos(paths: List<String>): String = paths.joinToString(",")

/** A title's stored candidate logo paths, in TMDB's order. */
fun splitTitleLogos(stored: String?): List<String> = stored?.split(',')?.filter { it.isNotBlank() }.orEmpty()

/** What a title's row stores as its remembered choice when none of its candidates is light. */
const val NO_TITLE_LOGO = ""

/** The address a stored logo path (`/abc.svg`, `/abc.png`) is drawn from. */
fun titleLogoUrl(path: String): String =
    if (path.endsWith(SVG)) TMDB_IMAGES + "original" + path else TMDB_IMAGES + "w500" + path

/**
 * The forms a candidate is tried in, as stored paths: an SVG first, then the PNG TMDB renders of the same
 * logo at the same path. SVG is smaller and sharp at any size, but AndroidSVG doesn't draw all of SVG.
 * A logo uploaded as a PNG has only that.
 */
internal fun titleLogoForms(path: String): List<String> =
    if (path.endsWith(SVG)) listOf(path, path.removeSuffix(SVG) + PNG) else listOf(path)

private const val TMDB_IMAGES = "https://image.tmdb.org/t/p/"
private const val SVG = ".svg"
private const val PNG = ".png"

/** How a logo looked once loaded, or that it couldn't be. */
enum class LogoLook { LIGHT, DARK, UNAVAILABLE }

/** What looking at a title's candidates decided. */
sealed interface TitleLogoChoice {
    /** Draw [path], the form that loaded (an SVG's PNG when the SVG wouldn't draw). Remembered. */
    data class Chosen(val path: String) : TitleLogoChoice

    /** Every candidate loaded and none is light, or there are none: the written title. Remembered. */
    data object NoneSuitable : TitleLogoChoice

    /** None light among those that loaded, but some didn't: the written title, and they're looked at next time. */
    data object Undecided : TitleLogoChoice
}

/**
 * The first of [candidates] that [look] finds light, in their order, so a light logo wins over a dark one TMDB
 * ranks higher: on Settee's dark backdrops a dark logo can't be read. Each is tried in its [titleLogoForms];
 * [look] is given the address of each.
 */
suspend fun chooseTitleLogo(candidates: List<String>, look: suspend (url: String) -> LogoLook): TitleLogoChoice {
    var unavailable = false
    for (candidate in candidates) {
        var seen = LogoLook.UNAVAILABLE
        for (form in titleLogoForms(candidate)) {
            seen = look(titleLogoUrl(form))
            if (seen == LogoLook.LIGHT) return TitleLogoChoice.Chosen(form)
            if (seen == LogoLook.DARK) break
        }
        if (seen == LogoLook.UNAVAILABLE) unavailable = true
    }
    return if (unavailable) TitleLogoChoice.Undecided else TitleLogoChoice.NoneSuitable
}

/**
 * The language in use, as TMDB's two-letter `iso_639_1`: the app's language [tag], or the [device]'s when
 * the tag is blank (follow the device). Java's old codes for Hebrew, Indonesian and Yiddish, which some
 * Android versions still give, are put as TMDB has them.
 */
fun titleLogoLanguage(tag: String, device: Locale): String {
    val language = (if (tag.isBlank()) device else Locale.forLanguageTag(tag)).language.lowercase(Locale.ROOT)
    return OLD_LANGUAGE_CODES[language] ?: language.ifEmpty { "en" }
}

private val OLD_LANGUAGE_CODES = mapOf("iw" to "he", "in" to "id", "ji" to "yi")
