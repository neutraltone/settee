/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.opentv.data.repo.LogoLook
import app.opentv.data.repo.TitleKind
import app.opentv.data.repo.TitleLogoChoice
import app.opentv.data.repo.TitleLogoSubject
import app.opentv.data.repo.chooseTitleLogo
import app.opentv.data.repo.splitTitleLogos
import app.opentv.data.repo.titleLogoUrl
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import coil.ImageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale

/**
 * Title Logos as the Heroes get them: whether one is ready to draw at this moment, and getting one ready
 * for the next time its title's Hero shows.
 */
interface TitleLogos {
    /** [subject]'s chosen logo, if it's in memory to draw in this very frame; null otherwise. */
    fun ready(subject: TitleLogoSubject): ImageBitmap?

    /** Chooses [subject]'s logo if no Hero has yet, remembering the choice, and loads it into memory. */
    suspend fun prepare(subject: TitleLogoSubject)

    /** No logos: every Hero shows the written title. What a screen has outside the app, as in most tests. */
    object None : TitleLogos {
        override fun ready(subject: TitleLogoSubject): ImageBitmap? = null

        override suspend fun prepare(subject: TitleLogoSubject) = Unit
    }
}

/** The Heroes' [TitleLogos]; the app provides [CoilTitleLogos]. */
val LocalTitleLogos = staticCompositionLocalOf<TitleLogos> { TitleLogos.None }

/**
 * The Title Logos got ready lately, as drawn, by address: at most [maxBytes] of them, the least recently
 * used let go first. Coil's own memory cache is about 19 MB on a 1 GB Stick, and a dozen backdrops pushed a
 * logo out of it between two visits to its title, so the Listings showed written titles nearly every time.
 * The logos themselves are small, and here they outlast the backdrops. One for the process, emptied with
 * Coil's when Settee goes out of sight ([app.opentv.OpenTvApp.onTrimMemory]).
 */
class TitleLogoMemory(maxBytes: Int) {
    private val logos = object : LruCache<String, ImageBitmap>(maxBytes) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.asAndroidBitmap().allocationByteCount
    }

    operator fun get(url: String): ImageBitmap? = logos.get(url)

    operator fun set(url: String, logo: ImageBitmap) {
        logos.put(url, logo)
    }

    fun clear() = logos.evictAll()

    companion object {
        /**
         * Settee's. 6 MB holds the last 15 or so logos: a 6:1 wordmark decoded for Details' box is about
         * 600 KB, a stacked logo nearer 170 KB.
         */
        val shared = TitleLogoMemory(maxBytes = 6 * 1024 * 1024)
    }
}

/**
 * [TitleLogos] through the app's Coil loader, so logos share its disk cache rather than having one of their
 * own. A logo counts as ready when it's in [memory], or Coil's memory cache, under its address
 * ([MemoryCache.Key]): the things that can be read without waiting.
 */
class CoilTitleLogos(
    private val context: Context,
    private val loader: () -> ImageLoader,
    private val memory: TitleLogoMemory = TitleLogoMemory.shared,
    /** Saves a Hero's choice on the title's row ([app.opentv.data.repo.CatalogRepository.saveTitleLogoChoice]). */
    private val save: suspend (TitleLogoSubject, TitleLogoChoice) -> Unit,
) : TitleLogos {

    /**
     * The logo each title's Heroes have drawn or got ready since this screen was made, by title. A title
     * handed to Details by a card or Home's saved rows carries no logo fields, and without this its Details
     * would show the written title even with its logo in memory from the Listings' Hero. Only paths, not
     * pictures, so it's no cache of its own; it goes with the activity, which a language change remakes.
     */
    private val known = java.util.concurrent.ConcurrentHashMap<Pair<TitleKind, Long>, String>()

    override fun ready(subject: TitleLogoSubject): ImageBitmap? =
        (subject.chosen ?: known[subject.kind to subject.id])?.takeIf { it.isNotEmpty() }
            ?.let { inMemory(titleLogoUrl(it)) }

    override suspend fun prepare(subject: TitleLogoSubject) {
        val chosen = (subject.chosen ?: choose(subject))?.takeIf { it.isNotEmpty() } ?: return
        known[subject.kind to subject.id] = chosen
        val url = titleLogoUrl(chosen)
        val logo = inMemory(url)
            ?: (loader().execute(drawn(url)) as? SuccessResult)?.drawable?.toBitmap()?.asImageBitmap()
            ?: return
        memory[url] = logo
    }

    private fun inMemory(url: String): ImageBitmap? =
        memory[url] ?: loader().memoryCache?.get(MemoryCache.Key(url))?.bitmap?.asImageBitmap()

    /** Looks at [subject]'s candidates and remembers what it found: the path to draw, or null for the written title. */
    private suspend fun choose(subject: TitleLogoSubject): String? {
        val candidates = splitTitleLogos(subject.logos)
        if (candidates.isEmpty()) return null
        val choice = chooseTitleLogo(candidates, ::look)
        save(subject, choice)
        return (choice as? TitleLogoChoice.Chosen)?.path
    }

    /**
     * How the logo at [url] looks, from a small copy decoded for the purpose: its pixels have to be readable,
     * which a hardware bitmap's aren't, and it's kept out of the memory cache so it never stands in for the
     * logo drawn full size. The download lands in the disk cache, so drawing it costs no second one.
     */
    private suspend fun look(url: String): LogoLook {
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(LOOK_SIZE_PX)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        val drawable = (loader().execute(request) as? SuccessResult)?.drawable ?: return LogoLook.UNAVAILABLE
        val bitmap = drawable.toBitmap(
            width = drawable.intrinsicWidth.takeIf { it > 0 } ?: LOOK_SIZE_PX,
            height = drawable.intrinsicHeight.takeIf { it > 0 } ?: LOOK_SIZE_PX,
        )
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return if (isLightLogo(pixels)) LogoLook.LIGHT else LogoLook.DARK
    }

    /**
     * The logo at [url] as the Heroes draw it: fitted inside the largest box a Hero gives it, Details' two
     * lines, so it's never drawn larger than it was decoded. Exact, so a PNG smaller than the box is scaled
     * up to it rather than left small; an SVG is drawn at that size in the first place.
     */
    private fun drawn(url: String): ImageRequest {
        val density = context.resources.displayMetrics.density
        // The box HeroTitle fits it in, at the font size in use, since Hero type's lines grow with it.
        val lineHeight = SetteeType.Hero.lineHeight.value * context.resources.configuration.fontScale
        return ImageRequest.Builder(context)
            .data(url)
            .memoryCacheKey(url)
            .size((TITLE_LOGO_MAX_WIDTH.value * density).toInt(), (lineHeight * DETAILS_TITLE_LINES * density).toInt())
            .scale(Scale.FIT)
            .precision(Precision.EXACT)
            .build()
    }

    private companion object {
        /** Enough pixels to tell light lettering from dark, few enough to decode in a moment. */
        const val LOOK_SIZE_PX = 160
    }
}

/**
 * The Title Logo a Hero shows for [subject] on this visit, or null for the written title. Decided once per
 * title, when its Hero first draws its title: a logo still loading then stays away until the next visit,
 * so it never replaces a written title the viewer may be reading. Meanwhile it's chosen and loaded
 * ([TitleLogos.prepare]) for that next visit.
 */
@Composable
internal fun rememberTitleLogo(subject: TitleLogoSubject?): ImageBitmap? {
    val logos = LocalTitleLogos.current
    val shown = remember(logos, subject?.kind, subject?.id) { subject?.let(logos::ready) }
    LaunchedEffect(logos, subject) { subject?.let { logos.prepare(it) } }
    return shown
}

/** A title as a Hero heads it: its written name, and the Title Logo shown in its place, if any. */
@Immutable
internal data class HeroHeading(val title: String, val logo: ImageBitmap?)

/**
 * A Hero's title: [heading]'s Title Logo, fitted inside the box its written title takes ([lines] lines of
 * Hero type, less the room under its last line's letters, and no wider than [TITLE_LOGO_MAX_WIDTH]) whatever
 * its shape, and labelled with the title for TalkBack and VoiceView; else the written title.
 */
@Composable
internal fun HeroTitle(heading: HeroHeading, lines: Int, modifier: Modifier = Modifier) {
    val logo = heading.logo
    if (logo == null) {
        Text(heading.title, SetteeType.Hero, modifier, maxLines = lines)
        return
    }
    val (lineHeight, leading) = with(LocalDensity.current) {
        SetteeType.Hero.lineHeight.toDp().let { it to it - SetteeType.Hero.fontSize.toDp() }
    }
    // A written title's lines leave room under its letters, which the logo, drawn edge to edge, doesn't:
    // fitted into the whole box, it sat tight against the facts line below. So it keeps that room clear.
    Image(
        bitmap = logo,
        contentDescription = heading.title,
        modifier = modifier
            .padding(bottom = leading)
            .sizeIn(maxWidth = TITLE_LOGO_MAX_WIDTH, maxHeight = lineHeight * lines - leading),
        alignment = Alignment.CenterStart,
        contentScale = ContentScale.Fit,
    )
}

/** As wide as a Title Logo gets: about half a 1080p TV's width, as far as the written title usually runs. */
private val TITLE_LOGO_MAX_WIDTH = 480.dp

/** The most lines a Details title takes, and so the tallest box a Title Logo is fitted in. */
internal const val DETAILS_TITLE_LINES = 2
