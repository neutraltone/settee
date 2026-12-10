/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.opentv.R
import app.opentv.data.repo.CoverStatus
import app.opentv.ui.coverStatusText
import app.opentv.ui.design.AerialTv
import app.opentv.ui.design.AerialTvSize
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeMotion
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import coil.compose.AsyncImage
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * A details page's artwork across the whole screen, behind the Hero: the backdrop, else the poster,
 * else nothing over the plain background, so the Hero is never blank.
 *
 * Coil draws nothing for a URL that fails, and providers do ship dead backdrop URLs beside good
 * posters, so the fallback follows load errors rather than trusting a non-null URL.
 *
 * Details draw before the provider has answered (#757), so a bare title's cover often stands in for a
 * backdrop that arrives a few seconds later. Once that backdrop has loaded it cross-fades in over the
 * cover ([BACKDROP_FADE_MILLIS] on [SetteeMotion.Arrive]). The first picture pops in, as does any with
 * the system's animations removed, since Compose's animations follow the animation scale.
 */
@Composable
internal fun BoxScope.HeroBackdrop(backdropUrl: String?, posterUrl: String?, fade: HeroFade = HeroFade.UnderHero) {
    val candidates = remember(backdropUrl, posterUrl) { listOfNotNull(backdropUrl, posterUrl).distinct() }
    var index by remember(candidates) { mutableIntStateOf(0) }
    val url = candidates.getOrNull(index)
    // The last picture fully drawn, and whether [url] has loaded, so the fade starts only once there's
    // something to fade to: started at once, the cover would fade over the plain background instead.
    var drawn by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf<String?>(null) }
    // Worked out while composing rather than in an effect, so a backdrop Coil has in memory, drawn in
    // this very frame, starts clear instead of showing at full strength for a frame.
    val crossing = remember(url) { BackdropCrossing.to(url, from = drawn) }
    crossing.under?.takeUnless { crossing.done }?.let { cover ->
        AsyncImage(
            model = cover,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
    }
    url?.let { picture ->
        AsyncImage(
            model = picture,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize().graphicsLayer { alpha = crossing.alpha.value },
            onSuccess = { loaded = picture },
            onError = { if (index < candidates.lastIndex) index++ },
        )
    }
    LaunchedEffect(crossing, loaded == url) {
        if (url == null || loaded != url) return@LaunchedEffect
        crossing.alpha.animateTo(1f, tween(BACKDROP_FADE_MILLIS, easing = SetteeMotion.Arrive))
        crossing.done = true
        drawn = url
    }
    // Text sits at the left and the rows below, so the art fades into the background towards both.
    Box(Modifier.fillMaxSize().background(AcrossHero))
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(fade.clearUntil to Clear, fade.solidFrom to SetteeColors.Background),
        ),
    )
}

/**
 * The Hero's art changing to a new picture: what stays [under] it while it fades in, if anything, and
 * how far in it is ([alpha]); [done] once it has, when [under] needn't be drawn any more.
 */
@Stable
private class BackdropCrossing(val under: String?, initial: Float) {
    val alpha = Animatable(initial)
    var done by mutableStateOf(under == null)

    companion object {
        /** To [url], from the picture [from] that's drawn now: a fade only from one picture to another. */
        fun to(url: String?, from: String?): BackdropCrossing =
            if (BACKDROP_FADE_MILLIS > 0 && url != null && from?.takeIf { it != url } != null) {
                BackdropCrossing(under = from, initial = 0f)
            } else {
                BackdropCrossing(under = null, initial = 1f)
            }
    }
}

/**
 * How long the backdrop takes to cross-fade in over the cover standing in for it (docs/LOOK.md, Details).
 * TODO(#757): frame-time it on the Fire TV Stick by gaps between vsyncs (docs/LOOK.md, Motion and cost),
 * and record the result in LOOK.md. If any frame misses, set this to 0: the backdrop then pops in, as it
 * did before, and nothing else changes.
 */
private const val BACKDROP_FADE_MILLIS = 250

/**
 * Where a details page's art fades into the background going down, as fractions of the screen's
 * height: clear above [clearUntil], solid from [solidFrom].
 */
internal enum class HeroFade(val clearUntil: Float, val solidFrom: Float) {
    /** A film's page, whose hero sits low: the art shows above and behind it. */
    UnderHero(clearUntil = FILM_CLEAR_UNTIL, solidFrom = FILM_SOLID_FROM),

    /**
     * A show's page, whose episodes start under the buttons, about 40% down. They're rows of quiet text
     * across the whole width, out where the across fade has cleared, so they need solid background
     * under them: over the art, "7 min left" landed on bright poster colours.
     */
    AboveRows(clearUntil = SHOW_CLEAR_UNTIL, solidFrom = SHOW_SOLID_FROM),
}

private const val FILM_CLEAR_UNTIL = 0.35f
private const val FILM_SOLID_FROM = 0.85f
private const val SHOW_CLEAR_UNTIL = 0.15f
private const val SHOW_SOLID_FROM = 0.45f

/**
 * Dark under the hero's text, which runs to a little over half the width, and clear past it. Fading
 * out from the left edge left a synopsis's line ends on the art at about 0.15 of the background.
 */
private val AcrossHero = Brush.horizontalGradient(
    0f to SetteeColors.Background.copy(alpha = 0.94f),
    0.5f to SetteeColors.Background.copy(alpha = 0.85f),
    0.8f to SetteeColors.Background.copy(alpha = 0f),
)
private val Clear = SetteeColors.Background.copy(alpha = 0f)

/** A hero's meta line: the parts the provider gave, joined with middle dots. */
internal fun heroMeta(vararg parts: String?): String = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")

/**
 * Where the Profile is with a title, worded as the covers word it, for the end of the hero's meta
 * line. An Up Next says nothing here: the main button already names the episode.
 */
@Composable
internal fun heroStatusText(status: CoverStatus?): String? = when (status) {
    null, is CoverStatus.UpNext -> null
    else -> coverStatusText(status).joinToString(" · ")
}

/** The first genre a provider lists ("Drama, Crime" is Drama), as the meta line has room for one. */
internal fun firstGenre(genre: String?): String? =
    genre?.split(',', '|', '/')?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }

/**
 * Who is in a title and who made it, for the hero: the first [CREDITED_CAST] billed and the director,
 * or null when the provider gave neither.
 */
@Composable
internal fun heroCredits(cast: String?, director: String?): String? {
    val names = cast?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(CREDITED_CAST).orEmpty()
    return heroMeta(
        names.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.vod_credits_cast, it.joinToString(", ")) },
        director?.trim()?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.vod_credits_director, it) },
    ).takeIf { it.isNotEmpty() }
}

private const val CREDITED_CAST = 3

/** A film's running time, as "1h 52m" or "45m". */
@Composable
internal fun runtimeText(seconds: Int): String = seconds.seconds.toComponents { hours, minutes, _, _ ->
    if (hours > 0) {
        stringResource(R.string.vod_runtime_hours_minutes, hours, minutes)
    } else {
        stringResource(R.string.vod_runtime_minutes, minutes)
    }
}

/** A hero's meta line, in Quiet text: see [heroMeta]. */
@Composable
internal fun HeroMetaLine(text: String) {
    Text(text, style = SetteeType.Body, color = SetteeColors.QuietText, maxLines = 1)
}

/**
 * Details before the title's stored row has been read: only the background, with no words, as the read
 * usually takes a frame or two and anything drawn would flicker. If it ever takes longer than
 * [AERIAL_TV_AFTER_MILLIS], the full-size aerial TV appears, as on any other screen that isn't rows
 * (docs/LOOK.md, Waiting).
 */
@Composable
internal fun LoadingDetail() {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(AERIAL_TV_AFTER_MILLIS)
        slow = true
    }
    ScreenFrame(Modifier.testTag(LOADING_DETAIL_TAG)) {
        if (slow) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AerialTv(stringResource(R.string.vod_detail_loading))
            }
        }
    }
}

private const val AERIAL_TV_AFTER_MILLIS = 500L

/**
 * Where Details' buttons will be, while a Hero drawn from a handed-over title waits for them (#766): blank
 * and exactly as tall as the row, so nothing moves when the buttons take it, with the small aerial TV in it
 * once the wait passes [AERIAL_TV_AFTER_MILLIS]. Nothing in it can take the Highlight: until the stored
 * reads are back, the main button may yet change from Play to Resume under it.
 */
@Composable
internal fun HeldButtonRow() {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(AERIAL_TV_AFTER_MILLIS)
        slow = true
    }
    Box(contentAlignment = Alignment.CenterStart) {
        // A button that can't be seen, reached or heard sets the height, so it matches the real row at any
        // font size, where a fixed height would drift from it.
        PillButton(
            label = " ",
            onClick = {},
            icon = Icons.Filled.PlayArrow,
            enabled = false,
            modifier = Modifier.alpha(0f).clearAndSetSemantics {},
        )
        if (slow) AerialTv(stringResource(R.string.vod_detail_loading), size = AerialTvSize.Small)
    }
}

/** [LoadingDetail]'s, for tests that Details came back without it (#758). */
internal const val LOADING_DETAIL_TAG = "loading_detail"

/** A value a page has read, which may itself be null: a page waiting on it waits for this, not for non-null. */
internal class Loaded<T>(val value: T)

/** This flow's values as [Loaded], for a page that waits for the first one ([Loaded]). */
internal fun <T> Flow<T>.loaded(): Flow<Loaded<T>> = map { Loaded(it) }
