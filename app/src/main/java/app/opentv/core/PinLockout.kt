/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

/**
 * What wrong parental PINs have added up to (#503): [wrongPins] in a row since the last wait, how many
 * [waits] there have been, and when the latest ends. Every [WRONG_PINS_PER_WAIT]th wrong PIN starts a
 * wait, a minute and then double the last, up to [MAX_WAIT_MILLIS]. [AppSettings] keeps it, so a
 * restart doesn't cut a wait short.
 */
data class PinLockout(val wrongPins: Int = 0, val waits: Int = 0, val waitEndsAt: Long = 0L) {

    /** When the wait ends, if one is running at [now]. */
    fun waitRunningUntil(now: Long): Long? = waitEndsAt.takeIf { it > now }

    /** After one more wrong PIN at [now]. */
    fun afterWrongPin(now: Long): PinLockout {
        val wrong = wrongPins + 1
        if (wrong < WRONG_PINS_PER_WAIT) return copy(wrongPins = wrong)
        // Shifted no further than an hour's worth needs, so a long run of waits can't overflow.
        val wait = minOf(FIRST_WAIT_MILLIS shl minOf(waits, MAX_DOUBLINGS), MAX_WAIT_MILLIS)
        return PinLockout(wrongPins = 0, waits = waits + 1, waitEndsAt = now + wait)
    }

    companion object {
        val NONE = PinLockout()
        const val WRONG_PINS_PER_WAIT = 5
        private const val FIRST_WAIT_MILLIS = 60_000L
        const val MAX_WAIT_MILLIS = 60 * 60_000L
        private const val MAX_DOUBLINGS = 6
    }
}

/** What [AppSettings.checkPin] made of a PIN. */
sealed interface PinCheck {
    data object Right : PinCheck
    data object Wrong : PinCheck

    /** Too many wrong PINs: none is checked until [untilMillis]. */
    data class Waiting(val untilMillis: Long) : PinCheck
}
