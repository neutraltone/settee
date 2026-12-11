/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.repo.LogoLook
import app.opentv.data.repo.TitleLogoChoice
import app.opentv.data.repo.chooseTitleLogo
import app.opentv.data.repo.isLightLogo
import app.opentv.data.repo.titleLogoLanguage
import com.google.common.truth.Truth.assertThat
import java.util.Locale
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Which of a title's Title Logos its Hero uses: the first light one, in TMDB's order, an SVG falling back to
 * the PNG of the same logo, and the written title when none is light.
 */
class TitleLogoChoiceTest {

    /** Each URL's look, as the Hero would see it once loaded; any other URL fails to load. */
    private fun looks(vararg looks: Pair<String, LogoLook>): suspend (String) -> LogoLook {
        val known = looks.toMap()
        return { url -> known[url] ?: LogoLook.UNAVAILABLE }
    }

    @Test
    fun `the first light logo is chosen`() = runTest {
        val choice = chooseTitleLogo(
            listOf("/one.svg", "/two.svg"),
            looks(svg("one") to LogoLook.LIGHT, svg("two") to LogoLook.LIGHT),
        )

        assertThat(choice).isEqualTo(TitleLogoChoice.Chosen("/one.svg"))
    }

    @Test
    fun `a dark logo is passed over for a light one, even when TMDB puts it first`() = runTest {
        val choice = chooseTitleLogo(
            listOf("/dark.png", "/light.png"),
            looks(png("dark") to LogoLook.DARK, png("light") to LogoLook.LIGHT),
        )

        assertThat(choice).isEqualTo(TitleLogoChoice.Chosen("/light.png"))
    }

    @Test
    fun `with every logo dark the written title is kept, and that's remembered`() = runTest {
        val choice = chooseTitleLogo(
            listOf("/a.svg", "/b.png"),
            looks(svg("a") to LogoLook.DARK, png("b") to LogoLook.DARK),
        )

        assertThat(choice).isEqualTo(TitleLogoChoice.NoneSuitable)
    }

    @Test
    fun `no logos at all is the written title`() = runTest {
        assertThat(chooseTitleLogo(emptyList(), looks())).isEqualTo(TitleLogoChoice.NoneSuitable)
    }

    @Test
    fun `an SVG that won't draw falls back to the PNG of the same logo`() = runTest {
        val choice = chooseTitleLogo(listOf("/logo.svg"), looks(png("logo") to LogoLook.LIGHT))

        assertThat(choice).isEqualTo(TitleLogoChoice.Chosen("/logo.png"))
    }

    @Test
    fun `an SVG whose PNG won't draw either is the written title, asked again next time`() = runTest {
        val asked = mutableListOf<String>()

        val choice = chooseTitleLogo(listOf("/logo.svg")) { url -> LogoLook.UNAVAILABLE.also { asked += url } }

        assertThat(asked).containsExactly(svg("logo"), png("logo")).inOrder()
        assertThat(choice).isEqualTo(TitleLogoChoice.Undecided)
    }

    @Test
    fun `a logo that couldn't load before a light one is passed over, and the light one chosen`() = runTest {
        val choice = chooseTitleLogo(listOf("/gone.png", "/light.png"), looks(png("light") to LogoLook.LIGHT))

        assertThat(choice).isEqualTo(TitleLogoChoice.Chosen("/light.png"))
    }

    @Test
    fun `dark logos and one that couldn't load aren't remembered as none`() = runTest {
        val choice = chooseTitleLogo(listOf("/dark.png", "/gone.png"), looks(png("dark") to LogoLook.DARK))

        assertThat(choice).isEqualTo(TitleLogoChoice.Undecided)
    }

    @Test
    fun `white lettering is light`() {
        assertThat(isLightLogo(lettering(WHITE))).isTrue()
    }

    @Test
    fun `black lettering is dark`() {
        assertThat(isLightLogo(lettering(BLACK))).isFalse()
    }

    @Test
    fun `navy lettering is dark and gold lettering light`() {
        assertThat(isLightLogo(lettering(0xFF1B2A4A.toInt()))).isFalse()
        assertThat(isLightLogo(lettering(0xFFE8B730.toInt()))).isTrue()
    }

    @Test
    fun `only the lettering counts, not the clear space round it`() {
        // Mostly see-through, as a wordmark is: the clear pixels' own colour (black) mustn't darken it.
        val pixels = IntArray(100) { if (it < 10) WHITE else CLEAR_BLACK }

        assertThat(isLightLogo(pixels)).isTrue()
    }

    @Test
    fun `white lettering with a black outline is light`() {
        val pixels = IntArray(10) { if (it < 7) WHITE else BLACK }

        assertThat(isLightLogo(pixels)).isTrue()
    }

    @Test
    fun `a logo with nothing visible in it is dark`() {
        assertThat(isLightLogo(IntArray(10) { CLEAR_BLACK })).isFalse()
        assertThat(isLightLogo(IntArray(0))).isFalse()
    }

    @Test
    fun `logos are in the app's language, or the device's when it follows the device`() {
        assertThat(titleLogoLanguage("de", Locale.FRANCE)).isEqualTo("de")
        assertThat(titleLogoLanguage("pt-BR", Locale.FRANCE)).isEqualTo("pt")
        assertThat(titleLogoLanguage("", Locale.FRANCE)).isEqualTo("fr")
        assertThat(titleLogoLanguage("", Locale.forLanguageTag("he-IL"))).isEqualTo("he")
    }

    private fun lettering(colour: Int) = IntArray(16) { if (it % 2 == 0) colour else CLEAR_BLACK }

    private fun svg(name: String) = "https://image.tmdb.org/t/p/original/$name.svg"

    private fun png(name: String) = "https://image.tmdb.org/t/p/w500/$name.png"

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
        const val CLEAR_BLACK = 0x00000000
    }
}
