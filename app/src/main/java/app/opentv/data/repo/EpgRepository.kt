/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import android.util.Log
import app.opentv.R
import app.opentv.core.AppDispatchers
import app.opentv.core.ErrorWording
import app.opentv.core.ViewerError
import app.opentv.data.db.ChannelDao
import app.opentv.data.db.EpgChannelAliasDao
import app.opentv.data.db.EpgFeedDao
import app.opentv.data.db.GuideRefreshDao
import app.opentv.data.db.ProgrammeDao
import app.opentv.data.db.SourceDao
import app.opentv.data.model.ChannelEpgMatch
import app.opentv.data.model.ChannelMatchInput
import app.opentv.data.model.EpgChannelAlias
import app.opentv.data.model.EpgFeed
import app.opentv.data.model.GuideProgramme
import app.opentv.data.model.GuideSpan
import app.opentv.data.model.Programme
import app.opentv.data.model.Source
import app.opentv.data.parser.ChannelNameNormalizer
import app.opentv.data.parser.XmltvParser
import app.opentv.data.remote.CountingInputStream
import app.opentv.data.remote.GuideAddressException
import app.opentv.data.remote.GuideDownloadException
import app.opentv.data.remote.XtreamApi
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody

/**
 * Owns the electronic programme guide, end to end: feeds in, matched channels out.
 *
 * ## The feed model
 *
 * Guide data can come from three places at once — the provider's own XMLTV (usually thin or
 * empty), the curated free sources shipped with the app, and URLs the user adds. Each is an
 * [EpgFeed] row; every enabled feed is downloaded and merged into one guide. After a sync,
 * [EpgMatcher] joins provider channels to guide channels by normalised name, which is what
 * makes a free national guide light up channels named `UK| BBC ONE FHD`.
 *
 * ## The failure this class exists to prevent
 *
 * The standard way to refresh an EPG is: delete everything, download the new XMLTV, insert
 * it. It is simple and it is why so many IPTV players lose their guide — one stalled
 * download and the user is left with nothing, plus advice to reinstall.
 *
 * OpenTV never deletes before it has the replacement:
 *
 * - Programmes are **upserted in batches** as they stream out of the parser. The unique index
 *   on `(feedId, epgChannelId, startUtcMillis)` makes a re-run idempotent, so a sync that
 *   dies at 60% leaves 60% of a fresher guide behind — strictly better than before.
 * - Once a feed's download is whole, that feed's older rows overlapping what it now lists for each
 *   channel go, so a programme whose start moved doesn't stay on as a ghost (#352).
 * - Old programmes are pruned **by age**, only after at least one feed succeeds.
 * - A failed feed leaves that feed's previous data intact and records the reason on the
 *   feed row, where the settings screen shows it — no silent failure.
 */
/** What a channel has on [now], if anything, and [next]: the card in the player, the Live Preview on Home. */
data class NowAndNext(val now: Programme?, val next: Programme?)

/** What's showing at [nowUtcMillis], from [EpgRepository.upcoming]: its first may not have started yet. */
internal fun List<Programme>.onNowAt(nowUtcMillis: Long): Programme? =
    firstOrNull()?.takeIf { it.startUtcMillis <= nowUtcMillis }

@Suppress("LongParameterList") // dispatchers is only passed by ServiceLocator and tests.
class EpgRepository(
    private val programmeDao: ProgrammeDao,
    private val refreshDao: GuideRefreshDao,
    private val feedDao: EpgFeedDao,
    private val aliasDao: EpgChannelAliasDao,
    private val channelDao: ChannelDao,
    private val sourceDao: SourceDao,
    private val api: XtreamApi,
    http: OkHttpClient,
    /** Words a feed that failed: its last result is shown in Guide settings. */
    private val wording: ErrorWording,
    private val selfEnabledGuide: SelfEnabledGuide,
    private val dispatchers: AppDispatchers = AppDispatchers(),
) {

    /**
     * [http] with no call timeout, its read timeout kept. A call's timeout runs until its body is
     * closed, and a guide is parsed and written while its body is open, so on a Fire TV Stick a big
     * provider's guide (half a million programmes, about 1,000 a second) ran out of the catalogue
     * client's five minutes partway through, every time (#747). Downloading to a file first would end
     * the call sooner but costs the Stick's storage a whole uncompressed guide; a provider that stops
     * sending is still caught by the read timeout. Built from [http], so its calls still count as
     * network wait for the journeys.
     */
    private val guideHttp: OkHttpClient = http.newBuilder().callTimeout(0, TimeUnit.MILLISECONDS).build()

    /**
     * What the guide keeps in [app.opentv.core.AppSettings] so it outlives the process. Named for its
     * first member; the second joined it rather than a new constructor parameter (#582).
     */
    interface SelfEnabledGuide {
        /**
         * The built-in guide Settee switched on by itself, by name rather than id: ids restart when the
         * database is rebuilt, and the name is what [BUILT_IN_FEEDS] keys on. Null once the viewer has
         * switched it on or off themselves, which makes it their choice.
         */
        var name: String?

        /**
         * The newest saved channels the matcher has seen, as [SourceDao.latestCatalogSync] gave it: a
         * guide pass that downloads nothing matches only when channels have been saved since. Kept
         * across restarts, so channels a refresh saved before the process went are still matched.
         */
        var matchedCatalogueSync: Long

        /** For tests. */
        class InMemory(override var name: String? = null, override var matchedCatalogueSync: Long = 0) :
            SelfEnabledGuide
    }

    data class SyncSummary(
        val feedsSucceeded: Int,
        val feedsFailed: Int,
        val programmesWritten: Int,
        val channelsMatched: Int,
        val channelsTotal: Int,
        /** Why the first of [feedsFailed] failed, for Setup to say why its guide didn't load. */
        val failure: ViewerError? = null,
    )

    // ---- Reads -----------------------------------------------------------------------------

    fun observeFeeds(): Flow<List<EpgFeed>> = feedDao.observeAll()

    // Settled: every batch a guide sync writes changes the table, and reading the window for each, or
    // whoever watches it redoing its work for each, cost hundreds of reads per sync (#257, #328).
    fun observeGuideWindow(fromUtcMillis: Long, toUtcMillis: Long): Flow<List<GuideProgramme>> =
        programmeDao.changes().settledReads {
            programmeDao.guideWindow(fromUtcMillis, toUtcMillis)
        }

    /**
     * A programme the guide lists, in full, found by its slot so a guide refresh since doesn't lose it.
     * Null only once the guide has dropped that airing.
     */
    suspend fun programme(listed: GuideProgramme): Programme? =
        programmeDao.startingAt(listed.epgChannelId, listed.startUtcMillis)

    suspend fun upcoming(epgChannelId: String, nowUtcMillis: Long, limit: Int = 12): List<Programme> =
        programmeDao.upcoming(epgChannelId, nowUtcMillis, limit)

    /**
     * What's on [epgChannelId] at [nowUtcMillis] and what starts after it. Next is the first programme
     * starting after now rather than the second row: rows are unique per feed, so two feeds carrying
     * one channel list each programme twice, and the second row would repeat what's on now.
     */
    suspend fun nowAndNext(epgChannelId: String, nowUtcMillis: Long): NowAndNext {
        val shows = upcoming(epgChannelId, nowUtcMillis, limit = NOW_AND_NEXT_ROWS)
        return NowAndNext(shows.onNowAt(nowUtcMillis), shows.firstOrNull { it.startUtcMillis > nowUtcMillis })
    }

    /** What's showing at [nowUtcMillis]. */
    suspend fun programmeOnNow(epgChannelId: String, nowUtcMillis: Long): Programme? =
        upcoming(epgChannelId, nowUtcMillis, limit = 1).onNowAt(nowUtcMillis)

    // ---- Feed management -------------------------------------------------------------------

    /**
     * [name] must not be blank: it used to fall back to the address, which can carry the login and
     * would then be the guide's label on screen (#487). [url] is saved as [guideAddress] has it, and
     * not at all when that refuses it.
     */
    suspend fun addCustomFeed(name: String, url: String) {
        require(name.isNotBlank()) { "a custom guide needs a name" }
        val address = guideAddress(url) ?: return
        if (feedDao.byUrl(address) != null) return
        feedDao.insert(EpgFeed(name = name.trim(), url = address, enabled = true))
    }

    suspend fun setFeedEnabled(feed: EpgFeed, enabled: Boolean) {
        if (feed.isSelfEnabled(selfEnabledGuide.name)) selfEnabledGuide.name = null
        feedDao.setEnabled(feed.id, enabled)
        // Matching reads only switched-on guides, so it's redone now rather than at the next sync:
        // switching a guide off would otherwise leave its matches standing until then, and switching
        // one on would wait for its download, which the refresh after it redoes the match for. Off
        // the caller's thread, which is the main one, since a big lineup takes a moment to match.
        try {
            withContext(dispatchers.default) { runMatcher() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The toggle itself is saved, and the next sync matches again; not worth a crash.
            Log.w(TAG, "Matching after a guide toggle failed", e)
        }
    }

    suspend fun removeFeed(feed: EpgFeed) {
        // A removed feed takes its guide data with it — orphaned programmes would otherwise
        // keep matching channels forever with content that never refreshes.
        programmeDao.deleteForFeed(feed.id)
        aliasDao.deleteForFeed(feed.id)
        feedDao.delete(feed.id)
    }

    /** Removes [sourceId]'s provider guide, as [removeFeed] would, when the provider itself goes. */
    suspend fun removeProviderFeed(sourceId: Long) {
        feedDao.forProvider(sourceId)?.let { removeFeed(it) }
    }

    /**
     * Makes sure the standing feed rows exist: one per provider source, plus the curated
     * built-in list, and removes a provider feed whose source is gone. Insert-if-absent, so user
     * toggles survive every call. A built-in whose address has moved keeps its row, toggle included,
     * and takes the new address: matching by address alone would leave the dead one switched on
     * beside a second, switched-off row of the same name. True when a guide's channel list went with
     * it, which leaves matches to redo.
     */
    suspend fun ensureFeeds(): Boolean {
        var dropped = false
        // Against every source, not just the enabled ones: a provider that's only switched off keeps
        // its feed, toggle and all. A feed whose provider is gone would otherwise fail every refresh,
        // and the viewer can't remove it, since Settings only offers that for custom feeds. Feeds are
        // read first: a feed is only added after its source, so a source added while this runs can't
        // look gone.
        val feeds = feedDao.all()
        val sources = sourceDao.all().mapTo(HashSet()) { it.id }
        for (feed in feeds) {
            val provider = feed.providerSourceId ?: continue
            if (provider !in sources) {
                removeFeed(feed)
                dropped = true
            }
        }
        for (source in sourceDao.enabled()) {
            if (feedDao.forProvider(source.id) == null) {
                feedDao.insert(
                    EpgFeed(
                        name = "${source.name} (provider guide)",
                        providerSourceId = source.id,
                        enabled = true,
                    ),
                )
            }
        }
        val builtIns = feedDao.all().filter { it.builtIn }.associateBy { it.name }
        for ((name, url) in BUILT_IN_FEEDS) {
            val existing = builtIns[name]
            if (existing != null) {
                if (existing.url != url) {
                    // The new file names its channels differently (epgshare01's `.us1` became `.us2`), so
                    // nothing would ever replace the old file's aliases: left, they keep matching channels
                    // to ids whose programmes have aged out. Its programmes go by age as usual.
                    aliasDao.deleteForFeed(existing.id)
                    feedDao.update(existing.copy(url = url, lastResult = ""))
                    dropped = true
                }
            } else if (feedDao.byUrl(url) == null) {
                // Off by default: shipping a switched-on 20 MB download for a country the
                // user may not live in would be rude. The EPG settings screen makes
                // enabling one a single click.
                feedDao.insert(EpgFeed(name = name, url = url, builtIn = true, enabled = false))
            }
        }
        return dropped
    }

    // ---- Sync ------------------------------------------------------------------------------

    /**
     * Downloads every enabled feed, merges, prunes, and re-runs the matcher when a guide or the channels
     * changed since it last ran (see [SelfEnabledGuide.matchedCatalogueSync]). [skipFetchedSince] leaves
     * out feeds already downloaded at or after that time, even when [force]d. [progress] hears how far
     * through it is, 0 to 1, never backwards; see [GuideProgress]. It's [writeGuides] then
     * [WrittenGuides.match].
     */
    suspend fun syncAll(
        nowUtcMillis: Long,
        force: Boolean = false,
        skipFetchedSince: Long? = null,
        progress: (SyncProgress) -> Unit = {},
    ): SyncSummary = writeGuides(nowUtcMillis, force, skipFetchedSince, progress).match()

    /**
     * The first half of [syncAll]: downloads, merges and prunes, but leaves the matcher to
     * [WrittenGuides.match], so a refresh can time the guide and matching apart (#718).
     */
    suspend fun writeGuides(
        nowUtcMillis: Long,
        force: Boolean = false,
        skipFetchedSince: Long? = null,
        progress: (SyncProgress) -> Unit = {},
    ): WrittenGuides = withContext(dispatchers.io) {
        val guideDropped = ensureFeeds()
        maybeAutoEnableRegionalFeed()

        var succeeded = 0
        val failures = mutableListOf<ViewerError>()
        var anyFailed = false
        var written = 0
        var downloaded = 0

        val (due, fresh) = feedDao.enabled().partition { feed ->
            val inWindow = !force && nowUtcMillis - feed.lastSyncMillis < REFRESH_INTERVAL_MILLIS
            !(inWindow || (skipFetchedSince != null && feed.lastSyncMillis >= skipFetchedSince))
        }
        succeeded += fresh.size
        val reporting = GuideProgress(feeds = due.size, progress)
        reporting.feedsReady()

        for ((index, feed) in due.withIndex()) {
            val result = syncFeed(
                feed,
                nowUtcMillis,
                onProgress = { share -> reporting.reading(index, share) },
                counted = reporting::programme,
            )
            val removed = dropIfRemoved(feed)
            reporting.feedDone(index)
            // Neither a success nor a problem: there's no feed left to report on.
            if (removed) continue
            when (result) {
                is FeedResult.Success -> {
                    succeeded++
                    downloaded++
                    written += result.programmes
                    feedDao.markSynced(
                        feed.id,
                        nowUtcMillis,
                        "${result.programmes} programmes, ${result.channels} channels",
                    )
                }
                is FeedResult.Failed -> {
                    anyFailed = true
                    // A guide the viewer never asked for doesn't make the refresh a failure (Setup
                    // would say the guide didn't load); Guide settings still shows why it failed.
                    if (!feed.isSelfEnabled(selfEnabledGuide.name)) failures += result.reason
                    // The stamp is NOT advanced on failure, so the next sync retries
                    // rather than waiting out the interval on a feed that never landed.
                    feedDao.markSynced(feed.id, feed.lastSyncMillis, result.reason.stored())
                    Log.w(TAG, "Feed '${feed.name}' failed: ${result.reason.detail}")
                }
            }
        }

        if (succeeded > 0) {
            programmeDao.deleteEndedBefore(nowUtcMillis - RETENTION_PAST_MILLIS)
        }

        WrittenGuides(
            succeeded,
            failures,
            anyFailed,
            written,
            guideChanged = downloaded > 0 || guideDropped,
            reporting::done,
        )
    }

    /** A pass's guides, written by [writeGuides]: [match] finishes the pass. */
    inner class WrittenGuides internal constructor(
        private val succeeded: Int,
        private val failures: List<ViewerError>,
        /**
         * Whether any feed failed, as a refresh's guide phase logs it (#747): one Settee turned on itself
         * too, which [failures] leaves out so the viewer isn't told about a guide they never asked for.
         */
        val anyFailed: Boolean,
        private val written: Int,
        private val guideChanged: Boolean,
        private val progressDone: () -> Unit,
    ) {
        /** Matches the guide to the channels where either changed, and says how the pass went. */
        suspend fun match(): SyncSummary = withContext(dispatchers.io) {
            // Matching reads and cleans every channel's name, so it's skipped when neither side has
            // changed: the launch's pass, which mostly finds every guide fresh, ran it each time (#582).
            val channelsSaved = sourceDao.latestCatalogSync() > selfEnabledGuide.matchedCatalogueSync
            val (matched, total) = if (guideChanged || channelsSaved) runMatcher() else countMatched()
            progressDone()
            SyncSummary(succeeded, failures.size, written, matched, total, failures.firstOrNull())
        }
    }

    /**
     * How far through [syncAll] a pass is. Shared as it went on a Fire TV Stick with a big provider
     * (#224): setting up the feeds about 7% of the time, downloading them 85%, matching them to the
     * channels 8%. A feed's slice moves with the bytes read where the server says how many there
     * are; otherwise it fills when the feed is done.
     */
    private class GuideProgress(private val feeds: Int, private val report: (SyncProgress) -> Unit) {
        private var last = -1f
        private var programmes = 0
        private var reportedProgrammes = 0

        private fun at(value: Float) {
            // Every whole half-percent, not every read: a big guide is thousands of reads.
            if (value >= 1f || value - last >= STEP) {
                last = value
                tell()
            }
        }

        private fun tell() {
            reportedProgrammes = programmes
            report(SyncProgress(last.coerceAtLeast(0f), programmes))
        }

        /**
         * Another programme read. A guide whose size the server doesn't give can't move the share,
         * but a count going up still shows it's arriving, so that's told every [PROGRAMMES] too.
         */
        fun programme() {
            programmes++
            if (programmes - reportedProgrammes >= PROGRAMMES) tell()
        }

        fun feedsReady() = at(SETUP)

        /** [read] is the share of feed [index] read so far, 0 to 1. */
        fun reading(index: Int, read: Float) = at(SETUP + FEEDS * (index + read.coerceIn(0f, 1f)) / feeds)

        fun feedDone(index: Int) = at(SETUP + FEEDS * (index + 1) / feeds)

        fun done() {
            last = 1f
            tell()
        }

        companion object {
            const val SETUP = 0.07f
            const val FEEDS = 0.85f
            const val STEP = 0.005f
            const val PROGRAMMES = 500
        }
    }

    /** How far through [syncAll] a pass is: its [share], 0 to 1, and the [programmes] read so far. */
    data class SyncProgress(val share: Float, val programmes: Int)

    /** How a feed's download, or one of its guides', went. */
    private sealed interface FeedResult {
        /** What it wrote, and the [spans] its programmes cover on each channel. */
        class Success(val programmes: Int, val channels: Int, val spans: Map<String, GuideSpan>) : FeedResult {
            /** Both guides' programmes and channels, with each channel's span widened to cover both. */
            operator fun plus(other: Success): Success {
                // New spans where both have the channel: neither guide's own is changed.
                val both = HashMap(spans)
                for ((channel, span) in other.spans) {
                    val mine = both[channel]
                    both[channel] = mine?.let { GuideSpan(it.fromUtcMillis, it.untilUtcMillis) }
                        ?.apply { widen(span.fromUtcMillis, span.untilUtcMillis) }
                        ?: span
                }
                return Success(programmes + other.programmes, channels + other.channels, both)
            }
        }

        class Failed(val reason: ViewerError) : FeedResult
    }

    /** [error], a failure downloading [feed], in words. */
    private fun failure(feed: EpgFeed, error: Exception) =
        FeedResult.Failed(wording.ofGuide(error, fromProvider = feed.providerSourceId != null))

    /**
     * Removed while it downloaded (its provider deleted, say): [removeFeed] has already cleared its
     * rows, so what the download wrote afterwards would stay for good, its aliases still matching.
     * True when it was.
     */
    private suspend fun dropIfRemoved(feed: EpgFeed): Boolean {
        val removed = feedDao.all().none { it.id == feed.id }
        if (removed) {
            programmeDao.deleteForFeed(feed.id)
            aliasDao.deleteForFeed(feed.id)
        }
        return removed
    }

    /**
     * Downloads [feed] from each of its addresses in turn: a playlist can list several guides, and one
     * that's gone mustn't cost the others theirs (#505). A success when any of them gave programmes,
     * though only an address read whole says what replaces the rest; otherwise the first one's failure.
     */
    private suspend fun syncFeed(
        feed: EpgFeed,
        nowUtcMillis: Long,
        onProgress: (Float) -> Unit,
        counted: () -> Unit,
    ): FeedResult {
        val addresses = try {
            addressesOf(feed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return failure(feed, e)
        }
        val writtenUpToId = refreshDao.highestId()
        var whole: FeedResult.Success? = null
        var firstFailure: FeedResult.Failed? = null
        for ((index, address) in addresses.withIndex()) {
            val result = readGuide(
                feed,
                address,
                nowUtcMillis,
                onProgress = { share -> onProgress((index + share) / addresses.size) },
                counted = counted,
            )
            when (result) {
                is FeedResult.Success -> whole = whole?.plus(result) ?: result
                is FeedResult.Failed -> {
                    if (firstFailure == null) firstFailure = result
                    // Only logged when another address may still work: then the feed shows its
                    // programme count, not this (docs/ERRORS.md).
                    if (addresses.size > 1) {
                        Log.w(TAG, "Feed '${feed.name}': guide ${index + 1} failed: ${result.reason.detail}")
                    }
                }
            }
        }
        return if (whole == null) {
            checkNotNull(firstFailure)
        } else {
            try {
                // Only now the downloads are whole: an address cut off part way never got to say what
                // replaces the rest, so its spans aren't here and it loses none of it.
                refreshDao.deleteSuperseded(feed.id, writtenUpToId, whole.spans)
                whole
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Feed '${feed.name}': couldn't clear what its download replaced", e)
                failure(feed, e)
            }
        }
    }

    /** Reads one of [feed]'s guides, from [address], into the database. */
    private suspend fun readGuide(
        feed: EpgFeed,
        address: GuideAddress,
        nowUtcMillis: Long,
        onProgress: (Float) -> Unit,
        counted: () -> Unit,
    ): FeedResult {
        val aliases = ArrayList<EpgChannelAlias>(256)
        // One per channel, not per programme: a week of a national guide is hundreds of thousands.
        val spans = HashMap<String, GuideSpan>()

        return try {
            openFeedStream(address, onProgress).use { stream ->
                val (stats, written) = writeWhileParsing(stream, feed, nowUtcMillis, aliases, spans, counted)
                saveAliases(aliases)

                if (written == 0 && stats.programmeCount == 0) {
                    FeedResult.Failed(wording.of(R.string.error_guide_empty, "NoProgrammes"))
                } else {
                    FeedResult.Success(written, stats.channelCount, spans)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Deliberately no cleanup. Whatever was written is newer than what was there,
            // and what was there is still there. The same goes for the channels read before the
            // failure: saved, the matcher can still join them to the programmes already written (#347).
            Log.w(TAG, "Feed '${feed.name}' download failed", e)
            try {
                saveAliases(aliases)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                // Whatever stopped the save (the database may be what failed), the feed's own failure
                // is the one to report, and the rest of the feeds still get their turn.
                Log.w(TAG, "Feed '${feed.name}': couldn't save the channels read before it failed", ignored)
            }
            failure(feed, e)
        }
    }

    /**
     * Parses [stream] into the guide, returning what the parse counted and how many programmes were
     * written.
     */
    @Suppress("LongParameterList")
    private suspend fun writeWhileParsing(
        stream: InputStream,
        feed: EpgFeed,
        nowUtcMillis: Long,
        aliases: MutableList<EpgChannelAlias>,
        spans: MutableMap<String, GuideSpan>,
        counted: () -> Unit,
    ): Pair<XmltvParser.Stats, Int> = coroutineScope {
        var written = 0
        // Parsing and writing overlap (#749): with both on one coroutine the parse stopped
        // for every insert, and a big guide ran on about one core. The queue is small so a
        // slow database holds the download back rather than filling the heap; each batch is
        // still its own transaction, so a cut-off guide keeps every batch that reached it.
        val batches = Channel<List<Programme>>(QUEUED_BATCHES)
        val writer = launch {
            for (rows in batches) {
                programmeDao.insertOrReplace(rows)
                written += rows.size
            }
        }
        val stats = try {
            parseInto(stream, feed, nowUtcMillis, aliases, spans, batches, counted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // What was parsed before the break is still written, as it was before the
            // writes moved to their own coroutine; only then does the failure count.
            batches.close()
            writer.join()
            throw e
        }
        batches.close()
        writer.join()
        stats to written
    }

    /** Parses [stream], sending its programmes to [batches] [BATCH_SIZE] at a time and collecting its channels. */
    @Suppress("LongParameterList")
    private suspend fun parseInto(
        stream: InputStream,
        feed: EpgFeed,
        nowUtcMillis: Long,
        aliases: MutableList<EpgChannelAlias>,
        spans: MutableMap<String, GuideSpan>,
        batches: SendChannel<List<Programme>>,
        counted: () -> Unit,
    ): XmltvParser.Stats {
        var batch = ArrayList<Programme>(BATCH_SIZE)
        val stats = XmltvParser.parse(
            input = stream,
            feedId = feed.id,
            onChannelAlias = { id, displayName ->
                aliases += EpgChannelAlias(
                    feedId = feed.id,
                    epgId = id,
                    displayName = displayName ?: id,
                    normalizedKey = ChannelNameNormalizer.normalize(displayName ?: id).groupKey,
                )
            },
            onProgramme = { programme ->
                counted()
                // Skip anything that finished before the retention cut-off; no point
                // writing rows we are about to prune.
                if (programme.endUtcMillis >= nowUtcMillis - RETENTION_PAST_MILLIS) {
                    spans.getOrPut(programme.epgChannelId) {
                        GuideSpan(programme.startUtcMillis, programme.endUtcMillis)
                    }.widen(programme.startUtcMillis, programme.endUtcMillis)
                    batch += programme
                    if (batch.size >= BATCH_SIZE) {
                        batches.send(batch)
                        batch = ArrayList(BATCH_SIZE)
                    }
                }
            },
        )
        if (batch.isNotEmpty()) batches.send(batch)
        return stats
    }

    private suspend fun saveAliases(aliases: List<EpgChannelAlias>) {
        aliases.chunked(BATCH_SIZE).forEach { aliasDao.upsertAll(it) }
    }

    /**
     * One place a feed's guide downloads from: the provider's (with its login and User-Agent), or a
     * plain address.
     */
    private sealed interface GuideAddress {
        class Provider(val source: Source, val url: HttpUrl) : GuideAddress
        class Plain(val url: String) : GuideAddress
    }

    /**
     * Where [feed] downloads from. A provider's guide can be several addresses, as its playlist
     * listed them; a guide the viewer added is the one address they typed.
     */
    private suspend fun addressesOf(feed: EpgFeed): List<GuideAddress> = when {
        feed.providerSourceId != null -> {
            val source: Source = sourceDao.byId(feed.providerSourceId)
                ?: throw IllegalStateException("Provider for this guide no longer exists.")
            api.epgAddresses(source).map { GuideAddress.Provider(source, it) }
        }
        feed.url != null -> listOf(GuideAddress.Plain(feed.url))
        else -> throw IllegalStateException("Feed has no URL and no provider.")
    }

    /**
     * Opens a guide as a decompressed XML stream.
     *
     * Several of the free guide sources publish `.gz` files (a national guide compresses
     * roughly 10:1), and providers occasionally gzip xmltv.php without saying so. Sniffing
     * the first two bytes for the gzip magic number handles both, regardless of what the
     * URL or the headers claim.
     */
    private suspend fun openFeedStream(address: GuideAddress, onProgress: (Float) -> Unit): InputStream {
        val body: ResponseBody = when (address) {
            is GuideAddress.Provider -> api.openEpg(address.source, address.url, guideHttp)
            is GuideAddress.Plain -> {
                val url = address.url.toHttpUrlOrNull() ?: throw GuideAddressException()
                val response = guideHttp.newCall(Request.Builder().url(url).build()).execute()
                if (!response.isSuccessful) {
                    response.close()
                    throw GuideDownloadException(response.code)
                }
                response.body
            }
        }
        // Counted before decompressing: the size the server gives is of what it sends.
        val raw = body.contentLength().let { size ->
            if (size >
                0
            ) {
                CountingInputStream(body.byteStream()) { onProgress(it.toFloat() / size) }
            } else {
                body.byteStream()
            }
        }

        val buffered = BufferedInputStream(raw, 8 * 1024)
        buffered.mark(2)
        val b1 = buffered.read()
        val b2 = buffered.read()
        buffered.reset()
        return if (b1 == 0x1f && b2 == 0x8b) GZIPInputStream(buffered) else buffered
    }

    // ---- Matching --------------------------------------------------------------------------

    /** Whether any of this channel's guide ids, or [newMatch], has programmes in [populated]. */
    private fun ChannelMatchInput.hasWorkingGuide(populated: Set<String>, newMatch: String? = null) =
        epgCandidates.any { it in populated } || (newMatch != null && newMatch in populated)

    /** What [runMatcher] returns, from the matches already stored: no names cleaned, nothing written. */
    private suspend fun countMatched(): Pair<Int, Int> = matching.withLock {
        val populated = aliasDao.populatedOfEnabledFeeds().toHashSet()
        val channels = channelDao.matcherInputs()
        channels.count { it.hasWorkingGuide(populated) } to channels.size
    }

    /**
     * Joins every channel to the merged guide by normalised name.
     * Returns (channels with a working guide id, total channels).
     */
    suspend fun runMatcher(): Pair<Int, Int> = matching.withLock {
        // Read first: channels saved while this runs are newer, so the next pass matches them.
        val catalogue = sourceDao.latestCatalogSync()
        val aliases = aliasDao.ofEnabledFeeds()
        val index = EpgMatcher.buildIndex(aliases)
        // Only ids that actually have programmes count as "working" — a match against a
        // channel the guide lists but never fills is a guide that looks broken.
        val populated = aliasDao.populatedOfEnabledFeeds().toHashSet()

        val channels = channelDao.matcherInputs()
        var matched = 0
        val changed = ArrayList<ChannelEpgMatch>()

        for (channel in channels) {
            val newMatch = index.match(channel.nameKey)
            if (newMatch != channel.matchedEpgId) changed += ChannelEpgMatch(channel.id, newMatch)
            if (channel.hasWorkingGuide(populated, newMatch)) matched++
        }
        // All at once, unlike programmes: a match is cheap to work out again if this is interrupted,
        // and each separate transaction would make the lineup re-read every channel.
        if (changed.isNotEmpty()) channelDao.setMatchedEpgIds(changed)
        selfEnabledGuide.matchedCatalogueSync = catalogue

        Log.i(
            TAG,
            "Matcher: $matched of ${channels.size} channels have a working guide " +
                "(${aliases.size} guide aliases, ${populated.size} populated guide channels)",
        )
        matched to channels.size
    }

    /**
     * One matcher run at a time. A sync's run and a guide toggle's can overlap, and a run that read
     * the aliases before the toggle would otherwise write its stale matches over the toggle's.
     */
    private val matching = Mutex()

    suspend fun setManualOverride(channelId: Long, epgId: String?) = channelDao.setEpgOverride(channelId, epgId)

    /**
     * Turns on the free guide for the user's region, once, on a pristine install.
     *
     * The reasoning: a provider guide is usually empty, and "go and find Guide settings"
     * is a hurdle most people meet as a blank guide and give up on. The app already knows
     * the region — the normaliser reads it off the `UK|` prefixes the provider itself
     * ships — so when a clear majority of channels agree, enable that region's built-in.
     *
     * Guard rails: only when every built-in is untouched (never enabled, never synced)
     * and no custom feed exists. Switch it off and it stays off — a choice the user has
     * made is never overridden.
     */
    private suspend fun maybeAutoEnableRegionalFeed() {
        val all = feedDao.all()
        val builtIns = all.filter { it.builtIn }
        if (builtIns.isEmpty()) return
        val pristine = builtIns.all { !it.enabled && it.lastSyncMillis == 0L } &&
            all.none { !it.builtIn && it.providerSourceId == null }
        if (!pristine) return

        val regionCounts = HashMap<String, Int>()
        for (name in channelDao.providerNames()) {
            val region = ChannelNameNormalizer.normalize(name).region ?: continue
            regionCounts.merge(region, 1, Int::plus)
        }
        val top = regionCounts.maxByOrNull { it.value } ?: return
        if (top.value < MIN_CHANNELS_FOR_AUTO_REGION) return

        val feedName = REGION_TO_FEED[top.key] ?: return
        val feed = builtIns.firstOrNull { it.name == feedName } ?: return
        feedDao.setEnabled(feed.id, true)
        selfEnabledGuide.name = feed.name
        Log.i(TAG, "Auto-enabled '${feed.name}' — ${top.value} channels tagged ${top.key}")
    }

    /** A custom feed can share a built-in's name, so only the built-in row is the one Settee switched on. */
    private fun EpgFeed.isSelfEnabled(selfEnabledName: String?) = builtIn && name == selfEnabledName

    companion object {
        private const val TAG = "EpgRepository"

        /**
         * [typed] as a guide's address, with `http://` in front when it has no scheme, since that's
         * how most are typed on a remote; null when it still isn't a web address. One that won't
         * parse would fail every download with nothing a viewer could make of it (#471).
         */
        fun guideAddress(typed: String): String? {
            val trimmed = typed.trim()
            val address = if ("://" in trimmed) trimmed else "http://$trimmed"
            return address.takeIf { it.toHttpUrlOrNull() != null }
        }

        /** Writes per transaction. Large enough to be fast, small enough not to hold WAL open. */
        const val BATCH_SIZE = 500

        /** Parsed batches waiting for the writer: enough to keep it busy, not enough to matter to the heap. */
        private const val QUEUED_BATCHES = 2

        /** Keep finished programmes for a day so "what was on" still works. */
        val RETENTION_PAST_MILLIS: Long = TimeUnit.DAYS.toMillis(1)

        /** Feeds publish rolling windows; refreshing more often than this is rude. */
        val REFRESH_INTERVAL_MILLIS: Long = TimeUnit.HOURS.toMillis(6)

        /**
         * The curated built-in list. Criteria for being here: free, no key or signup,
         * openly licensed or explicitly public, and reachable as plain XMLTV(.gz).
         * All ship disabled; the user turns on the one for where they live.
         *
         * The UK Freeview entry is GPL-3.0 (same licence as OpenTV), regenerated every
         * 12 h, ~270 channels with logos — verified working before it earned this slot.
         */
        /** A region needs at least this many prefixed channels before we act on it. */
        const val MIN_CHANNELS_FOR_AUTO_REGION = 5

        /** Region tag (as providers write it) → built-in feed name to auto-enable. */
        val REGION_TO_FEED: Map<String, String> = mapOf(
            "UK" to "UK — Freeview (free-to-air)",
            "GB" to "UK — Freeview (free-to-air)",
            "US" to "USA — epgshare01",
            "USA" to "USA — epgshare01",
            "CA" to "Canada — epgshare01",
            "AU" to "Australia — epgshare01",
            "AUS" to "Australia — epgshare01",
        )

        val BUILT_IN_FEEDS: List<Pair<String, String>> = listOf(
            "UK — Freeview (free-to-air)" to
                "https://raw.githubusercontent.com/dp247/Freeview-EPG/master/epg.xml",
            "UK — epgshare01 (Sky lineup)" to
                "https://epgshare01.online/epgshare01/epg_ripper_UK1.xml.gz",
            // epgshare01 renumbers a file when it rebuilds a country's lineup (US1 and CA1 went in
            // 2026, leaving 404s): its directory listing at /epgshare01/ shows the current names.
            "USA — epgshare01" to
                "https://epgshare01.online/epgshare01/epg_ripper_US2.xml.gz",
            "Canada — epgshare01" to
                "https://epgshare01.online/epgshare01/epg_ripper_CA2.xml.gz",
            "Australia — epgshare01" to
                "https://epgshare01.online/epgshare01/epg_ripper_AU1.xml.gz",
        )
    }
}

/** Enough rows for what's on now and next with a few feeds carrying the same channel. */
private const val NOW_AND_NEXT_ROWS = 8
