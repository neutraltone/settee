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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import app.opentv.data.repo.TitleLogosAhead
import app.opentv.data.repo.TitleRef
import app.opentv.data.repo.chooseTitleLogo
import app.opentv.data.repo.ref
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Title Logos as the Heroes get them: whether one is ready to draw at this moment, getting one ready for the
 * next time its title's Hero shows, choosing one ahead of any Hero, and loading a chosen one from the disk
 * just before a Hero may need it.
 */
interface TitleLogos {
    /** [subject]'s chosen logo, if it's in memory to draw in this very frame; null otherwise. */
    fun ready(subject: TitleLogoSubject): ImageBitmap?

    /** Chooses [subject]'s logo if no Hero has yet, remembering the choice, and loads it into memory. */
    suspend fun prepare(subject: TitleLogoSubject)

    /**
     * Loads [subject]'s chosen logo into memory from the disk, never the network, for a Hero about to show
     * it: its card has the Highlight, or it's playing. Nothing for a title whose logo hasn't been chosen.
     */
    suspend fun promote(subject: TitleLogoSubject)

    /** Chooses [subject]'s logo if none has been, remembering the choice, with nothing loaded into memory. */
    suspend fun chooseAhead(subject: TitleLogoSubject)

    /** [titles] are [row]'s cards, as loaded: the first few are worth choosing ahead ([TitleLogosAhead]). */
    fun offerRow(row: String, titles: List<TitleRef>)

    /** No logos: every Hero shows the written title. What a screen has outside the app, as in most tests. */
    object None : TitleLogos {
        override fun ready(subject: TitleLogoSubject): ImageBitmap? = null

        override suspend fun prepare(subject: TitleLogoSubject) = Unit

        override suspend fun promote(subject: TitleLogoSubject) = Unit

        override suspend fun chooseAhead(subject: TitleLogoSubject) = Unit

        override fun offerRow(row: String, titles: List<TitleRef>) = Unit
    }
}

/** The Heroes' [TitleLogos]; the app provides [CoilTitleLogos], through [ProvideTitleLogos]. */
val LocalTitleLogos = staticCompositionLocalOf<TitleLogos> { TitleLogos.None }

/**
 * Promotes the Title Logo of the title whose card has the Highlight ([TitleLogos.promote]), so its Hero finds
 * it in memory: the Listings' as the new name fades in, Details' on their first frame. One at a time: the
 * Highlight moving to another card gives up on the last one's, so moving along a row doesn't queue a decode
 * for each card it passes.
 */
class TitleLogoPromotion(private val logos: TitleLogos, private val scope: CoroutineScope) {
    private var promoting: TitleRef? = null
    private var job: Job? = null

    /** [subject]'s card has taken the Highlight. */
    fun highlighted(subject: TitleLogoSubject) {
        // The same card again only while it's still loading: back on screen, its logo may have been let go.
        if (subject.ref == promoting && job?.isActive == true) return
        job?.cancel()
        promoting = subject.ref
        job = scope.launch { logos.promote(subject) }
    }
}

/** The cards' [TitleLogoPromotion]; none outside [ProvideTitleLogos], as in most tests. */
val LocalTitleLogoPromotion = staticCompositionLocalOf<TitleLogoPromotion?> { null }

/** [titles] are [row]'s cards, as loaded, the first few worth choosing the logos of ahead of any Hero. */
@Composable
internal fun ChoosesAhead(row: String, titles: List<TitleRef>) {
    val logos = LocalTitleLogos.current
    LaunchedEffect(logos, row, titles) { logos.offerRow(row, titles) }
}

/** Gives what's in [content] [logos] for its Heroes, and promotes the logos of the cards it highlights. */
@Composable
fun ProvideTitleLogos(logos: TitleLogos, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val promotion = remember(logos, scope) { TitleLogoPromotion(logos, scope) }
    CompositionLocalProvider(
        LocalTitleLogos provides logos,
        LocalTitleLogoPromotion provides promotion,
        content = content,
    )
}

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
 * ([MemoryCache.Key]): the things that can be read without waiting. One for the process
 * ([app.opentv.core.ServiceLocator]), since logos are chosen ahead with no screen open.
 */
class CoilTitleLogos(
    private val context: Context,
    private val loader: () -> ImageLoader,
    private val memory: TitleLogoMemory = TitleLogoMemory.shared,
    /** A title's row as stored, for a promotion handed only its id; null if it's gone. */
    private val stored: suspend (TitleKind, Long) -> TitleLogoSubject? = { _, _ -> null },
    /** Hands a row's cards to the titles chosen ahead ([TitleLogosAhead.offer]). */
    private val offer: (row: String, titles: List<TitleRef>) -> Unit = { _, _ -> },
    /** Saves a Hero's choice on the title's row ([app.opentv.data.repo.CatalogRepository.saveTitleLogoChoice]). */
    private val save: suspend (TitleLogoSubject, TitleLogoChoice) -> Unit,
) : TitleLogos {

    /**
     * The logo chosen, drawn or got ready for each title since Settee started, by title. A title handed to
     * Details by a card or Home's saved rows carries no logo fields, and without this its Details would show
     * the written title even with its logo in memory from the Listings' Hero. Only paths, not pictures, so
     * it's no cache of its own; [forget] empties it when the language in use changes.
     */
    private val known = java.util.concurrent.ConcurrentHashMap<TitleRef, String>()

    /** Counts [forget]s, so a choice that was under way during one isn't kept: it's the old language's. */
    private val language = java.util.concurrent.atomic.AtomicInteger()

    /** Lets go of every choice known, as the stored ones are cleared for another language. */
    fun forget() {
        language.incrementAndGet()
        known.clear()
    }

    /** Knows [subject]'s logo is [path], unless the language changed since [since]. */
    private fun know(subject: TitleLogoSubject, path: String, since: Int) {
        if (language.get() == since) known[subject.ref] = path
    }

    override fun ready(subject: TitleLogoSubject): ImageBitmap? =
        (subject.chosen ?: known[subject.ref])?.takeIf { it.isNotEmpty() }
            ?.let { memory.logoAt(titleLogoUrl(it), loader()) }

    override suspend fun prepare(subject: TitleLogoSubject) {
        val since = language.get()
        val chosen = (subject.chosen ?: choose(subject))?.takeIf { it.isNotEmpty() } ?: return
        know(subject, chosen, since)
        load(chosen, fromNetwork = true)
    }

    override suspend fun promote(subject: TitleLogoSubject) {
        val since = language.get()
        val chosen = subject.chosen ?: known[subject.ref] ?: stored(subject.kind, subject.id)?.chosen
        if (chosen.isNullOrEmpty()) return
        know(subject, chosen, since)
        load(chosen, fromNetwork = false)
    }

    override suspend fun chooseAhead(subject: TitleLogoSubject) {
        if (subject.chosen != null) return
        val since = language.get()
        choose(subject)?.takeIf { it.isNotEmpty() }?.let { know(subject, it, since) }
    }

    override fun offerRow(row: String, titles: List<TitleRef>) = offer(row, titles)

    /**
     * Puts the logo at [path] in [memory] as the Heroes draw it, if it isn't there: fitted inside the largest
     * box a Hero gives it, Details' two lines, so it's never drawn larger than it was decoded. Exact, so a PNG
     * smaller than the box is scaled up to it rather than left small; an SVG is drawn at that size in the
     * first place. Only from the disk unless [fromNetwork]: a promotion for a title nobody chose ahead then
     * fails at once, rather than download it while the viewer moves along a row.
     */
    private suspend fun load(path: String, fromNetwork: Boolean) {
        val url = titleLogoUrl(path)
        if (memory.logoAt(url, loader()) != null) return
        val density = context.resources.displayMetrics.density
        // The box HeroTitle fits it in, at the font size in use, since Hero type's lines grow with it.
        val lineHeight = SetteeType.Hero.lineHeight.value * context.resources.configuration.fontScale
        val request = ImageRequest.Builder(context)
            .data(url)
            .memoryCacheKey(url)
            .size((TITLE_LOGO_MAX_WIDTH.value * density).toInt(), (lineHeight * DETAILS_TITLE_LINES * density).toInt())
            .scale(Scale.FIT)
            .precision(Precision.EXACT)
            .networkCachePolicy(if (fromNetwork) CachePolicy.ENABLED else CachePolicy.DISABLED)
            .build()
        val logo = (loader().execute(request) as? SuccessResult)?.drawable?.toBitmap()?.asImageBitmap() ?: return
        memory[url] = logo
    }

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

    private companion object {
        /** Enough pixels to tell light lettering from dark, few enough to decode in a moment. */
        const val LOOK_SIZE_PX = 160
    }
}

/** The logo at [url] if it's here or in [loader]'s memory cache, to draw without waiting; null otherwise. */
private fun TitleLogoMemory.logoAt(url: String, loader: ImageLoader): ImageBitmap? =
    this[url] ?: loader.memoryCache?.get(MemoryCache.Key(url))?.bitmap?.asImageBitmap()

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
