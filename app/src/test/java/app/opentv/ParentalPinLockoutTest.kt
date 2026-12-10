/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.test.core.app.ApplicationProvider
import app.opentv.core.AppSettings
import app.opentv.core.PinCheck
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Five wrong parental PINs in a row start a wait, doubling each time up to an hour (#503). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ParentalPinLockoutTest {

    private val fileName = "pin-lockout-test"
    private fun settings() = AppSettings.separate(ApplicationProvider.getApplicationContext(), fileName)

    private val start = 1_700_000_000_000L
    private val minute = 60_000L

    private fun AppSettings.wrong(times: Int, now: Long) = repeat(times) { checkPin("0000", now) }

    @Test
    fun `after five wrong PINs even the right one is refused until a minute has passed`() {
        val settings = settings().apply { setPin("1234") }
        settings.wrong(5, start)

        assertThat(settings.checkPin("1234", start + minute - 1)).isEqualTo(PinCheck.Waiting(start + minute))
        assertThat(settings.checkPin("1234", start + minute)).isEqualTo(PinCheck.Right)
    }

    @Test
    fun `the second wait is two minutes, and no wait is ever longer than an hour`() {
        val settings = settings().apply { setPin("1234") }
        settings.wrong(5, start)
        val second = start + minute
        settings.wrong(5, second)
        assertThat(settings.pinWaitRunningUntil(second)).isEqualTo(second + 2 * minute)

        var now = second + 2 * minute
        val waits = (1..20).map {
            settings.wrong(5, now)
            val ends = settings.pinWaitRunningUntil(now)!!
            (ends - now).also { now = ends }
        }
        assertThat(waits.take(5)).containsExactly(4 * minute, 8 * minute, 16 * minute, 32 * minute, 60 * minute)
        assertThat(waits.drop(4).toSet()).containsExactly(60 * minute)
    }

    @Test
    fun `the count and the wait outlast a restart`() {
        settings().apply { setPin("1234") }.wrong(4, start)
        settings().checkPin("0000", start)

        val restarted = settings()
        assertThat(restarted.pinWaitRunningUntil(start)).isEqualTo(start + minute)
        assertThat(restarted.checkPin("1234", start + 1)).isEqualTo(PinCheck.Waiting(start + minute))
    }

    @Test
    fun `four wrong PINs before a restart and one after start a wait`() {
        settings().apply { setPin("1234") }.wrong(4, start)

        val restarted = settings()
        assertThat(restarted.checkPin("0000", start)).isEqualTo(PinCheck.Wrong)
        assertThat(restarted.pinWaitRunningUntil(start)).isEqualTo(start + minute)
    }

    @Test
    fun `the right PIN starts the count and the doubling again`() {
        val settings = settings().apply { setPin("1234") }
        settings.wrong(5, start)
        settings.checkPin("1234", start + minute)

        assertFreshCount(settings, start + minute)
    }

    @Test
    fun `removing the PIN starts the count and the doubling again`() {
        val settings = settings().apply { setPin("1234") }
        settings.wrong(5, start)
        settings.clearPin()
        assertThat(settings.pinWaitRunningUntil(start)).isNull()
        settings.setPin("1234")

        assertFreshCount(settings, start)
    }

    @Test
    fun `setting a new PIN starts the count and the doubling again`() {
        val settings = settings().apply { setPin("1234") }
        settings.wrong(5, start)
        settings.wrong(4, start + minute)
        settings.setPin("5678")

        assertThat(settings.pinWaitRunningUntil(start + minute)).isNull()
        assertFreshCount(settings, start + minute, right = "5678")
    }

    @Test
    fun `setting a new PIN during a wait ends it at once`() {
        val settings = settings().apply { setPin("1234") }
        settings.wrong(5, start)
        settings.setPin("5678")

        assertThat(settings.pinWaitRunningUntil(start + 1)).isNull()
        assertThat(settings.checkPin("5678", start + 1)).isEqualTo(PinCheck.Right)
    }

    @Test
    fun `PINs typed during a wait are neither checked nor counted`() {
        val settings = settings().apply { setPin("1234") }
        settings.wrong(5, start)
        repeat(10) { assertThat(settings.checkPin("0000", start + 1)).isInstanceOf(PinCheck.Waiting::class.java) }

        // Had those counted, two more waits would have started; four wrong PINs now start none.
        settings.wrong(4, start + minute)
        assertThat(settings.pinWaitRunningUntil(start + minute)).isNull()
    }

    /** Four wrong PINs start no wait, and a fifth starts one of a minute, not a doubled one. */
    private fun assertFreshCount(settings: AppSettings, now: Long, right: String = "1234") {
        settings.wrong(4, now)
        assertThat(settings.pinWaitRunningUntil(now)).isNull()
        assertThat(settings.checkPin(right, now)).isEqualTo(PinCheck.Right)
        settings.wrong(5, now)
        assertThat(settings.pinWaitRunningUntil(now)).isEqualTo(now + minute)
    }
}
