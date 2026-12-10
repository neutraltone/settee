/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.parser

import android.util.Xml
import app.opentv.data.model.Programme
import java.io.IOException
import java.io.InputStream
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** What should have been a guide opened as something else: a web page, plain text, JSON. */
class NotAGuideException(why: String, cause: Throwable? = null) : IOException("Not XMLTV: $why", cause)

/**
 * Streaming XMLTV guide parser.
 *
 * Two properties matter more than anything else here, because between them they account
 * for most of the "my EPG is broken" reports that plague IPTV players:
 *
 * 1. **It streams.** Programmes are emitted to a callback as they are parsed rather than
 *    accumulated into a list. A week of guide data for 5,000 channels is comfortably
 *    150 MB of XML and several million programmes; nothing about that fits in the heap
 *    of a £30 TV stick. The caller batches into the database as they arrive.
 *
 * 2. **Times are parsed to UTC, correctly.** XMLTV timestamps look like
 *    `20260727183000 +0100`. The offset is frequently *not* the device's offset, and is
 *    sometimes absent entirely. Getting this wrong shifts the whole guide by hours —
 *    the single most-reported EPG bug in this category of app. We normalise to epoch
 *    millis at parse time and never store anything else.
 */
object XmltvParser {

    /** Result of a parse run, for logging and for surfacing honest errors to the user. */
    data class Stats(val channelCount: Int, val programmeCount: Int, val skippedProgrammes: Int)

    /**
     * @param onChannelAlias called with (channelId, displayName) for each `<channel>` element.
     * @param onProgramme called for each successfully parsed `<programme>`.
     *
     * [onProgramme] is a suspending callback, and this function is therefore suspending too.
     * That is deliberate: the whole point of streaming programmes out one at a time is that the
     * caller writes them to the database as they arrive, and Room's DAO methods suspend. A
     * plain callback would force the caller into either `runBlocking` on every batch or
     * buffering the entire guide in memory — and a week of data for a large provider is
     * comfortably 150 MB of XML, which is exactly what this design exists to avoid.
     *
     * The XML reading itself is blocking, so call this from a coroutine on an IO dispatcher.
     */
    suspend fun parse(
        input: InputStream,
        feedId: Long,
        onChannelAlias: (id: String, displayName: String?) -> Unit = { _, _ -> },
        onProgramme: suspend (Programme) -> Unit,
    ): Stats {
        var channelCount = 0
        var programmeCount = 0
        var skipped = 0
        val openEnds = OpenEnds { programme ->
            programmeCount++
            onProgramme(programme)
        }

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        // Strict about structure, lenient about entities: see LenientEntityStream (#347).
        parser.setInput(LenientEntityStream(input), null)

        var event = openRoot(parser)
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "channel" -> {
                        val id = parser.getAttributeValue(null, "id")
                        val displayName = readChannelDisplayName(parser)
                        if (!id.isNullOrBlank()) {
                            channelCount++
                            onChannelAlias(id, displayName)
                        }
                    }

                    "programme" -> {
                        val programme = readProgramme(parser, feedId)
                        if (programme == null) skipped++ else openEnds.add(programme)
                    }
                }
            }
            event = parser.next()
        }
        openEnds.flush()

        return Stats(channelCount, programmeCount, skipped)
    }

    /**
     * Reads up to the document's root and returns its event, refusing anything that isn't `<tv>`. A
     * web page where the guide should be (an expired share link, a Wi-Fi sign-in page) would otherwise
     * read as a guide with nothing in it, or, as plain text or sloppy HTML, as one that broke off: both
     * worded as if trying again could help (#471). Past the root, a broken document is a guide cut off.
     */
    private fun openRoot(parser: XmlPullParser): Int {
        val event = try {
            var next = parser.eventType
            while (next != XmlPullParser.START_TAG && next != XmlPullParser.END_DOCUMENT) next = parser.next()
            next
        } catch (e: XmlPullParserException) {
            throw NotAGuideException("not XML before its first element", e)
        }
        val root = if (event == XmlPullParser.START_TAG) parser.name else null
        if (root != "tv") throw NotAGuideException("the document's root is ${root?.let { "<$it>" } ?: "missing"}")
        return event
    }

    private fun readChannelDisplayName(parser: XmlPullParser): String? {
        var displayName: String? = null
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    if (parser.name == "display-name" && displayName == null) {
                        displayName = parser.nextText().trim().takeIf { it.isNotEmpty() }
                        depth--
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> return displayName
            }
        }
        return displayName
    }

    private fun readProgramme(parser: XmlPullParser, feedId: Long): Programme? {
        val channelId = parser.getAttributeValue(null, "channel")
        val start = parseXmltvTime(parser.getAttributeValue(null, "start"))
        val stop = parseXmltvTime(parser.getAttributeValue(null, "stop"))

        var title: String? = null
        var description: String? = null
        var category: String? = null
        var iconUrl: String? = null
        var season: Int? = null
        var episode: Int? = null

        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    depth++
                    when (parser.name) {
                        "title" -> {
                            if (title == null) {
                                title = parser.nextText().trim()
                                depth--
                            }
                        }
                        "desc" -> {
                            if (description == null) {
                                description = parser.nextText().trim()
                                depth--
                            }
                        }
                        "category" -> {
                            if (category == null) {
                                category = parser.nextText().trim()
                                depth--
                            }
                        }
                        "icon" -> {
                            if (iconUrl == null) iconUrl = parser.getAttributeValue(null, "src")
                        }
                        "episode-num" -> {
                            val system = parser.getAttributeValue(null, "system")
                            val value = parser.nextText().trim()
                            depth--
                            if (system == "xmltv_ns") {
                                val parts = value.split('.')
                                // xmltv_ns is zero-based and may use "1/2" for part numbering.
                                season = parts.getOrNull(0)
                                    ?.substringBefore('/')?.trim()?.toIntOrNull()?.plus(1)
                                episode = parts.getOrNull(1)
                                    ?.substringBefore('/')?.trim()?.toIntOrNull()?.plus(1)
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> depth = 0
            }
        }

        // A programme with no channel, no start, or a nonsensical span is not recoverable. One with no
        // stop is [OPEN_END] until parse() finds where the next on its channel starts.
        if (channelId.isNullOrBlank() || start == null) return null
        val end = stop ?: OPEN_END
        if (stop != null && end <= start) return null

        return Programme(
            feedId = feedId,
            epgChannelId = channelId,
            startUtcMillis = start,
            endUtcMillis = end,
            title = title?.takeIf { it.isNotEmpty() } ?: UNTITLED,
            description = description?.takeIf { it.isNotEmpty() },
            category = category?.takeIf { it.isNotEmpty() },
            season = season,
            episode = episode,
            iconUrl = iconUrl?.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * Hands each programme to [emit], except that one with no stop ends where the next on its channel
     * starts (#505), so it waits here for that one: at most one per channel, never the guide, and only
     * those that came without a stop. [flush] gives the rest the default once the guide ends.
     */
    private class OpenEnds(private val emit: suspend (Programme) -> Unit) {
        private val open = HashMap<String, Programme>()

        suspend fun add(programme: Programme) {
            val channel = programme.epgChannelId
            val waiting = open[channel]
            if (waiting != null && programme.startUtcMillis > waiting.startUtcMillis) {
                open.remove(channel)
                emit(waiting.copy(endUtcMillis = programme.startUtcMillis))
            }
            // Still waiting, it starts no earlier than this one: a guide out of order.
            val later = open[channel]
            when {
                programme.endUtcMillis != OPEN_END -> emit(programme)
                later == null -> open[channel] = programme
                // Ended where the later one starts, so the two can't overlap.
                later.startUtcMillis > programme.startUtcMillis ->
                    emit(programme.copy(endUtcMillis = later.startUtcMillis))
                // The same start twice: nothing to end it by.
                else -> emit(programme.withDefaultEnd())
            }
        }

        suspend fun flush() = open.values.forEach { emit(it.withDefaultEnd()) }
    }

    private fun Programme.withDefaultEnd() = copy(endUtcMillis = startUtcMillis + DEFAULT_DURATION_MILLIS)

    /**
     * Parses an XMLTV timestamp to epoch millis (UTC).
     *
     * Accepts `YYYYMMDDHHMMSS`, `YYYYMMDDHHMM`, `YYYYMMDDHH`, `YYYYMMDD`, each optionally
     * followed by whitespace and a `+HHMM` / `-HHMM` offset. When the offset is missing the
     * value is interpreted as UTC — guessing the device's zone instead is what silently
     * shifts guides for users who travel or run a VPN.
     */
    @Suppress("MagicNumber") // the XMLTV layout's field widths and positions, and the calendar's own
    fun parseXmltvTime(raw: String?): Long? {
        // Read in place, with no substrings and no Calendar: a big provider's week of guide is millions
        // of these, and a Calendar for each was over a fifth of the parse (#749).
        val text = raw.orEmpty()
        var at = 0
        while (at < text.length && text[at].isWhitespace()) at++
        val first = at
        while (at < text.length && text[at] in '0'..'9') at++
        val digitCount = at - first
        while (at < text.length && text[at].isWhitespace()) at++

        return if (digitCount < 8) {
            null
        } else {
            val year = text.number(first, 4)
            val month = text.number(first + 4, 2)
            val day = text.number(first + 6, 2)
            val hour = if (digitCount >= 10) text.number(first + 8, 2) else 0
            val minute = if (digitCount >= 12) text.number(first + 10, 2) else 0
            val second = if (digitCount >= 14) text.number(first + 12, 2) else 0

            // Out-of-range months and days roll over, as Calendar's lenient fields always did.
            val months = year * 12L + (month - 1)
            val firstOfMonth = daysFromCivil(Math.floorDiv(months, 12L), Math.floorMod(months, 12L).toInt() + 1)
            val seconds = (firstOfMonth + day - 1) * SECONDS_PER_DAY + hour * 3_600L + minute * 60L + second
            (seconds - text.offsetAt(at) * 60L) * 1_000L
        }
    }

    private fun String.number(from: Int, count: Int): Int {
        var value = 0
        for (i in from until from + count) value = value * 10 + (this[i] - '0')
        return value
    }

    /**
     * Minutes east of UTC from a `+0100` / `-0530` / `+01:00` offset starting at [at], or a `+01` / `-05`
     * of whole hours, which some guides write (#505). Anything else, `Z` and `UTC` included, or nothing
     * at all, is zero.
     */
    @Suppress("MagicNumber")
    private fun String.offsetAt(at: Int): Int {
        val sign = when (getOrNull(at)) {
            '+' -> 1
            '-' -> -1
            else -> 0
        }
        var value = 0
        var read = 0
        var i = at + 1
        while (sign != 0 && read < OFFSET_DIGITS && i < length) {
            val c = this[i++]
            when (c) {
                ':' -> Unit
                in '0'..'9' -> {
                    value = value * 10 + (c - '0')
                    read++
                }
                else -> i = length
            }
        }
        return when (read) {
            OFFSET_DIGITS -> sign * (value / 100 * 60 + value % 100)
            HOUR_DIGITS -> sign * value * 60
            else -> 0
        }
    }

    /**
     * Days from 1970-01-01 to the first of [month] in [year], proleptic Gregorian (Howard Hinnant's
     * days_from_civil).
     */
    @Suppress("MagicNumber")
    private fun daysFromCivil(year: Long, month: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = Math.floorDiv(y, 400L)
        val yearOfEra = y - era * 400
        val dayOfYear = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5
        val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return era * 146_097 + dayOfEra - 719_468
    }

    private const val OFFSET_DIGITS = 4
    private const val HOUR_DIGITS = 2
    private const val SECONDS_PER_DAY = 86_400L
    private const val DEFAULT_DURATION_MILLIS = 30 * 60 * 1000L

    /** A programme's end while it has none: no real guide time is this far back. */
    private const val OPEN_END = Long.MIN_VALUE
    private const val UNTITLED = "No information"
}
