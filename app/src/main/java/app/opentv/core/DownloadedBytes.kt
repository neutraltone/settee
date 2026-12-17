/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import java.util.concurrent.atomic.AtomicLong
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer

/**
 * How many bytes Settee's HTTP clients have received since the process started, as they arrive, for a
 * refresh's size (#848). A network interceptor, so it counts what came over the wire, before a gzipped
 * reply is unpacked, and counts a long guide download as it goes rather than only once it's over, as
 * OkHttp's own events would. The players' client takes it off: a stream isn't a refresh's.
 */
class DownloadedBytes : Interceptor {
    private val received = AtomicLong()

    /** Bytes received so far. */
    val total: Long get() = received.get()

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        return response.newBuilder().body(Counted(response.body)).build()
    }

    private inner class Counted(private val body: ResponseBody) : ResponseBody() {
        private val reading: BufferedSource by lazy {
            object : ForwardingSource(body.source()) {
                override fun read(sink: Buffer, byteCount: Long): Long =
                    super.read(sink, byteCount).also { read -> if (read > 0) received.addAndGet(read) }
            }.buffer()
        }

        override fun contentType(): MediaType? = body.contentType()

        override fun contentLength(): Long = body.contentLength()

        override fun source(): BufferedSource = reading

        override fun close() = body.close()
    }
}
