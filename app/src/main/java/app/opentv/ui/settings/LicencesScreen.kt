/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.opentv.BuildConfig
import app.opentv.R
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text

/** A bundled font, its upstream source, and its OFL.txt in assets (assets/licences/FONTS.md). */
private class BundledFont(val name: String, val source: String, val licence: String)

private val BundledFonts = listOf(
    BundledFont("Young Serif 3.003", "github.com/noirblancrouge/YoungSerif", "licences/young-serif-OFL.txt"),
    BundledFont("Alegreya Sans 2.004", "github.com/huertatipografica/Alegreya-Sans", "licences/alegreya-sans-OFL.txt"),
)

private const val FFMPEG_LICENCE = "licences/ffmpeg-LGPL-2.1.txt"

private const val TORRENT_LICENCES = "licences/torrent-licences.txt"

/** Where anacrolix/torrent's source is (assets/licences/TORRENT.md). */
private const val TORRENT_SOURCE = "github.com/anacrolix/torrent"

/** Where FFmpeg's corresponding source is (assets/licences/FFMPEG.md). */
private const val FFMPEG_SOURCE = "github.com/jellyfin/jellyfin-androidx-media"

/**
 * What ships beside the app under terms other than the GPL, as a screen of its own opened from About:
 * the fonts, FFmpeg and the torrent library, whose licences ask for their text to travel with them, and
 * TMDB's logo. Back returns to About.
 */
@Composable
fun LicencesScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Small assets, read as the screen opens, so it never shows up empty and fills in a moment later.
    val fontLicences = remember { BundledFonts.map { context.readAsset(it.licence) } }
    val ffmpegLicence = remember { context.readAsset(FFMPEG_LICENCE) }
    // A Text for each licence, rather than one of 88,000 characters.
    val torrentLicences = remember { context.readAsset(TORRENT_LICENCES).split("\n\n\n").map { it.trim() } }
    TextScreen(stringResource(R.string.licences_title), onBack, modifier) {
        Heading(stringResource(R.string.licences_fonts), first = true)
        Text(stringResource(R.string.licences_fonts_note), style = SetteeType.Body, color = SetteeColors.QuietText)
        BundledFonts.forEachIndexed { index, font ->
            Text(font.name, style = SetteeType.RowTitle, modifier = Modifier.padding(top = 8.dp))
            Text(font.source, style = SetteeType.Body, color = SetteeColors.QuietText)
            Text(fontLicences[index], style = SetteeType.Body)
        }

        Heading(stringResource(R.string.licences_ffmpeg))
        Text(stringResource(R.string.licences_ffmpeg_note), style = SetteeType.Body)
        Text(
            stringResource(R.string.licences_ffmpeg_source, FFMPEG_SOURCE, BuildConfig.FFMPEG_DECODER_VERSION),
            style = SetteeType.Body,
            color = SetteeColors.QuietText,
        )
        Text(ffmpegLicence, style = SetteeType.Body)

        Heading(stringResource(R.string.licences_torrent))
        Text(stringResource(R.string.licences_torrent_note), style = SetteeType.Body)
        Text(
            stringResource(R.string.licences_torrent_source, TORRENT_SOURCE),
            style = SetteeType.Body,
            color = SetteeColors.QuietText,
        )
        torrentLicences.forEach { Text(it, style = SetteeType.Body) }

        Heading(stringResource(R.string.licences_tmdb))
        Text(stringResource(R.string.tmdb_attribution), style = SetteeType.Body)
        Text(stringResource(R.string.licences_tmdb_note), style = SetteeType.Body, color = SetteeColors.QuietText)
    }
}

@Composable
private fun Heading(text: String, first: Boolean = false) {
    Text(text, style = SetteeType.Section, modifier = Modifier.padding(top = if (first) 0.dp else 24.dp))
}

private fun Context.readAsset(path: String): String =
    runCatching { assets.open(path).bufferedReader().use { it.readText() } }.getOrDefault("")
