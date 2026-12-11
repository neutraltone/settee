/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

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
