/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.test.core.app.ApplicationProvider
import app.opentv.pairing.PairingPage
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The phone's setup page is worded in the TV's language, as the TV's own screens are (#807). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PairingPageTest {

    private val resources = ApplicationProvider.getApplicationContext<android.content.Context>().resources
    private val text: (Int) -> String = { resources.getString(it) }

    @Test
    @Config(qualifiers = "+de")
    fun `on a German TV, the phone's form is German, its title and privacy note included`() {
        val page = PairingPage.form(token = "t", text = text, error = null)

        assertThat(page).contains("<title>Settee einrichten</title>")
        assertThat(page).contains("<h1>Settee einrichten</h1>")
        assertThat(page).contains(
            "Diese Seite kommt von deinem Fernseher, über dein eigenes Netzwerk. Was du eingibst, " +
                "geht direkt dorthin und nirgendwo sonst hin. Settee hat keine Konten und keinen eigenen Server.",
        )
        assertThat(page).doesNotContain("nowhere else")
    }

}
