/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.content.Context
import android.content.res.Resources
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import app.opentv.APP_PREFS
import app.opentv.BuildConfig
import app.opentv.data.db.CATALOGUE_PAGE_SIZE
import app.opentv.data.db.DATABASE_VERSION
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.db.StatementRecorder
import app.opentv.data.model.Episode
import app.opentv.data.model.Series
import app.opentv.data.remote.IntroDbClient
import app.opentv.data.remote.OpenSubtitlesClient
import app.opentv.data.remote.StalkerApi
import app.opentv.data.remote.StremioClient
import app.opentv.data.remote.TheIntroDbClient
import app.opentv.data.remote.TmdbClient
import app.opentv.data.remote.XtreamApi
import app.opentv.data.repo.AddonRepository
import app.opentv.data.repo.AddonSeasons
import app.opentv.data.repo.AddonStreams
import app.opentv.data.repo.AddonTitles
import app.opentv.data.repo.CatalogRepository
import app.opentv.data.repo.CatalogueRefresh
import app.opentv.data.repo.CategoryLockCarry
import app.opentv.data.repo.ChannelLineup
import app.opentv.data.repo.DownloadedSubtitles
import app.opentv.data.repo.EpgRepository
import app.opentv.data.repo.EpisodeTimingsRepository
import app.opentv.data.repo.ForYouRows
import app.opentv.data.repo.KeystoreSealer
import app.opentv.data.repo.OpenSubtitles
import app.opentv.data.repo.OpenSubtitlesAccount
import app.opentv.data.repo.PlaybackSources
import app.opentv.data.repo.ProfileSettings
import app.opentv.data.repo.Profiles
import app.opentv.data.repo.ProviderRenames
import app.opentv.data.repo.RecordingRepository
import app.opentv.data.repo.RefreshMessages
import app.opentv.data.repo.ReminderRepository
import app.opentv.data.repo.SourceRepository
import app.opentv.data.repo.SyncedCategoryLocks
import app.opentv.data.repo.SyncedHiddenChannels
import app.opentv.data.repo.TitleIndex
import app.opentv.data.repo.TitleLogoLanguage
import app.opentv.data.repo.TitleLogosAhead
import app.opentv.data.repo.TmdbTrending
import app.opentv.data.repo.Trending
import app.opentv.data.repo.TrendingStore
import app.opentv.data.repo.ViewerLibrary
import app.opentv.data.repo.VodQualities
import app.opentv.data.repo.WaitingProgress
import app.opentv.data.repo.libraryTitles
import app.opentv.data.repo.titleLogoLanguage
import app.opentv.data.repo.trendingPick
import app.opentv.diagnostics.DiagnosticsExport
import app.opentv.diagnostics.DiagnosticsLog
import app.opentv.diagnostics.DiagnosticsReporter
import app.opentv.isRunningOnTelevision
import app.opentv.pairing.PairingFonts
import app.opentv.pairing.PairingServer
import app.opentv.player.DecoderList
import app.opentv.player.DeviceDecoders
import app.opentv.player.torrent.TorrentCache
import app.opentv.player.torrent.TorrentEngine
import app.opentv.player.torrent.TorrentEngineConfig
import app.opentv.player.torrent.torrentEngineFor
import app.opentv.player.torrent.torrentStartLog
import app.opentv.recording.BookingSpace
import app.opentv.recording.FreeSpace
import app.opentv.recording.RecordingEngine
import app.opentv.recording.RecordingStorage
import app.opentv.recording.StreamCapture
import app.opentv.sync.LastNasSync
import app.opentv.ui.HomeSnapshots
import app.opentv.ui.VodFeedSnapshots
import app.opentv.ui.vod.CoilTitleLogos
import app.opentv.update.UpdateChecker
import coil.imageLoader
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Hand-rolled dependency container.
 *
 * Hilt would be the conventional choice. It is deliberately not used: it adds an annotation
 * processor, a build-time graph, and a class of error message that is genuinely hard to read,
 * in exchange for wiring roughly a dozen objects. For a project whose main hope is drive-by
 * contributions from people fixing their own bugs, "you can read the whole graph in one file"
 * is worth more than the ceremony.
 */
object ServiceLocator {

    @Volatile private var instance: Graph? = null

    fun get(context: Context): Graph = instance ?: synchronized(this) {
        instance ?: Graph(context.applicationContext).also { instance = it }
    }

    /**
     * Puts [graph] in the app's place and returns the one it replaced, for a test of a screen that
     * builds its own view models: otherwise it shares the process's graph with every test class
     * before it, whose leftover locks and work a provider given the same id then waits on for ever.
     */
    @VisibleForTesting
    fun swap(graph: Graph?): Graph? = synchronized(this) { instance.also { instance = graph } }

    /**
     * [openDatabase] replaces the on-disk database, so a test can stand up two devices in one
     * process: every Graph built from the same context would otherwise share one database file.
     * [http] replaces the client that talks to providers, so such a device can reach a fake panel.
     * [settingsFile] gives it settings of its own, which are otherwise one per process, and [clock]
     * lets a test say which of two devices changed something last, as [zoneOverride] lets it say which
     * zone the viewer is in rather than changing the JVM's default. [openRecordingFile] replaces where
     * a recording's bytes go, so a test can fill the storage, and [captureReconnectMillis] how long a
     * recording waits before connecting again, so one whose stream has gone ends without waiting.
     * [dispatchers] are the threads repositories and view models run their background work on, so a
     * test can tell when that work has finished. [crashReportsTo] is where Crash Reports go: Settee's
     * Sentry project by default (none, in a build without its DSN), or a test's own outbox.
     * [makeTorrentEngine] replaces the torrent library, so a test can play a torrent from a fake.
     * [cataloguePageSize] is how many titles For you, More like this and grouping into titles read at a
     * time; small in a test, to see them page. [journeyFinished] hears of every journey that reaches its
     * end, as [JourneyTimer]'s `finished` does, for a test that drives one through the app.
     * [titleIndexScope] is where grouping into titles runs, so a test can hold it up as a busy refresh does.
     */
    @Suppress("LongParameterList") // All but context are only passed by tests.
    class Graph(
        context: Context,
        http: OkHttpClient? = null,
        settingsFile: String? = null,
        val clock: () -> Long = System::currentTimeMillis,
        zoneOverride: StateFlow<ZoneId>? = null,
        val dispatchers: AppDispatchers = AppDispatchers(),
        val decoders: DecoderList = DeviceDecoders(),
        private val openRecordingFile: ((String) -> RecordingStorage.Sink)? = null,
        val captureReconnectMillis: Long = StreamCapture.RECONNECT_BACKOFF_MILLIS,
        private val crashReportsTo: CrashReports.Destination = CrashReports.Destination(BuildConfig.SENTRY_DSN),
        private val makeTorrentEngine: (() -> TorrentEngine)? = null,
        private val cataloguePageSize: Int = CATALOGUE_PAGE_SIZE,
        private val journeyFinished: ((JourneyTimer.FinishedJourney) -> Unit)? = null,
        private val titleIndexScope: CoroutineScope? = null,
        // Last, so a test can pass it as a trailing lambda.
        openDatabase: (() -> OpenTvDatabase)? = null,
    ) {
        private val appContext = context.applicationContext

        /** The viewer's time zone, which [ViewerTime] and [ViewerClock] draw every local day and clock time in. */
        val zone: StateFlow<ZoneId> by lazy { zoneOverride ?: DeviceZone(appContext).zone }

        val settings: AppSettings by lazy {
            settingsFile?.let { AppSettings.separate(appContext, it) } ?: AppSettings.get(appContext)
        }

        /**
         * Whether Home's rows keep updating while Home isn't drawn: true while a screen other than a
         * player covers it with the app in front. Set by [app.opentv.KeepHomeLive] (#192).
         */
        val homeKeptLive = MutableStateFlow(false)

        /** Each Profile's last finished Home, drawn at once on a cold start (#595). */
        val homeSnapshots: HomeSnapshots by lazy {
            HomeSnapshots(java.io.File(appContext.filesDir, "home"), DATABASE_VERSION, clock, dispatchers)
        }

        /** Each Profile's last finished suggestion rows on Movies and Shows, drawn at once on a cold start (#754). */
        val vodFeedSnapshots: VodFeedSnapshots by lazy {
            VodFeedSnapshots(java.io.File(appContext.filesDir, "vod-feeds"), DATABASE_VERSION, clock, dispatchers)
        }

        /** The statement each of the database's threads last started, for a slow Back's samples (#820). */
        private val statements = StatementRecorder()

        /** Done once Room observes every table, or if it can't; see [awaitEveryTableObserved]. */
        private val everyTableObserved = CompletableDeferred<Unit>()

        val database: OpenTvDatabase by lazy {
            (
                openDatabase?.invoke()
                    ?: OpenTvDatabase.build(context, onWiped = settings::forgetDatabaseRows, statements = statements)
                ).also { database ->
                // On completion rather than in a finally: a scope already stopped never runs the body.
                appScope.launch { database.observeEveryTable { everyTableObserved.complete(Unit) } }
                    .invokeOnCompletion { everyTableObserved.complete(Unit) }
            }
        }

        /**
         * Waits until Room observes every table (#844; docs/ARCHITECTURE.md), or has failed to: the
         * launch's work and every refresh write only after, so no screen's first read waits behind them.
         */
        suspend fun awaitEveryTableObserved() {
            database
            everyTableObserved.await()
        }

        /** How Settee's own services report turning down Settee's request (ADR 0010): each names itself. */
        private val reportServiceFailure: (ServiceFailure) -> Unit = { crashReports.report(it) }

        // Every client is built from this one, so each marks its calls as network wait for the journeys:
        // the players' and recordings' as [streamingHttpClient]'s, which only a start of playback waits on.
        val httpClient: OkHttpClient by lazy {
            (
                http ?: OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    // Generous: catalogue endpoints on a busy panel can take a long time to
                    // produce 40,000 rows, and timing out mid-list is worse than waiting.
                    .readTimeout(60, TimeUnit.SECONDS)
                    .callTimeout(5, TimeUnit.MINUTES)
                    .retryOnConnectionFailure(true)
                    .followRedirects(true)
                    .build()
                ).newBuilder()
                .eventListenerFactory(journeys.network)
                .addNetworkInterceptor(downloadedBytes)
                .build()
        }

        /** What Settee's HTTP clients have downloaded, but for streams, for a refresh's size (#848). */
        private val downloadedBytes = DownloadedBytes()

        /**
         * A separate client for the player's data source. A live stream is an effectively
         * infinite HTTP response body, so the catalogue client's five-minute [callTimeout] would
         * guillotine every live channel at that mark — here there is no overall call timeout, only
         * a read timeout that catches a genuinely dead connection. Cross-protocol redirects are
         * followed explicitly because IPTV stream URLs routinely bounce http→https onto a CDN, and
         * a client that stops at the redirect surfaces as "lost connection to server".
         */
        val streamingHttpClient: OkHttpClient by lazy {
            httpClient.newBuilder()
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                // A stream is the wait only for the start of playback that asked for it (ADR 0010).
                .eventListenerFactory(journeys.streaming)
                // Nor is it a refresh's download (#848).
                .apply { networkInterceptors().remove(downloadedBytes) }
                .build()
        }

        val xtreamApi: XtreamApi by lazy {
            XtreamApi(
                httpClient,
                downloads = appContext.cacheDir,
                dispatchers = dispatchers,
                reportParseFailure = { crashReports.report(CaughtError(CaughtError.Kind.XTREAM_PARSE, it)) },
            )
        }

        /** Stalker / Ministra portal client (MAC handshake + create_link). */
        val stalkerApi: StalkerApi by lazy { StalkerApi(httpClient, dispatchers = dispatchers) }

        /** Neutral Stremio add-on protocol client. Talks only to user-added manifest URLs. */
        val stremioClient: StremioClient by lazy { StremioClient(httpClient) }

        /** The viewer's add-ons: adding one by its address, and the stored list. */
        val addonRepository: AddonRepository by lazy { AddonRepository(settings, stremioClient, dispatchers) }

        /** The one thing that asks add-ons for streams, ranked for this device's decoders. */
        val addonStreams: AddonStreams by lazy {
            AddonStreams(stremioClient, decoders, dispatchers) { addonRepository.addons() }
        }

        /** Films the Provider doesn't carry, found through TMDB and kept under the Add-ons source. */
        val addonTitles: AddonTitles by lazy {
            AddonTitles(database, tmdb, dispatchers) { settings.stremioAddons.value }
        }

        /** The seasons of a Provider's show it doesn't carry, from TMDB, kept under the Add-ons source (#683). */
        val addonSeasons: AddonSeasons by lazy {
            AddonSeasons(database, tmdb, addonTitles, catalogRepository, dispatchers) { settings.stremioAddons.value }
        }

        val sourceRepository: SourceRepository by lazy {
            SourceRepository(database.sources(), xtreamApi, stalkerApi, httpClient, providerRenames, dispatchers)
        }

        /** Providers' renames, made here or heard of, and what each takes along (ADR 0004). */
        val providerRenames: ProviderRenames by lazy {
            ProviderRenames(database, settings, clock)
        }

        /** Hidden channels as they travel between devices. */
        val syncedHiddenChannels: SyncedHiddenChannels by lazy { SyncedHiddenChannels(database) }

        /** Parental Lock's locks as they travel between devices. */
        val syncedCategoryLocks: SyncedCategoryLocks by lazy { SyncedCategoryLocks(database, settings) }

        /** Keeps Parental Lock's locks on their categories when a new normaliser moves their keys. */
        internal val categoryLockCarry: CategoryLockCarry by lazy { CategoryLockCarry(database, settings) }

        val catalogRepository: CatalogRepository by lazy {
            CatalogRepository(
                database = database,
                viewerLibrary = viewerLibrary,
                guide = epgRepository,
                api = xtreamApi,
                stalkerApi = stalkerApi,
                http = httpClient,
                settings = settings,
                tmdb = tmdb,
                wording = errorWording,
                dispatchers = dispatchers,
                cataloguePageSize = cataloguePageSize,
            ).apply { staging = appContext.cacheDir }
        }

        /** TMDB, with Settee's own key: unconfigured in a build without one, so never asked. */
        private val tmdb: TmdbClient by lazy {
            TmdbClient(httpClient, tmdbKey, reportFailure = reportServiceFailure, imageLanguage = ::logoLanguage)
        }

        /**
         * The language in use for Title Logos: the app's, or the device's while it follows the device, read
         * from the system's resources, which the app's own language override doesn't touch.
         */
        private fun logoLanguage(): String =
            titleLogoLanguage(settings.languageTag.value, Resources.getSystem().configuration.locales[0])

        /** Clears the stored Title Logos when the language in use changes; checked as each screen opens. */
        val titleLogoLanguage: TitleLogoLanguage by lazy {
            TitleLogoLanguage(
                movieDao = database.movies(),
                seriesDao = database.series(),
                current = ::logoLanguage,
                stored = { settings.titleLogoLanguage },
                store = { settings.titleLogoLanguage = it },
                forgotten = {
                    titleLogos.forget()
                    titleLogosAhead.forget()
                },
            )
        }

        /**
         * Title Logos for the Heroes, through the app's Coil loader: one for the process, so the ones chosen
         * ahead with no screen open ([titleLogosAhead]) are known to the screens.
         */
        val titleLogos: CoilTitleLogos by lazy {
            CoilTitleLogos(
                appContext,
                { appContext.imageLoader },
                stored = catalogRepository::titleLogoSubject,
                offer = { row, titles -> titleLogosAhead.offer(row, titles) },
                save = catalogRepository::saveTitleLogoChoice,
            )
        }

        /** Chooses the Title Logos of the titles the viewer is likely to open next, after launch work (#795). */
        val titleLogosAhead: TitleLogosAhead by lazy {
            TitleLogosAhead(
                library = libraryTitles(
                    continueWatching = viewerLibrary.continueWatching(),
                    favourites = viewerLibrary.favourites.titles(),
                    recentFilms = { viewerLibrary.history.recentMovieIds(settings.activeProfileId.value, it) },
                    recentShows = { viewerLibrary.history.recentSeries(settings.activeProfileId.value, it) },
                    showId = catalogRepository::seriesIdOf,
                ),
                stored = catalogRepository::observeTitleLogos,
                askTmdb = catalogRepository::lookUpTitleLogos,
                choose = titleLogos::chooseAhead,
            )
        }

        /** Where episodes' intros and credits fall, for the Next Episode card (#517). */
        val episodeTimings: EpisodeTimingsRepository by lazy {
            EpisodeTimingsRepository(
                dao = database.episodeTimings(),
                theIntroDb = TheIntroDbClient(httpClient, reportServiceFailure),
                introDb = IntroDbClient(httpClient, reportServiceFailure),
                tmdb = tmdb,
                shows = object : EpisodeTimingsRepository.Shows {
                    override suspend fun seriesOf(episode: Episode) = catalogRepository.seriesOf(episode)

                    override suspend fun episodesOf(series: Series) =
                        database.episodes().forSeries(series.sourceId, series.seriesId)
                },
                clock = clock,
                dispatchers = dispatchers,
            )
        }

        /** The one place a title becomes something playable (see [PlaybackSources]). */
        /** The Channels a viewer may see, with the Parental Lock applied; see [ChannelLineup]. */
        val channelLineup: ChannelLineup by lazy {
            ChannelLineup(
                database,
                viewerLibrary.favourites,
                settings.hiddenCategories,
                settings.hiddenUnlocked,
                decoders,
                dispatchers = dispatchers,
                sharing = lineupSharing,
            )
        }

        // Held here rather than inside the lineup so stopBackgroundWork can end its shared reads, which
        // outlive the last screen by ChannelLineup.SHARE_MILLIS.
        private val lineupSharing = CoroutineScope(SupervisorJob() + dispatchers.default)

        /** Every film and show grouped into titles, for lists and covers (ADR 0007). */
        val titleIndex: TitleIndex by lazy {
            titleIndexScope?.let { TitleIndex(database, decoders, dispatchers, it, pageSize = cataloguePageSize) }
                ?: TitleIndex(database, decoders, dispatchers, pageSize = cataloguePageSize)
        }

        /**
         * This week's trending films and shows among those the Providers carry, for Movies', Shows' and
         * Home's rows. Re-matched when the titles regroup, which waits for the catalogue to settle.
         */
        val trending: Trending by lazy {
            Trending(
                database,
                TmdbTrending(tmdb, dispatchers),
                TrendingStore(appContext.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE)),
                locked = combine(settings.hiddenCategories, settings.hiddenUnlocked) { locked, unlocked ->
                    if (unlocked) emptySet() else locked
                },
                clock = clock,
                dispatchers = dispatchers,
                changes = { kind ->
                    kind.trendingPick(films = titleIndex.movies, shows = titleIndex.series).filterNotNull()
                },
            )
        }

        /** For you's Recommended and genre rows for films and shows. */
        val forYouRows: ForYouRows by lazy { ForYouRows(database, dispatchers, cataloguePageSize) }

        val vodQualities: VodQualities by lazy {
            VodQualities(
                database,
                catalogRepository,
                decoders,
                profileSettings,
                versionIds = titleIndex.versionIds,
            )
        }

        val playbackSources: PlaybackSources by lazy {
            val torrentsOn = { settings.torrentsEnabled.value }
            PlaybackSources(database, xtreamApi, stalkerApi, channelLineup, appContext, torrentsOn = torrentsOn)
        }

        /**
         * The one torrent engine (ADR 0014), for the film and episode player. It runs one torrent, only
         * while it plays; turning Torrents off in Settings stops one that's running, as nothing should
         * be fetched or shared once the viewer has said no.
         */
        /** Where a playing torrent's pieces go, and how big a one there's room for (ADR 0012). */
        val torrentCache: TorrentCache by lazy {
            TorrentCache(TorrentCache.dirIn(appContext.cacheDir), TorrentEngineConfig())
        }

        val torrentEngine: TorrentEngine by lazy {
            val engine = makeTorrentEngine?.invoke() ?: torrentEngineFor(torrentCache)
            appScope.launch { settings.torrentsEnabled.collect { on -> if (!on) engine.stop() } }
            engine
        }

        val epgRepository: EpgRepository by lazy {
            EpgRepository(
                programmeDao = database.programmes(),
                refreshDao = database.guideRefresh(),
                feedDao = database.epgFeeds(),
                aliasDao = database.epgAliases(),
                channelDao = database.channels(),
                sourceDao = database.sources(),
                api = xtreamApi,
                http = httpClient,
                wording = errorWording,
                selfEnabledGuide = object : EpgRepository.SelfEnabledGuide {
                    override var name by settings::selfEnabledGuide
                    override var matchedCatalogueSync by settings::matchedCatalogueSync
                },
                dispatchers = dispatchers,
            )
        }

        /**
         * Outlives every screen, so a refresh or a change keeps going when the viewer moves on. A
         * failure is logged rather than left to crash the app: what's launched here has no screen
         * left to show it, and a rolled-back write leaves nothing to clear up.
         */
        val appScope = CoroutineScope(
            SupervisorJob() + dispatchers.io +
                CoroutineExceptionHandler { _, e -> Log.w("ServiceLocator", "Background work failed", e) },
        )

        /**
         * Stops everything the graph runs in the background, and waits for it, for a test about to
         * close the database: work still reading it then throws into whichever test runs next. Only
         * tests close a graph's database, so anything given its own scope stops here too.
         */
        @VisibleForTesting
        suspend fun stopBackgroundWork() {
            lineupSharing.coroutineContext.job.cancelAndJoin()
            titleIndex.close()
            waitingProgress.close()
            catalogRepository.awaitBackground()
            appScope.coroutineContext.job.cancelAndJoin()
        }

        val refreshMessages: RefreshMessages by lazy { RefreshMessages(appContext) }

        /**
         * Settee's built-in TMDB Key; blank, as in a build without one, leaves TMDB unasked. A test sets
         * its own before [catalogRepository] is first used, to have TMDB whatever the build has.
         */
        internal var tmdbKey: String = BuildConfig.TMDB_API_KEY

        /**
         * Settee's OpenSubtitles key; blank, as in a build without one, leaves OpenSubtitles out. A test
         * sets its own before [openSubtitles] is first used, to have OpenSubtitles whatever the build has.
         */
        internal var openSubtitlesKey: String = BuildConfig.OPENSUBTITLES_API_KEY

        /**
         * OpenSubtitles, with Settee's own key, or null in a build without one: then no player,
         * Setup step or Settings section offers it.
         */
        val openSubtitles: OpenSubtitles? by lazy {
            openSubtitlesKey.takeIf { it.isNotBlank() }?.let { key ->
                OpenSubtitles(
                    account = OpenSubtitlesAccount(
                        settings,
                        OpenSubtitlesClient(
                            httpClient,
                            key,
                            BuildConfig.VERSION_NAME,
                            reportFailure = reportServiceFailure,
                        ),
                        KeystoreSealer(),
                        clock,
                        dispatchers,
                    ),
                    store = DownloadedSubtitles(
                        java.io.File(appContext.filesDir, "subtitles"),
                        clock,
                        dispatchers = dispatchers,
                    ),
                    catalog = catalogRepository,
                    sources = sourceRepository,
                )
            }
        }

        /**
         * Times the journeys that matter (ADR 0010). One too slow is a Crash Report; in a debug build,
         * which never sends one, a line in logcat instead.
         */
        val journeys: JourneyTimer by lazy {
            JourneyTimer(finished = journeyFinished ?: torrentStartLog()) { slow ->
                if (BuildConfig.DEBUG) {
                    val waited = "${slow.networkMillis} ms on the network"
                    Log.w("SlowJourney", "${slow.journey.tag} took ${slow.ownMillis} ms of Settee's own, and $waited")
                } else {
                    crashReports.report(slow)
                }
            }
        }

        /** Times Back from the film and episode player to its title page (#765). */
        val backFromPlayer: BackFromPlayer by lazy {
            BackFromPlayer(
                journeys,
                sinceProcessStart = { SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() },
                busy = {
                    val refresh = catalogueRefresh.state.value
                    listOfNotNull(
                        BackFromPlayer.Busy.REFRESH.takeIf {
                            refresh.refreshing || refresh.refreshingChannels || refresh.refreshingMoviesAndShows
                        },
                        BackFromPlayer.Busy.GUIDE.takeIf { refresh.refreshingGuide },
                        BackFromPlayer.Busy.DETAILS.takeIf { catalogRepository.fillingDetails },
                    )
                },
                samples = threadSamples,
            )
        }

        /**
         * Times a cold start, from the process starting to Home's first row drawn, and samples its threads
         * while it waits (#823): started in `Application.onCreate`, ended by Home, and cancelled by every
         * screen a launch can show before Home (another destination, a tab picked, Who's watching? and
         * the crash question), all on the main thread.
         */
        val coldStart: JourneyTimer.SampledJourney by lazy {
            journeys.SampledJourney(JourneyTimer.Journey.COLD_START, threadSamples)
        }

        /** What the database threads are doing, for the journeys sampled: only while Crash Reports are on. */
        private val threadSamples: ThreadSamples by lazy {
            ThreadSamples(on = { crashReports.reporting }, statements = statements::last)
        }

        /** GitHub's latest release, for About's check and the automatic one. */
        val updateChecker: UpdateChecker by lazy {
            UpdateChecker(
                httpClient,
                BuildConfig.VERSION_NAME,
                dispatchers = dispatchers,
                reportFailure = reportServiceFailure,
            )
        }

        /** Crash Reports (ADR 0009): the only way anything reaches Sentry. */
        val crashReports: CrashReports by lazy {
            CrashReports(
                settings,
                crashReportsTo,
                release = BuildConfig.VERSION_NAME,
                // The owner's .pr test builds report too, told apart from the release here.
                environment = if (BuildConfig.APPLICATION_ID.endsWith(".pr")) "pr" else "production",
                // One at a time, as a thread of its own would, on the io threads a test can see finish.
                background = dispatchers.io.limitedParallelism(1).asExecutor(),
            )
        }

        /**
         * The phone's way in, for providers and OpenSubtitles' sign-in. One for the app, so Setup's
         * OpenSubtitles step carries on with the address the phone sent the first provider through.
         */
        val pairingServer: PairingServer by lazy {
            PairingServer(appScope, PairingFonts(appContext), resources = { LocaleUtils.wrap(appContext).resources })
        }

        /** Says "this TV" or "this device" as the app decided at launch, with [isRunningOnTelevision]. */
        val errorWording: ErrorWording by lazy {
            ErrorWording(appContext, isRunningOnTelevision(appContext)) { zone.value }
        }

        /** How the last NAS sync went, the launch's or Sync now's, for Your devices (#484). */
        val lastNasSync: LastNasSync by lazy {
            LastNasSync(appContext.getSharedPreferences(APP_PREFS, Context.MODE_PRIVATE), errorWording)
        }

        /** The last opens and errors, in files of their own so they're readable when the database isn't. */
        val diagnosticsLog: DiagnosticsLog by lazy {
            DiagnosticsLog(java.io.File(appContext.filesDir, "diagnostics"), appScope, dispatchers.io)
        }

        val diagnosticsExport: DiagnosticsExport by lazy { DiagnosticsExport(settings, dispatchers) }

        val diagnosticsReporter: DiagnosticsReporter by lazy {
            DiagnosticsReporter(
                appContext,
                errorWording,
                openDatabase = { database.openHelper.readableDatabase },
                diagnosticsLog,
                DiagnosticsReporter.Places(
                    database = appContext.getDatabasePath(OpenTvDatabase.FILE_NAME),
                    cache = appContext.cacheDir,
                    files = appContext.filesDir,
                ),
                dispatchers.io,
            )
        }

        val catalogueRefresh: CatalogueRefresh by lazy {
            CatalogueRefresh(
                catalog = catalogRepository,
                sources = sourceRepository,
                guide = epgRepository,
                settings = settings,
                rescanSeriesRules = { recordingEngine.rescanSeriesRules() },
                clock = clock,
                scope = appScope,
                journeys = journeys,
                everyTableObserved = ::awaitEveryTableObserved,
                unfinished = unfinishedRefreshes,
            )
        }

        /**
         * The marker of every refresh running, so one the process dies in is reported at the next start
         * (#848). Its writes take turns on one of the io threads, which a test can see finish.
         */
        val unfinishedRefreshes: UnfinishedRefreshes by lazy {
            UnfinishedRefreshes(
                java.io.File(appContext.noBackupFilesDir, "refreshes/unfinished.json"),
                UnfinishedRefreshes.Probe.of(appContext, downloaded = { downloadedBytes.total }),
                writes = dispatchers.io.limitedParallelism(1).asExecutor(),
            )
        }

        val viewerLibrary: ViewerLibrary by lazy {
            ViewerLibrary(database, settings.activeProfileId, clock, titleIndex.versionIds) { vodQualities }
        }

        /** Outlives every screen, so progress still arrives after the sync screen has closed. */
        val waitingProgress: WaitingProgress by lazy {
            WaitingProgress(
                viewerLibrary,
                catalogRepository,
                database,
                settings,
                addonTitles,
                dispatchers,
            )
        }

        val profileSettings: ProfileSettings by lazy {
            ProfileSettings(database, settings.activeProfileId, clock)
        }

        val profiles: Profiles by lazy {
            Profiles(
                database,
                viewerLibrary,
                profileSettings,
                recordingRepository,
                settings,
                clock,
            ).apply {
                onRemoved = { id ->
                    homeSnapshots.forget(id)
                    vodFeedSnapshots.forget(id)
                }
            }
        }

        val recordingRepository: RecordingRepository by lazy {
            RecordingRepository(database.recordings(), database.seriesRules(), dispatchers, appScope)
        }

        val reminderRepository: ReminderRepository by lazy {
            ReminderRepository(database.reminders(), database.sources())
        }

        /** Which bookings may not fit in what their storage has left (#473). */
        val bookingSpace: BookingSpace by lazy {
            BookingSpace(
                recordingRepository,
                database.channels(),
                FreeSpace(appContext, settings)::of,
                clock,
                dispatchers,
            )
        }

        val recordingEngine: RecordingEngine by lazy {
            RecordingEngine(
                appContext,
                recordingRepository,
                sourceRepository,
                settings,
                epgRepository,
                channelLineup,
                errorWording,
                openFile = openRecordingFile,
                clock = clock,
                dispatchers = dispatchers,
            )
        }
    }
}
