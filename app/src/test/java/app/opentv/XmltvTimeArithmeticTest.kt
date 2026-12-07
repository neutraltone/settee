/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.parser.XmltvParser
import com.google.common.truth.Truth.assertWithMessage
import java.util.Calendar
import java.util.TimeZone
import kotlin.random.Random
import org.junit.Test

/**
 * XMLTV times are worked out with arithmetic, not a `Calendar` per timestamp (#749): a week of a big
 * provider's guide is millions of them. `Calendar` is the reference here, over many generated times in
 * every form the parser accepts, so the arithmetic can't drift from what the guide always showed.
 */
class XmltvTimeArithmeticTest {

    @Test
    fun `matches Calendar over many generated times, offsets included`() {
        val rng = Random(749)
        repeat(TIMES) {
            val year = if (rng.nextInt(10) == 0) rng.nextInt(1900, 1970) else rng.nextInt(1970, 2100)
            val month = rng.nextInt(1, 13)
            // Up to 31 in any month: Calendar rolls 31 February into March, and so must the arithmetic.
            val day = rng.nextInt(1, 32)
            val hour = rng.nextInt(0, 24)
            val minute = rng.nextInt(0, 60)
            val second = rng.nextInt(0, 60)
            val digits = "%04d%02d%02d%02d%02d%02d".format(year, month, day, hour, minute, second)
                .take(listOf(8, 10, 12, 14)[rng.nextInt(4)])
            val offsetMinutes = rng.nextInt(-14 * 60, 14 * 60 + 1)
            val raw = digits + offsetText(rng, offsetMinutes)

            val expected = calendarMillis(digits) - written(raw, offsetMinutes) * 60_000L
            assertWithMessage(raw).that(XmltvParser.parseXmltvTime(raw)).isEqualTo(expected)
        }
    }

    @Test
    fun `leap days and the turn of a year`() {
        for (raw in listOf(
            "20240229120000 +0000",
            "20000229000000",
            "19000301000000",
            "20261231233000 -0130",
            "20270101003000 +0100",
        )) {
            val digits = raw.takeWhile { it.isDigit() }
            val offset = raw.substringAfter(' ', "").let { if (it.isEmpty()) 0 else offsetOf(it) }
            assertWithMessage(raw).that(XmltvParser.parseXmltvTime(raw)).isEqualTo(
                calendarMillis(digits) - offset * 60_000L,
            )
        }
    }

    /** The offset as a guide might write it: `+0100`, `+01:00`, `Z`, `UTC`, or none at all. */
    private fun offsetText(rng: Random, minutes: Int): String {
        val sign = if (minutes < 0) '-' else '+'
        val hhmm = "%02d%02d".format(kotlin.math.abs(minutes) / 60, kotlin.math.abs(minutes) % 60)
        return when (rng.nextInt(6)) {
            0 -> ""
            1 -> " Z"
            2 -> " UTC"
            3 -> " $sign${hhmm.take(2)}:${hhmm.drop(2)}"
            4 -> "$sign$hhmm"
            else -> " $sign$hhmm"
        }
    }

    /** The offset [raw] actually carries: none, or Z/UTC, mean zero. */
    private fun written(raw: String, minutes: Int) = if (raw.last().isDigit() &&
        (raw.contains('+') || raw.contains('-'))
    ) {
        minutes
    } else {
        0
    }

    private fun offsetOf(text: String): Int {
        val sign = if (text.first() == '-') -1 else 1
        val body = text.drop(1).replace(":", "")
        return sign * (body.take(2).toInt() * 60 + body.substring(2, 4).toInt())
    }

    private fun calendarMillis(digits: String): Long {
        fun part(from: Int) = if (digits.length >= from + 2) digits.substring(from, from + 2).toInt() else 0
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        calendar.clear()
        calendar.set(
            digits.take(4).toInt(),
            digits.substring(4, 6).toInt() - 1,
            digits.substring(6, 8).toInt(),
            part(8),
            part(10),
            part(12),
        )
        return calendar.timeInMillis
    }

    private companion object {
        const val TIMES = 20_000
    }
}
