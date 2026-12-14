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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import app.opentv.data.repo.TitleKind
import app.opentv.data.repo.TitleLogoSubject
import app.opentv.ui.Backdrop
import app.opentv.ui.coverStatusText
import app.opentv.ui.design.HIGHLIGHT_SYNOPSIS_LINES
import app.opentv.ui.design.QuietLabel
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeSpace
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.design.rememberHighlightTextHeight
import app.opentv.ui.design.startToEndGradient
import app.opentv.ui.detailLine
import app.opentv.ui.nameList
import app.opentv.ui.runtimeText
import coil.compose.AsyncImage
import java.util.Objects
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/** The backdrop shown, and what a cover calls when it takes the Highlight. */
internal class RestingBackdrop(val shown: Backdrop?, val onHighlight: (Long) -> Unit)

/**
 * Follows the Highlight only once it has rested on a title for [BACKDROP_REST_MILLIS], so moving
 * quickly along a row doesn't load a backdrop for every title it passes (docs/LOOK.md, Shows and
 * Movies). Changing on each press cost a few frames on a Stick. The title's Title Logo is promoted at
 * once, though, a [kind] like the others on the screen: it's only read from the disk, and the rest gives
 * it time to be ready when the name is drawn.
 */
@Composable
internal fun rememberRestingBackdrop(kind: TitleKind, backdropFor: (Long) -> Flow<Backdrop?>): RestingBackdrop {
    var highlighted by remember { mutableStateOf<Long?>(null) }
    var shown by remember { mutableStateOf<Backdrop?>(null) }
    val promotion = LocalTitleLogoPromotion.current
    LaunchedEffect(highlighted) {
        val id = highlighted ?: return@LaunchedEffect
        delay(BACKDROP_REST_MILLIS)
        backdropFor(id).collect { shown = it }
    }
    return RestingBackdrop(shown) {
        highlighted = it
        promotion?.highlighted(TitleLogoSubject(kind, it, logos = null, chosen = null))
    }
}

private const val BACKDROP_REST_MILLIS = 400L

/**
 * The highlighted title's wide art, in the top corner of the screen and behind the text, out to
 * the screen's top and right edges rather than stopping at the margin. The fades are in the same
 * layout as the text, so they move with it when the sidebar pushes the screen along, and the text
 * never lands on the bright part of the art.
 *
 * A new title's art dips in: the old art fades out, then the new fades in once it has loaded. Only
 * one picture is drawn at a time, its alpha applied as it draws rather than through an offscreen
 * layer. Crossfading two see-through screens cost 21-45 ms a frame on a Stick (docs/LOOK.md).
 */
@Composable
internal fun BackdropArt(backdrop: Backdrop?) {
    val wanted = backdrop?.imageUrl
    var drawn by remember { mutableStateOf(wanted) }
    var loaded by remember { mutableStateOf(false) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(wanted) {
        if (wanted == drawn) return@LaunchedEffect
        if (drawn != null) alpha.animateTo(0f, tween(ART_FADE_MILLIS))
        loaded = false
        drawn = wanted
    }
    LaunchedEffect(drawn, loaded) { if (drawn != null && loaded) alpha.animateTo(1f, tween(ART_FADE_MILLIS)) }
    val url = drawn ?: return
    Box(
        Modifier.fillMaxWidth().height(BACKDROP_HEIGHT).toTheEdges(),
        contentAlignment = Alignment.TopEnd,
    ) {
        AsyncImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { loaded = true },
            modifier = Modifier
                .fillMaxWidth(BACKDROP_WIDTH)
                .fillMaxHeight()
                .graphicsLayer {
                    this.alpha = alpha.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
        )
        Box(
            Modifier.matchParentSize().drawBehind {
                drawRect(startToEndGradient(layoutDirection, size.width, *AcrossFade))
            },
        )
        Box(Modifier.matchParentSize().background(DownFade))
    }
}

private const val ART_FADE_MILLIS = 200

/** Between the line of facts and the synopsis, so the synopsis doesn't sit tight against it. */
private val FACTS_GAP = 10.dp

/** A title's year, genres and, for a film, running time. */
@Composable
private fun factsOf(backdrop: Backdrop): List<String> = listOfNotNull(
    backdrop.year?.toString(),
    backdrop.genres.takeIf { it.isNotEmpty() }?.let { nameList(it) },
    backdrop.runtimeSeconds?.let { runtimeText(it) },
)

/**
 * The highlighted title's name, where the Profile is with it, and its synopsis. Each line fades
 * as the art does ([Fading]), on its own, so a synopsis fetched after the rest fades in by itself.
 */
@Composable
internal fun BackdropText(backdrop: Backdrop?) {
    val height = rememberHighlightTextHeight(SetteeType.Hero, 1, FACTS_GAP, atLeast = BACKDROP_TEXT_HEIGHT)
    Column(Modifier.fillMaxWidth(BACKDROP_TEXT_WIDTH).height(height)) {
        // The logo or the written title is decided as the new name starts to fade in, not when the backdrop
        // changes: the old name's fade-out is that much longer for a logo promoted from its card to arrive
        // (#795). Still once per title, when it's first drawn (docs/LOOK.md, Title Logos).
        Fading(backdrop?.let { ListingsName(it.title, it.logo) }) {
            HeroTitle(HeroHeading(it.title, rememberTitleLogo(it.logo)), lines = 1)
        }
        // One line, always there even when empty, so the synopsis starts in the same place for every
        // title: a status line only some titles had moved it down and back up as the Highlight moved.
        // Home's words for the status first, then the facts: `S4 E3 · 22 min left · 2010 · Drama`.
        val facts = backdrop?.let { detailLine(coverStatusText(it.status) + factsOf(it)) }?.ifEmpty { null }
        Box(Modifier.padding(bottom = FACTS_GAP)) {
            // Holds the line's height while it has nothing to say.
            QuietLabel(" ")
            Fading(facts) { QuietLabel(it) }
        }
        val synopsis = backdrop?.synopsis?.takeIf { it.isNotBlank() }
        Fading(synopsis) { Text(it, SetteeType.Synopsis, maxLines = HIGHLIGHT_SYNOPSIS_LINES) }
    }
}

/**
 * The Listings' name for a title: the same name as long as it's the same title, whatever its row says of its
 * logos meanwhile, so a choice saved while it's shown doesn't fade it out and back in.
 */
private class ListingsName(val title: String, val logo: TitleLogoSubject?) {
    override fun equals(other: Any?) = other is ListingsName &&
        other.title == title &&
        other.logo?.kind == logo?.kind &&
        other.logo?.id == logo?.id

    override fun hashCode() = Objects.hash(title, logo?.kind, logo?.id)
}

/**
 * Shows [value] the way the art changes: the old one fades out, then the new one fades in. The
 * alpha is read only while drawing, and applied as each line draws, so a fade measures and
 * recomposes nothing.
 */
@Composable
private fun <T : Any> Fading(value: T?, content: @Composable (T) -> Unit) {
    var drawn by remember { mutableStateOf(value) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(value) {
        if (value != drawn && drawn != null) alpha.animateTo(0f, tween(ART_FADE_MILLIS))
        drawn = value
        if (value != null) alpha.animateTo(1f, tween(ART_FADE_MILLIS))
    }
    val shown = drawn ?: return
    Box(
        Modifier.graphicsLayer {
            this.alpha = alpha.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
        },
    ) { content(shown) }
}

/**
 * Out past the frame's margin at the top and end (the left in right-to-left), as rows run out past
 * it at the sides, taking up only the space inside it. Held to the margin, the art stopped short of
 * the screen's corner.
 */
private fun Modifier.toTheEdges() = layout { measurable, constraints ->
    val side = SetteeSpace.ScreenSide.roundToPx()
    val top = SetteeSpace.ScreenTopBottom.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = constraints.minWidth + side,
            maxWidth = constraints.maxWidth + side,
            minHeight = constraints.minHeight + top,
            maxHeight = constraints.maxHeight + top,
        ),
    )
    layout(placeable.width - side, placeable.height - top) { placeable.placeRelative(0, -top) }
}

private val BACKDROP_HEIGHT = 260.dp
private const val BACKDROP_WIDTH = 0.7f
private const val BACKDROP_TEXT_WIDTH = 0.55f
private val BACKDROP_TEXT_HEIGHT = 150.dp

/**
 * From the screen's background at the start edge, under the text, to the art itself (the art itself
 * isn't mirrored). It stays dark under the whole text column (the first [BACKDROP_TEXT_WIDTH]) and
 * clears only past it: fading out from the art's edge left the synopsis's line ends on the bright
 * middle of a backdrop at under 2:1. At least
 * 0.9 of the background stays under the quiet facts line and 0.7 under the synopsis's last words,
 * enough for 4.5:1 on a white backdrop.
 */
private val AcrossFade = arrayOf(
    0.3f to SetteeColors.Background,
    0.42f to SetteeColors.Background.copy(alpha = 0.9f),
    0.55f to SetteeColors.Background.copy(alpha = 0.72f),
    0.85f to Color.Transparent,
)

/** Into the background under the art, where the rows start. */
private val DownFade = Brush.verticalGradient(0.5f to Color.Transparent, 1f to SetteeColors.Background)
