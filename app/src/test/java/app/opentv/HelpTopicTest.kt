/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.core.ErrorCode
import app.opentv.core.HelpTopic
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.net.URI
import org.junit.Test

/** The addresses Help links to (#297). That the pages exist is the Site job's `check:help`. */
class HelpTopicTest {

    /** The address without the domain, so changing the domain changes no test. */
    private fun page(url: String) = url.removePrefix(HelpTopic.BASE_ADDRESS)

    @Test
    fun `a topic's address is its page in the docs`() {
        assertThat(page(HelpTopic.XTREAM.url)).isEqualTo("/docs/providers/xtream")
        assertThat(page(HelpTopic.SETTINGS.url)).isEqualTo("/docs/settings")
        assertThat(page(HelpTopic.STREMIO.url)).isEqualTo("/docs/providers/stremio")
    }

    @Test
    fun `an error's address is its code's entry on the troubleshooting page`() {
        assertThat(page(HelpTopic.urlFor(ErrorCode.P12))).isEqualTo("/docs/troubleshooting#P12")
    }

    @Test
    fun `an error with no code goes to the top of the troubleshooting page`() {
        assertThat(page(HelpTopic.urlFor(null))).isEqualTo("/docs/troubleshooting")
    }

    @Test
    fun `the base address is https and only a domain`() {
        val base = URI(HelpTopic.BASE_ADDRESS)
        assertThat(base.scheme).isEqualTo("https")
        assertThat(base.host).isNotEmpty()
        assertThat(base.path).isEmpty()
    }

    @Test
    fun `the site's address is written nowhere else in the app`() {
        val host = URI(HelpTopic.BASE_ADDRESS).host
        val files = File("src/main").walk()
            .filter { it.extension in setOf("kt", "xml", "html", "js") && host in it.readText() }
            .map { it.name }
            .toList()
        assertThat(files).containsExactly("HelpTopic.kt")
    }
}
