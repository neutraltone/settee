/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.opentv.core.ErrorWording
import app.opentv.core.TestOutcomeWording
import app.opentv.data.repo.TestOutcome
import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What Test connection says when the details work, in the app's language rather than in code. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB", application = android.app.Application::class)
class TestOutcomeWordingTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val locale = Locale.getDefault()

    // Midday UTC, so it's the 31st in every time zone a test machine might be in.
    private val newYearsEve2026 = 1_798_718_400_000L

    @After
    fun restore() = Locale.setDefault(locale)

    /** Wording with the app in [language], as Settings > Language saves it. */
    private fun wording(language: String): TestOutcomeWording {
        context.getSharedPreferences("opentv_settings", android.content.Context.MODE_PRIVATE)
            .edit().putString("language_tag", language).commit()
        return ErrorWording(context, onTelevision = true).tests
    }

    @Test
    fun `an Xtream login's account is worded in the app's language, its expiry too`() {
        val account = TestOutcome.Xtream(username = "u", maxConnections = 2, expiresAtMillis = newYearsEve2026)

        val said = wording("de").of(account)

        assertThat(said).isEqualTo(
            "Deine Anmeldung funktioniert. Angemeldet als u. Schau auf 2 Bildschirmen gleichzeitig. " +
                "Dein Abo läuft bis 31.12.2026.",
        )
    }

    @Test
    fun `an account that says less leaves out what it didn't say, and one screen is singular`() {
        val said = wording("en-GB").of(TestOutcome.Xtream(username = null, maxConnections = 1, expiresAtMillis = null))

        assertThat(said).isEqualTo("Your login works. Watch on 1 screen at a time.")
    }

    @Test
    fun `a portal or playlist that passes never says its channels are loading, since Test loads none`() {
        val said = listOf(TestOutcome.StalkerAccepted, TestOutcome.PlaylistFound).map(wording("en-GB")::of)

        assertThat(said).containsExactly(
            "Your portal accepted the MAC address.",
            "Found your playlist. Save to load its channels.",
        ).inOrder()
    }
}
