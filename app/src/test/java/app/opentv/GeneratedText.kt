/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import okio.Buffer
import okio.Source
import okio.Timeout

/**
 * Text made of [pieces], each written only as it's read, so a test never holds a big body whole: a
 * big provider's guide runs to a hundred megabytes.
 */
open class GeneratedText(pieces: Sequence<String>) : Source {
    private val next = pieces.iterator()
    private val pending = Buffer()

    override fun read(sink: Buffer, byteCount: Long): Long {
        while (pending.size == 0L && next.hasNext()) pending.writeUtf8(next.next())
        if (pending.size == 0L) return -1
        return pending.read(sink, byteCount)
    }

    override fun timeout(): Timeout = Timeout.NONE

    override fun close() = Unit
}

/** A JSON array of [count] elements, element `i` being [element]`(i)`, written only as it's read. */
class GeneratedList(count: Int, element: (Int) -> String) :
    GeneratedText(
        sequence {
            yield("[")
            for (i in 0 until count) yield(if (i == 0) element(i) else "," + element(i))
            yield("]")
        },
    )
