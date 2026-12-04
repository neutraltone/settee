/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.core.ErrorCode
import app.opentv.core.ErrorReport
import app.opentv.core.ViewerError
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** An error's code is drawn first, saved with it, and never part of what's reported (#304). */
class ViewerErrorTest {

    @Test
    fun `the code comes first in the detail line`() {
        val error = ViewerError("Your provider refused this.", "IO bad HTTP status · HTTP 403", ErrorCode.P1)

        assertThat(error.detailLine).isEqualTo("P1 · IO bad HTTP status · HTTP 403")
    }

    @Test
    fun `an error with nothing else known shows its code alone`() {
        assertThat(ViewerError("Sharing stopped.", code = ErrorCode.D5).detailLine).isEqualTo("D5")
    }

    @Test
    fun `a saved error reads back with its code`() {
        val error = ViewerError("Your provider refused this.", "HTTP 403", ErrorCode.P1)
        val noDetail = ViewerError("Sharing stopped.", code = ErrorCode.D5)

        assertThat(ViewerError.fromStored(error.stored())).isEqualTo(error)
        assertThat(ViewerError.fromStored(noDetail.stored())).isEqualTo(noDetail)
    }

    @Test
    fun `an error saved before codes existed reads as it did, with no code`() {
        val old = ViewerError.fromStored("Your provider refused this.\u001FHTTP 403")!!

        assertThat(old).isEqualTo(ViewerError("Your provider refused this.", "HTTP 403"))
        assertThat(old.detailLine).isEqualTo("HTTP 403")
        assertThat(ViewerError.fromStored("Sharing stopped.\u001F")).isEqualTo(ViewerError("Sharing stopped."))
        assertThat(ViewerError.fromStored("120 programmes")).isNull()
    }

    @Test
    fun `a saved code this version doesn't know is left out`() {
        assertThat(ViewerError.fromStored("Broken.\u001FIO\u001FZ99")).isEqualTo(ViewerError("Broken.", "IO"))
    }

    @Test
    fun `the code changes neither which errors are reported nor their kind and detail`() {
        val reported = listOf("HTTP 500", "IO bad HTTP status · HTTP 403 · HEVC, 1920x1080", "SocketTimeout")
        val notReported = listOf(
            "", "UnknownHost", "Connect", "NoRouteToHost", "LoginRejected", "AccountInactive", "BadAddress",
            "SignInRejected · HTTP 401", "HTTP 401",
        )

        reported.forEach { assertThat(ErrorReport.offeredFor(ViewerError("Failed.", it, ErrorCode.C5))).isTrue() }
        notReported.forEach { assertThat(ErrorReport.offeredFor(ViewerError("Failed.", it, ErrorCode.C5))).isFalse() }
        val report = ErrorReport(
            ViewerError("Failed.", "IO · HTTP 500", ErrorCode.C5).detail,
            source = null,
            sentBy = ErrorReport.SentBy.VIEWER,
        )
        assertThat(report.kind).isEqualTo("IO")
        assertThat(report.detail).isEqualTo("IO · HTTP 500")
    }
}
