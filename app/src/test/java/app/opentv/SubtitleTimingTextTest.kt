/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.ui.vod.timingSeconds
import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

/** How far a downloaded subtitle has been moved, as the Timing row says it. */
class SubtitleTimingTextTest {

    @Test
    fun `the timing is signed, to a tenth of a second, with the language's own decimal mark`() {
        assertThat(timingSeconds(300, Locale.UK)).isEqualTo("+0.3")
        assertThat(timingSeconds(-1200, Locale.UK)).isEqualTo("−1.2")
        assertThat(timingSeconds(40, Locale.UK)).isEqualTo("0.0")
        assertThat(timingSeconds(300, Locale.GERMANY)).isEqualTo("+0,3")
        assertThat(timingSeconds(-12_500, Locale.FRANCE)).isEqualTo("−12,5")
    }
}
