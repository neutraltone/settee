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
import coil.request.ErrorResult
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

    private val loader = ImageLoader.Builder(context)
        .components {
            add(
                FakeImageLoaderEngine.Builder().default { chain ->
                    val url = chain.request.data.toString()
                    asked += url
                    if (url in failing) {
                        ErrorResult(null, chain.request, IllegalStateException("Can't decode"))
                    } else {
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

    private val logos = CoilTitleLogos(context, { loader }, memory) { _, choice -> remembered += choice }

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
}
