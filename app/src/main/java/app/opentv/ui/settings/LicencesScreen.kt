/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
    // Read as the screen opens, so it never shows up empty and fills in a moment later: reading is quick,
    // laying it all out isn't, so each paragraph is an item of its own and only those in view are laid out.
    val fontLicences = remember { BundledFonts.map { context.readParagraphs(it.licence) } }
    val ffmpegLicence = remember { context.readParagraphs(FFMPEG_LICENCE) }
    val torrentLicences = remember { context.readParagraphs(TORRENT_LICENCES) }
    val fontsTitle = stringResource(R.string.licences_fonts)
    val fontsNote = stringResource(R.string.licences_fonts_note)
    val ffmpegTitle = stringResource(R.string.licences_ffmpeg)
    val ffmpegNote = stringResource(R.string.licences_ffmpeg_note)
    val ffmpegSource =
        stringResource(R.string.licences_ffmpeg_source, FFMPEG_SOURCE, BuildConfig.FFMPEG_DECODER_VERSION)
    val torrentTitle = stringResource(R.string.licences_torrent)
    val torrentNote = stringResource(R.string.licences_torrent_note)
    val torrentSource = stringResource(R.string.licences_torrent_source, TORRENT_SOURCE)
    val tmdbTitle = stringResource(R.string.licences_tmdb)
    val tmdbAttribution = stringResource(R.string.tmdb_attribution)
    val tmdbNote = stringResource(R.string.licences_tmdb_note)
    LazyTextScreen(stringResource(R.string.licences_title), onBack, modifier) {
        item { Heading(fontsTitle, first = true) }
        item { Text(fontsNote, style = SetteeType.Body, color = SetteeColors.QuietText) }
        BundledFonts.forEachIndexed { index, font ->
            item { Text(font.name, style = SetteeType.RowTitle, modifier = Modifier.padding(top = 8.dp)) }
            item { Text(font.source, style = SetteeType.Body, color = SetteeColors.QuietText) }
            paragraphs(fontLicences[index])
        }

        item { Heading(ffmpegTitle) }
        item { Text(ffmpegNote, style = SetteeType.Body) }
        item { Text(ffmpegSource, style = SetteeType.Body, color = SetteeColors.QuietText) }
        paragraphs(ffmpegLicence)

        item { Heading(torrentTitle) }
        item { Text(torrentNote, style = SetteeType.Body) }
        item { Text(torrentSource, style = SetteeType.Body, color = SetteeColors.QuietText) }
        paragraphs(torrentLicences)

        item { Heading(tmdbTitle) }
        item { Text(tmdbAttribution, style = SetteeType.Body) }
        item { Text(tmdbNote, style = SetteeType.Body, color = SetteeColors.QuietText) }
    }
}

private fun LazyListScope.paragraphs(text: List<String>) {
    items(text) { Text(it, style = SetteeType.Body) }
}

@Composable
private fun Heading(text: String, first: Boolean = false) {
    Text(text, style = SetteeType.Section, modifier = Modifier.padding(top = if (first) 0.dp else 24.dp))
}

/** An asset's paragraphs, keeping each one's indents: licences indent their clauses. */
private fun Context.readParagraphs(path: String): List<String> =
    runCatching { assets.open(path).bufferedReader().use { it.readText() } }
        .getOrDefault("")
        .split(Regex("""\n[ \t]*\n"""))
        .map { it.trim('\n').trimEnd() }
        .filter { it.isNotBlank() }
