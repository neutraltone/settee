/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.repo.TitleKind
import app.opentv.data.repo.TitleLogoChoice
import app.opentv.data.repo.TitleLogoSubject
import app.opentv.ui.vod.CoilTitleLogos
import app.opentv.ui.vod.TitleLogoMemory
import coil.ImageLoader
import coil.decode.DataSource
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.test.FakeImageLoaderEngine
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The app's Title Logos through Coil: how a logo is looked at, chosen, remembered and loaded for the Hero. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoilTitleLogosTest {

    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** Addresses that fail to load or decode, as an SVG AndroidSVG can't draw does. */
    private val failing = mutableSetOf<String>()

    /** What each address draws as: a logo of one colour. White unless said. */
    private val colours = mutableMapOf<String, Int>()

    private val asked = mutableListOf<String>()

    /** Runs as each request is served: something else happening while a logo downloads. */
    private var duringLoad: (() -> Unit)? = null

    /** Every request the loader was given, in order. */
    private val requests = mutableListOf<ImageRequest>()

    /** Addresses in the disk cache: each one loaded from the network lands there, as with Coil's. */
    private val onDisk = mutableSetOf<String>()

    private val loader = ImageLoader.Builder(context)
        .components {
            add(
                FakeImageLoaderEngine.Builder().default { chain ->
                    val url = chain.request.data.toString()
                    asked += url
                    requests += chain.request
                    duringLoad?.invoke()
                    val offline = chain.request.networkCachePolicy == CachePolicy.DISABLED
                    if (url in failing || offline && url !in onDisk) {
                        ErrorResult(null, chain.request, IllegalStateException("Can't decode"))
                    } else {
                        onDisk += url
                        val logo = Bitmap.createBitmap(60, 10, Bitmap.Config.ARGB_8888)
                        logo.eraseColor(colours[url] ?: Color.WHITE)
                        SuccessResult(BitmapDrawable(context.resources, logo), chain.request, DataSource.NETWORK)
                    }
                }.build(),
            )
        }
        .build()

    private val remembered = mutableListOf<TitleLogoChoice>()

    private val memory = TitleLogoMemory(maxBytes = 4 * 1024 * 1024)

    /** The titles' rows, by id, as a promotion reads one handed over without its logo fields. */
    private val rows = mutableMapOf<Long, TitleLogoSubject>()

    private val logos = CoilTitleLogos(context, { loader }, memory, stored = { _, id -> rows[id] }) { _, choice ->
        remembered += choice
    }

    private fun film(logos: String?, chosen: String? = null) = TitleLogoSubject(TitleKind.MOVIE, 7, logos, chosen)

    @Test
    fun `an SVG that won't decode falls back to the PNG of the same logo, which is remembered and loaded`() =
        runBlocking<Unit> {
            failing += "https://image.tmdb.org/t/p/original/logo.svg"

            logos.prepare(film("/logo.svg"))

            assertThat(remembered).containsExactly(TitleLogoChoice.Chosen("/logo.png"))
            assertThat(asked.last()).isEqualTo("https://image.tmdb.org/t/p/w500/logo.png")
        }

    @Test
    fun `an SVG whose PNG won't load either leaves the written title, to look again next time`() = runBlocking<Unit> {
        failing += "https://image.tmdb.org/t/p/original/logo.svg"
        failing += "https://image.tmdb.org/t/p/w500/logo.png"

        logos.prepare(film("/logo.svg"))

        assertThat(remembered).containsExactly(TitleLogoChoice.Undecided)
        assertThat(logos.ready(film("/logo.svg"))).isNull()
    }

    @Test
    fun `a dark logo first is passed over for the light one after it`() = runBlocking<Unit> {
        colours["https://image.tmdb.org/t/p/original/dark.svg"] = Color.BLACK

        logos.prepare(film("/dark.svg,/light.svg"))

        assertThat(remembered).containsExactly(TitleLogoChoice.Chosen("/light.svg"))
    }

    @Test
    fun `a title handed over without its logo fields is ready once its Heroes have got its logo ready`() =
        runBlocking<Unit> {
            val url = "https://image.tmdb.org/t/p/original/a.svg"
            logos.prepare(film("/a.svg", chosen = "/a.svg"))
            // The fake engine skips Coil's memory cache, so the loaded logo is put there as Coil would.
            val logo = Bitmap.createBitmap(60, 10, Bitmap.Config.ARGB_8888)
            loader.memoryCache!![MemoryCache.Key(url)] = MemoryCache.Value(logo)

            assertThat(logos.ready(film(logos = null))).isNotNull()
            assertThat(logos.ready(film(logos = null).copy(id = 8))).isNull()
        }

    @Test
    fun `a logo got ready stays ready after Coil's memory cache has let it go`() = runBlocking<Unit> {
        // The fake engine never puts what it loads in Coil's memory cache, as backdrops crowding it would.
        logos.prepare(film("/a.svg", chosen = "/a.svg"))
        loader.memoryCache?.clear()

        assertThat(logos.ready(film("/a.svg", chosen = "/a.svg"))).isNotNull()
    }

    @Test
    fun `logos are let go when Settee is told to free memory`() = runBlocking<Unit> {
        logos.prepare(film("/a.svg", chosen = "/a.svg"))

        memory.clear()

        assertThat(logos.ready(film("/a.svg", chosen = "/a.svg"))).isNull()
    }

    @Test
    fun `a title already decided isn't looked at again, and one with no light logo loads nothing`() =
        runBlocking<Unit> {
            logos.prepare(film("/a.svg", chosen = ""))

            assertThat(remembered).isEmpty()
            assertThat(asked).isEmpty()
        }

    @Test
    fun `a title TMDB has no logos for, or hasn't been asked about, has nothing to look at`() = runBlocking<Unit> {
        logos.prepare(film(""))
        logos.prepare(film(null))

        assertThat(remembered).isEmpty()
        assertThat(asked).isEmpty()
    }

    @Test
    fun `a logo chosen ahead is downloaded and remembered, but nothing is decoded into memory`() = runBlocking<Unit> {
        colours[ORIGINAL + "/dark.svg"] = Color.BLACK

        logos.chooseAhead(film("/dark.svg,/light.svg"))

        assertThat(remembered).containsExactly(TitleLogoChoice.Chosen("/light.svg"))
        assertThat(onDisk).contains(ORIGINAL + "/light.svg")
        assertThat(requests.map { it.memoryCachePolicy }.distinct()).containsExactly(CachePolicy.DISABLED)
        assertThat(logos.ready(film("/dark.svg,/light.svg", chosen = "/light.svg"))).isNull()
    }

    @Test
    fun `a chosen logo is promoted from the disk into memory, ready for its Hero`() = runBlocking<Unit> {
        onDisk += ORIGINAL + "/a.svg"

        logos.promote(film("/a.svg", chosen = "/a.svg"))

        assertThat(logos.ready(film("/a.svg", chosen = "/a.svg"))).isNotNull()
        assertThat(requests.map { it.networkCachePolicy }).containsExactly(CachePolicy.DISABLED)
    }

    @Test
    fun `a chosen logo not on the disk isn't fetched to promote it`() = runBlocking<Unit> {
        logos.promote(film("/a.svg", chosen = "/a.svg"))

        assertThat(logos.ready(film("/a.svg", chosen = "/a.svg"))).isNull()
        assertThat(onDisk).isEmpty()
    }

    @Test
    fun `a title handed over by id is promoted by the choice on its row`() = runBlocking<Unit> {
        onDisk += ORIGINAL + "/a.svg"
        rows[7] = film("/a.svg", chosen = "/a.svg")

        logos.promote(film(logos = null))

        assertThat(logos.ready(film(logos = null))).isNotNull()
    }

    @Test
    fun `a title not yet chosen costs nothing to promote, and isn't chosen by it`() = runBlocking<Unit> {
        rows[7] = film("/a.svg")

        logos.promote(film("/a.svg"))
        logos.promote(film(logos = null))

        assertThat(requests).isEmpty()
        assertThat(remembered).isEmpty()
    }

    @Test
    fun `a choice made while the language changed isn't kept for the new language's titles`() = runBlocking<Unit> {
        onDisk += ORIGINAL + "/a.svg"
        // The language changes while the old logo is being looked at.
        duringLoad = { logos.forget() }

        logos.chooseAhead(film("/a.svg"))
        duringLoad = null
        logos.promote(film(logos = null))

        assertThat(logos.ready(film(logos = null))).isNull()
    }

    private companion object {
        const val ORIGINAL = "https://image.tmdb.org/t/p/original"
    }
}
