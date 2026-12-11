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

/**
 * A Movie's or Series' Title Logos as a Hero asks for them: which title ([isMovie], [id]), its stored
 * candidates ([logos]) and the choice remembered among them ([chosen]), as on its row.
 */
data class TitleLogoSubject(val isMovie: Boolean, val id: Long, val logos: String?, val chosen: String?)

val Movie.titleLogoSubject: TitleLogoSubject get() = TitleLogoSubject(isMovie = true, id, titleLogos, titleLogo)

val Series.titleLogoSubject: TitleLogoSubject get() = TitleLogoSubject(isMovie = false, id, titleLogos, titleLogo)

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
 * Whether a logo, as ARGB [pixels], is light enough to read over Settee's dark backdrops: the average
 * brightness of its visible pixels (at least half opaque) is at least [LIGHT_LOGO_BRIGHTNESS]. Brightness is
 * Rec. 601 luma on the stored sRGB values, roughly how light a colour looks rather than how much light it
 * gives off, so a gold logo counts as light and a navy one dark. The clear space round the lettering is left
 * out, or a wordmark's transparent black pixels would make every logo dark. A logo whose white lettering
 * has a thin dark outline is still light; one that's mostly black or a deep colour isn't.
 */
fun isLightLogo(pixels: IntArray): Boolean {
    var visible = 0
    var brightness = 0.0
    for (pixel in pixels) {
        if (pixel ushr ALPHA_SHIFT < HALF_OPAQUE) continue
        val r = pixel shr RED_SHIFT and CHANNEL
        val g = pixel shr GREEN_SHIFT and CHANNEL
        val b = pixel and CHANNEL
        brightness += (LUMA_RED * r + LUMA_GREEN * g + LUMA_BLUE * b) / CHANNEL
        visible++
    }
    return visible > 0 && brightness / visible >= LIGHT_LOGO_BRIGHTNESS
}

/**
 * The lowest average brightness a light logo has. Pure red (0.30) and navy fall below it; orange, gold,
 * mid-grey and anything paler are above it.
 */
private const val LIGHT_LOGO_BRIGHTNESS = 0.4
private const val HALF_OPAQUE = 128
private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val CHANNEL = 0xFF
private const val LUMA_RED = 0.299
private const val LUMA_GREEN = 0.587
private const val LUMA_BLUE = 0.114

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
