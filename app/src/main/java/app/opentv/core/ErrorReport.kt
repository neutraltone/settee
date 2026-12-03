/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

/**
 * An Error Report (ADR 0010): one failure on screen that could be Settee's, as the viewer saw it,
 * [sentBy] Settee on its own while Crash Reports are on, or by the viewer from the error's Report
 * while they're off. Only its [detail] (kind · status · format, never the code), which CrashReports scrubs
 * before it goes, never the sentence; its [kind]; and the kind of [source] it came from. No stack
 * trace: a failure reaches the screen as a [ViewerError], a sentence and a detail line, with no
 * exception left to send.
 *
 * The kind is the detail's first part: the [ErrorWording] or [app.opentv.player.PlaybackErrors]
 * category the sentence was chosen by (a provider's problem, an exception's type, Media3's error
 * code, or an HTTP status), and the one part of a failure that's the same in every language and
 * survives being saved, as a Source's last refresh failure is.
 */
class ErrorReport(val detail: String, val source: ReportedSource?, val sentBy: SentBy) : HandledReport {
    val kind: String = detail.substringBefore(SEPARATOR).trim().ifBlank { UNKNOWN }

    /** Who sent it, as its `sent-by` tag: the two come in different numbers and mean different things. */
    enum class SentBy(val tag: String) {
        /** Sent as the error was shown, with Crash Reports on: the viewer's yes in Settings covers it. */
        SETTEE("settee"),

        /** The viewer chose Send or Always send for this one error. */
        VIEWER("viewer"),
    }

    companion object {
        private const val SEPARATOR = " · "
        private const val UNKNOWN = "Unknown"

        /**
         * Codes of failures that are certainly the viewer's own, which are never reported: no
         * internet or an address that can't be found, and a login or address the viewer gave that
         * was turned down. A 403 isn't here: a provider or service can refuse Settee itself with one.
         */
        private val VIEWERS_OWN = setOf(
            "UnknownHost",
            "Connect",
            "NoRouteToHost",
            "LoginRejected",
            "AccountInactive",
            "BadAddress",
            "SignInRejected",
            "HTTP 401",
        )

        /** Whether [error] is reported: it has a detail, which a code isn't, and isn't certainly the viewer's own. */
        fun offeredFor(error: ViewerError): Boolean =
            error.detail.isNotBlank() && error.detail.split(SEPARATOR).none { it.trim() in VIEWERS_OWN }
    }
}
