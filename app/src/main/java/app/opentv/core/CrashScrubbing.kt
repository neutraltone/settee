/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import io.sentry.Breadcrumb
import io.sentry.SentryEvent
import io.sentry.protocol.App
import io.sentry.protocol.DebugImage
import io.sentry.protocol.DebugMeta
import io.sentry.protocol.Device
import io.sentry.protocol.Mechanism
import io.sentry.protocol.OperatingSystem
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import io.sentry.protocol.SentryThread
import io.sentry.protocol.User

/**
 * What a Crash Report may carry (ADR 0009, docs/PRIVACY.md): an allow-list, applied to everything
 * Sentry would send. Each field is copied across only if it's listed here, so a field a later SDK
 * version adds stays on the device until someone lists it, rather than leaking until someone thinks
 * to remove it. Part of [CrashReports]; nothing else uses it.
 */
internal object CrashScrubbing {

    /** The tag naming the screen that was open. */
    const val SCREEN_TAG = "screen"

    /** A service failure's tags (ADR 0010): which service, what was asked, and how it failed. */
    const val SERVICE_TAG = "service"
    const val OPERATION_TAG = "operation"
    const val STATUS_TAG = "status"

    /** A Slow Journey's tags (ADR 0010): which journey, Settee's own time and the network wait, in ms. */
    const val JOURNEY_TAG = "journey"
    const val OWN_TIME_TAG = "own-ms"
    const val NETWORK_WAIT_TAG = "network-ms"

    /**
     * Back from a player's extra tags (#765): whether its page was `new` or `returned`, the background work
     * running as it drew, and seconds since the process started, coarsely ([BackFromPlayer.Tags]).
     */
    const val PAGE_TAG = "page"
    const val BUSY_TAG = "busy"
    const val SINCE_START_TAG = "since-start-s"

    /** An Error Report's kind (ADR 0010): the detail's first part. */
    const val ERROR_KIND_TAG = "error-kind"

    /** An Error Report's detail (kind · status · format), scrubbed. */
    const val ERROR_DETAIL_TAG = "error-detail"

    /** Who sent an Error Report: `settee`, on its own with Crash Reports on, or `viewer`. */
    const val SENT_BY_TAG = "sent-by"

    /**
     * The context a slow journey's report names each sampled pool thread's statement in, by the thread's
     * reported name (#820): the statement's fixed SQL, never its values.
     */
    const val STATEMENTS_CONTEXT = "sql"

    /** The kind of Source a report is about: `xtream`, `m3u`, `stalker` or `stremio`, never which one. */
    const val SOURCE_KIND_TAG = "source-kind"

    /**
     * On every event (#848): whether a VPN is on (`yes`, `no` or `unknown`), the free storage on Settee's
     * partition and the database's size, each in MB to the nearest 100 ([DeviceState]).
     */
    const val VPN_TAG = "vpn"
    const val FREE_STORAGE_TAG = "free-storage-mb"
    const val DATABASE_TAG = "database-mb"

    /**
     * A refresh's size (#848), on a `catalogue-refresh` Slow Journey and an unfinished refresh: channels
     * to the nearest 1,000, guide entries to the nearest 10,000, MB downloaded to the nearest 10 and the
     * guide's seconds to the nearest 10.
     */
    const val CHANNELS_TAG = "channels"
    const val GUIDE_ENTRIES_TAG = "guide-entries"
    const val DOWNLOADED_TAG = "downloaded-mb"
    const val GUIDE_TIME_TAG = "guide-s"

    /**
     * An unfinished refresh's (#848): each refresh's trigger and the stage it reached, in the order they
     * started, how long the first had run and how long ago it started, the lowest free memory, whether
     * Android said memory was low, whether the device had restarted since, and a `trim-<level>` count of
     * each memory warning ([UnfinishedRefreshes.TRIM_LEVELS]).
     */
    const val TRIGGER_TAG = "trigger"
    const val STAGE_TAG = "stage"
    const val RUNNING_TAG = "running-s"
    const val STARTED_AGO_TAG = "started-ago-min"
    const val LEAST_FREE_MEMORY_TAG = "least-free-mb"
    const val LOW_MEMORY_TAG = "low-memory"
    const val REBOOTED_TAG = "rebooted"

    /** The tags counting the memory warnings, by level: `trim-` and the level's word. */
    val TRIM_TAGS: Map<Int, String> = UnfinishedRefreshes.TRIM_LEVELS.mapValues { (_, word) -> "trim-$word" }

    /**
     * The tags an event may carry besides [SCREEN_TAG], each value [scrub]bed. Every other tag is dropped.
     * With them, a slow journey's thread samples' summaries, `db-<n>s` for each of
     * [ThreadSamples.ALL_SECONDS] (#799, #823).
     */
    private val TAGS_KEPT = setOf(
        SERVICE_TAG,
        OPERATION_TAG,
        STATUS_TAG,
        JOURNEY_TAG,
        OWN_TIME_TAG,
        NETWORK_WAIT_TAG,
        PAGE_TAG,
        BUSY_TAG,
        SINCE_START_TAG,
        ERROR_KIND_TAG,
        ERROR_DETAIL_TAG,
        SENT_BY_TAG,
        SOURCE_KIND_TAG,
    ) + ThreadSamples.ALL_SECONDS.map(ThreadSamples::tag)

    /**
     * The tags whose values are only ever fixed words or rounded numbers (#848): a value of anything
     * else, such as an address, is dropped whole rather than scrubbed.
     */
    private val WORD_TAGS = setOf(
        VPN_TAG,
        FREE_STORAGE_TAG,
        DATABASE_TAG,
        CHANNELS_TAG,
        GUIDE_ENTRIES_TAG,
        DOWNLOADED_TAG,
        GUIDE_TIME_TAG,
        TRIGGER_TAG,
        STAGE_TAG,
        RUNNING_TAG,
        STARTED_AGO_TAG,
        LEAST_FREE_MEMORY_TAG,
        LOW_MEMORY_TAG,
        REBOOTED_TAG,
    ) + TRIM_TAGS.values

    /** Words or numbers, several of them separated by commas. */
    private val WORDS = Regex("""[a-z0-9-]+(,[a-z0-9-]+)*""")

    /** Breadcrumbs: none are on the list. Even a navigation one can carry a route's arguments. */
    @Suppress("FunctionOnlyReturningConstant", "UnusedParameter") // The before-breadcrumb hook's shape.
    fun breadcrumb(breadcrumb: Breadcrumb): Breadcrumb? = null

    /** [event] with only the listed fields, every string in them [scrub]bed, [installId] as its only id. */
    fun event(event: SentryEvent, installId: String?, screen: String?): SentryEvent = event.apply {
        exceptions = exceptions?.map(::exception)
        threads = threads?.map(::thread)
        message = message?.let { from ->
            io.sentry.protocol.Message().apply {
                formatted = (from.formatted ?: from.message)?.let(::scrub)
            }
        }
        user = installId?.let { id -> User().apply { this.id = id } }
        tags = tags.orEmpty()
            .filter { (tag, value) -> tag in TAGS_KEPT || (tag in WORD_TAGS && WORDS.matches(value)) }
            .mapValues { scrub(it.value) }
            .plus(listOfNotNull(screen?.let { SCREEN_TAG to it }))
            .takeIf { it.isNotEmpty() }
        extras = null
        breadcrumbs = null
        request = null
        serverName = null
        setModules(null)
        transaction = null
        logger = null
        fingerprints = null
        debugMeta = debugMeta?.let(::debugMeta)
        keepContexts(this)
    }

    /**
     * The R8 mapping's id alone, which the Sentry Gradle plugin bakes into a release's APK and uploads
     * the mapping under (#577), so Sentry can turn the stack trace back into Settee's real names.
     * Null without one: a debug build isn't minified, and has nothing to match.
     */
    private fun debugMeta(from: DebugMeta): DebugMeta? {
        val mappings = from.images.orEmpty()
            .filter { it.type == DebugImage.PROGUARD && it.uuid != null }
            .map { image ->
                DebugImage().apply {
                    type = DebugImage.PROGUARD
                    uuid = image.uuid
                }
            }
        return mappings.takeIf { it.isNotEmpty() }?.let { DebugMeta().apply { images = it } }
    }

    /**
     * Device model, free memory, the Android or Fire OS version, Settee's version and a slow journey's
     * sampled statements, under [STATEMENTS_CONTEXT]: nothing else.
     */
    private fun keepContexts(event: SentryEvent) {
        val contexts = event.contexts
        // Of a slow journey's sampled statements (#820), only those under a sampled thread's fixed name
        // whose value reads as an SQL statement, each scrubbed as well.
        val statements = (contexts[STATEMENTS_CONTEXT] as? Map<*, *>).orEmpty().entries
            .mapNotNull { (thread, statement) ->
                val name = (thread as? String)?.takeIf(ThreadSamples.SAMPLED_THREAD_NAME::matches)
                val sql = (statement as? String)?.takeIf(STATEMENT::matches)
                if (name != null && sql != null) name to scrub(sql) else null
            }
            .toMap()
            .takeIf { it.isNotEmpty() }
        val device = contexts.device?.let { from ->
            Device().apply {
                model = from.model
                freeMemory = from.freeMemory
            }
        }
        val os = contexts.operatingSystem?.let { from ->
            OperatingSystem().apply {
                name = from.name
                version = from.version
                build = from.build
            }
        }
        val app = contexts.app?.let { from ->
            App().apply {
                appVersion = from.appVersion
                appBuild = from.appBuild
            }
        }
        contexts.keys().toList().forEach(contexts::remove)
        device?.let(contexts::setDevice)
        os?.let(contexts::setOperatingSystem)
        app?.let(contexts::setApp)
        statements?.let { contexts[STATEMENTS_CONTEXT] = it }
    }

    private fun exception(from: SentryException) = SentryException().apply {
        type = from.type
        module = from.module
        value = from.value?.let(::scrub)
        threadId = from.threadId
        stacktrace = from.stacktrace?.let(::stackTrace)
        mechanism = from.mechanism?.let { was ->
            Mechanism().apply {
                type = was.type
                isHandled = was.isHandled
                exceptionId = was.exceptionId
                parentId = was.parentId
                isExceptionGroup = was.isExceptionGroup
            }
        }
    }

    // Names only for the main thread and a slow journey's sampled threads, whose names are made of fixed
    // values: any other can be named after what it's doing, as OkHttp's are after the address they're fetching.
    private fun thread(from: SentryThread) = SentryThread().apply {
        id = from.id
        name = from.name?.takeIf { it == ThreadSamples.MAIN || ThreadSamples.SAMPLED_THREAD_NAME.matches(it) }
        isCrashed = from.isCrashed
        isCurrent = from.isCurrent
        isMain = from.isMain
        isDaemon = from.isDaemon
        state = from.state
        stacktrace = from.stacktrace?.let(::stackTrace)
    }

    private fun stackTrace(from: SentryStackTrace) = SentryStackTrace().apply {
        frames = from.frames?.map(::frame)
    }

    // Where in the code, never what it held: no locals, source lines or absolute paths.
    private fun frame(from: SentryStackFrame) = SentryStackFrame().apply {
        module = from.module?.let(::scrub)
        function = from.function?.let(::scrub)
        filename = from.filename?.let(::scrub)
        lineno = from.lineno
        isInApp = from.isInApp
        isNative = from.isNative
        platform = from.platform
    }

    /**
     * [text] with every web address cut down to its scheme and path (no login, host, port, query or
     * fragment, and an Xtream path's username and password starred out), anything shaped like a MAC
     * starred out, and the host or address an exception names on its own taken out.
     */
    fun scrub(text: String): String = text
        .replace(URL) { match -> "${match.groupValues[1]}://${path(match.groupValues[2])}" }
        .replace(CREDENTIAL_PARAMETER) { "${it.groupValues[1]}=*" }
        .replace(NAMED_HOST) { "${it.groupValues[1]}*" }
        .replace(MAC) { "**:**:**:**:**:**" }
        .replace(ENCODED_MAC) { "**%3A**%3A**%3A**%3A**%3A**" }
        .replace(IPV4) { "*.*.*.*" }

    // An Xtream stream's path is /live/<username>/<password>/<id>, and its other kinds the same.
    private fun path(path: String): String {
        val segments = path.split('/').toMutableList()
        val kind = segments.indexOfFirst { it.lowercase() in XTREAM_KINDS }
        // The kind, the username and password, and something after them: a path that stops short is
        // a page of the panel's, not a stream.
        if (kind >= 0 && segments.size > kind + XTREAM_CREDENTIALS + 1) {
            for (credential in 1..XTREAM_CREDENTIALS) segments[kind + credential] = "*"
        }
        return segments.joinToString("/") { if (TOKEN.matches(it)) "*" else it }
    }

    private val XTREAM_KINDS = setOf("live", "movie", "series", "timeshift")
    private const val XTREAM_CREDENTIALS = 2

    // scheme :// [authority] [path], stopping at the query, fragment, whitespace or a quote.
    private val URL = Regex("""\b([A-Za-z][A-Za-z0-9+.-]*)://[^/\s?#"'<>]*(/[^\s?#"'<>]*)?(?:[?#][^\s"'<>]*)?""")

    // A long run of letters and digits in a path is a token or a key, not a name worth keeping.
    private val TOKEN = Regex("""(?=.*\d)[A-Za-z0-9_-]{24,}""")

    private val CREDENTIAL_PARAMETER =
        Regex("""(?i)\b(username|password|user|pass|pwd|token|mac|sn|device_id|signature)=[^&\s"'<>]*""")

    // How the JDK and OkHttp name a host outside a URL: Unable to resolve host "x", failed to connect to x/1.2.3.4.
    private val NAMED_HOST = Regex("""(?i)(resolve host "|connect to )[^\s"/:]+""")

    // How Room's statements start, upper-case as all Settee's are: each keyword with the word SQL needs after
    // it, so a title such as "Select Few" or "UPDATE: Live at the Roundhouse" in the statements field is
    // no statement. SampledStatementsTest runs Room's own through it.
    private val STATEMENT = listOf(
        """SELECT\b.*\bFROM\b.*""",
        """(INSERT|REPLACE)( OR [A-Z]+)? INTO\b.*""",
        """UPDATE( OR [A-Z]+)? `?\w+`? SET\b.*""",
        """DELETE FROM\b.*""",
        """WITH\b.*\bAS\b.*""",
        """(CREATE|DROP)( TEMP| TEMPORARY| UNIQUE)? (TABLE|INDEX|TRIGGER|VIEW)\b.*""",
        """ALTER TABLE\b.*""",
        """PRAGMA \w.*""",
        // Statements of a word or two are whole statements, or "END OF DAYS" would pass.
        """(BEGIN( DEFERRED| IMMEDIATE| EXCLUSIVE)?|COMMIT|END|ROLLBACK)( TRANSACTION)?;?\s*""",
        """(SAVEPOINT|RELEASE( SAVEPOINT)?) \w+;?\s*""",
    ).joinToString("|").let { statements -> Regex("""(?s)\s*(?:$statements)""") }

    private val MAC = Regex("""(?i)\b[0-9a-f]{2}([:-])[0-9a-f]{2}(?:\1[0-9a-f]{2}){4}\b""")
    private val ENCODED_MAC = Regex("""(?i)\b[0-9a-f]{2}(?:%3A[0-9a-f]{2}){5}\b""")
    private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
}
