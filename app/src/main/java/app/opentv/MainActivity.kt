/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.PictureInPictureParams
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.opentv.core.CaughtError
import app.opentv.core.JourneyTimer
import app.opentv.core.ServiceLocator
import app.opentv.data.db.wontOpen
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.repo.MediaKey
import app.opentv.ui.CrashQuestion
import app.opentv.ui.DatabaseGate
import app.opentv.ui.FirstScreen
import app.opentv.ui.MainScreen
import app.opentv.ui.ProfilesViewModel
import app.opentv.ui.SourcesViewModel
import app.opentv.ui.VodViewModel
import app.opentv.ui.WhosWatchingAsked
import app.opentv.ui.WhosWatchingScreen
import app.opentv.ui.channels.ChannelManagerScreen
import app.opentv.ui.channels.SearchScreen
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeTheme
import app.opentv.ui.firstScreen
import app.opentv.ui.hasProvider
import app.opentv.ui.options.ItemOptionsHost
import app.opentv.ui.options.OptionsDestination
import app.opentv.ui.player.PlayerScreen
import app.opentv.ui.recordings.RecordingSwitchWarning
import app.opentv.ui.settings.ProfilesScreen
import app.opentv.ui.settings.rememberSettingsMemory
import app.opentv.ui.vod.CoilTitleLogos
import app.opentv.ui.vod.LocalCoverBadges
import app.opentv.ui.vod.LocalTitleLogos
import app.opentv.ui.vod.MovieDetailScreen
import app.opentv.ui.vod.PersonScreen
import app.opentv.ui.vod.SeriesDetailScreen
import app.opentv.ui.vod.TitleHandover
import app.opentv.ui.vod.VodPlayerScreen
import app.opentv.ui.vod.VodPlayerViewModel
import app.opentv.ui.vod.moviePageViewModel
import app.opentv.ui.vod.providersCarry
import app.opentv.ui.vod.rememberCoverBadges
import app.opentv.ui.vod.seriesPageViewModel
import app.opentv.update.UpdateGate
import app.opentv.update.UpdateUiState
import app.opentv.update.UpdateViewModel
import app.opentv.update.WhatsNewGate
import coil.imageLoader
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class MainActivity : ComponentActivity() {

    // Apply the chosen UI language before any view or resource is resolved. A language change in
    // settings calls recreate(), which re-runs this with the new tag.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(app.opentv.core.LocaleUtils.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Settee is always dark, so the bars' icons are always light. The default follows the
        // system's light or dark mode, which on a phone in light mode drew dark icons on our background.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val isTelevision = isRunningOnTelevision(this)
        val toPlay = consumePlayIntent(intent, restored = savedInstanceState != null)

        setContent {
            SetteeTheme {
                // Paints the background for screens not yet on ScreenFrame. Once every screen draws
                // its own, this fill goes, and only then is a ScreenFrame's VideoArea truly clear
                // (SurfaceView playback punches through it regardless).
                Box(Modifier.fillMaxSize().background(SetteeColors.Background)) {
                    val graph = ServiceLocator.get(this@MainActivity)
                    // The same view model UpdateGate uses further in, so this costs no extra check.
                    val updates: UpdateViewModel = viewModel()
                    // Only whether a panel is up: the download's progress would recompose all of this.
                    val updateShowing by remember(updates) {
                        updates.state.map { it != UpdateUiState.Idle }.distinctUntilChanged()
                    }.collectAsState(initial = false)
                    DatabaseGate(
                        open = {
                            val failure = withContext(graph.dispatchers.io) {
                                graph.database.wontOpen {
                                    graph.crashReports.report(CaughtError(CaughtError.Kind.DATABASE_MIGRATION, it))
                                }
                            }
                            // The launch work reads the database too, so it waits for it as well.
                            if (failure == null) (application as? OpenTvApp)?.opened()
                            failure
                        },
                        // The fix for a database Settee can't open is a newer release, and the
                        // updater needs only the network, so it's offered there as well.
                        checkForUpdate = updates::checkNow,
                        updateShowing = updateShowing,
                        describe = graph.errorWording::ofDatabase,
                        // Shown here whatever found it: this screen has nothing else to offer.
                        alongsideFailure = { UpdateGate(canShow = true, viewModel = updates) },
                    ) {
                        val titleLogos = remember(graph) {
                            CoilTitleLogos(applicationContext, { applicationContext.imageLoader }) { subject, choice ->
                                graph.catalogRepository.saveTitleLogoChoice(subject, choice)
                            }
                        }
                        CompositionLocalProvider(LocalTitleLogos provides titleLogos) {
                            OpenTvApp(isTelevision = isTelevision, launchedToPlay = toPlay)
                        }
                    }
                }
            }
        }
    }

    // singleTask: a reminder tapped while the app is already running arrives here, not a fresh
    // onCreate. Either way the requested channel is handed to the nav graph via [PlayRequests].
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumePlayIntent(intent, restored = false)
    }

    /**
     * Makes [delivered] the activity's intent and hands what it asks to play to the nav graph, once:
     * only if it [isFreshDelivery], and with the extras taken off what's kept, so nothing that reads
     * the intent later acts on them again (#357). A restore after the process was killed still gets
     * the original intent back from Android, which is why the rule matters as well as the stripping.
     * Returns whether this delivery opened the app to play, as [launchedToPlay] answers it.
     */
    private fun consumePlayIntent(delivered: Intent, restored: Boolean): Boolean {
        val request = playRequestOf(delivered, restored)
        if (request != null) {
            if (request.channelId != 0L) app.opentv.core.PlayRequests.request(request.channelId)
            if (request.recordingId != 0L) {
                app.opentv.core.RecordingSignals.requestWatch(request.recordingId, System.currentTimeMillis())
            }
        }
        val asksToPlay = delivered.hasExtra(EXTRA_PLAY_CHANNEL) || delivered.hasExtra(EXTRA_WATCH_RECORDING)
        setIntent(
            if (!asksToPlay) {
                delivered
            } else {
                Intent(delivered).apply {
                    removeExtra(EXTRA_PLAY_CHANNEL)
                    removeExtra(EXTRA_WATCH_RECORDING)
                }
            },
        )
        return request != null
    }

    // ---- Picture-in-picture ------------------------------------------------------------------

    /** Home pressed while a programme is playing → shrink to a floating window instead of stopping. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        maybeEnterPip()
    }

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.O)
    private fun supportsPip(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun maybeEnterPip() {
        if (!app.opentv.core.PipState.eligible || !app.opentv.core.PipState.isPlaying) return
        enterPipNow()
    }

    /** Explicit request from the player's PiP button — no eligibility guard, the user asked. */
    fun enterPipNow() {
        if (!supportsPip()) return
        runCatching {
            enterPictureInPictureMode(
                PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build(),
            )
        }
    }

    fun pipSupported(): Boolean = supportsPip()

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        app.opentv.core.PipState.setInPip(isInPictureInPictureMode)
    }

    companion object {
        /** A reminder notification carries the channel to tune to in this extra. */
        const val EXTRA_PLAY_CHANNEL = "opentv.play_channel"

        /** A recording auto-switch notification carries the recording to watch in this extra. */
        const val EXTRA_WATCH_RECORDING = "opentv.watch_recording"
    }
}

/**
 * Whether a prompt the viewer didn't ask for (What's new, the launch check's update) may open on [route]:
 * only the main screen, never over first-run setup or a player the app booted straight into (#389). The
 * update also waits [afterWhatsNew], or the two Side Panels opened together and fought over the highlight.
 */
internal fun launchPromptMayShow(route: String?, afterWhatsNew: Boolean = true): Boolean =
    route == Routes.MAIN && afterWhatsNew

object Routes {
    const val MAIN = "main"
    const val ADD_SOURCE = "add-source"
    const val SETUP = "setup"
    const val OPENSUBTITLES_STEP = "opensubtitles-step"
    const val CRASH_REPORTS_STEP = "crash-reports-step"
    const val PLAYER = "player/{channelId}"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val LICENCES = "licences"
    const val DIAGNOSTICS = "diagnostics"
    const val CHANNELS = "channels"
    const val LOCKED_CATEGORIES = "locked-categories"
    const val HOME_ROWS = "home-rows"
    const val PROFILES = "profiles"
    const val SERIES_DETAIL = "series/{seriesId}"
    const val MOVIE_DETAIL = "movie/{movieId}"
    const val PERSON = "person/{name}"
    const val EDIT_SOURCE = "edit-source/{sourceId}"

    // Only the key: the player asks PlaybackSources for the stream, so no URL (an Xtream one holds
    // the account password), title or user agent sits in the back stack. An add-on's stream isn't in
    // the catalogue, so its URL and the request headers it asks for are the one thing carried besides,
    // with which add-on sent it and its bingeGroup, for the Next Episode to carry on with.
    // Whether to start at 0 can't be looked up either; the player's view model makes sure it only
    // applies once.
    const val VOD_PLAYER =
        "vod?key={key}&addon={addon}&headers={headers}&addonName={addonName}&binge={binge}&fromStart={fromStart}"

    fun player(channelId: Long) = "player/$channelId"
    fun seriesDetail(seriesId: Long) = "series/$seriesId"
    fun movieDetail(movieId: Long) = "movie/$movieId"

    /** A person's page. Uri.encode, not URLEncoder, whose + for a space Navigation doesn't decode. */
    fun person(name: String) = "person/${android.net.Uri.encode(name)}"
    fun editSource(sourceId: Long) = "edit-source/$sourceId"
    fun vodPlayer(key: MediaKey, fromStart: Boolean = false): String {
        fun e(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
        val addon = key as? MediaKey.AddonStream
        val headers = addon?.headers?.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }.orEmpty()
        val args = listOf(
            "key" to key.stored,
            "addon" to addon?.url.orEmpty(),
            "headers" to headers,
            "addonName" to addon?.addonName.orEmpty(),
            "binge" to addon?.bingeGroup.orEmpty(),
        )
        return "vod?" + args.joinToString("&") { (name, value) -> "$name=${e(value)}" } + "&fromStart=$fromStart"
    }

    /** The route of where the options panel is leaving for. */
    fun of(destination: OptionsDestination) = when (destination) {
        is OptionsDestination.PlayFromStart -> vodPlayer(destination.key, fromStart = true)
        is OptionsDestination.MoviePage -> movieDetail(destination.movieId)
        is OptionsDestination.SeriesPage -> seriesDetail(destination.seriesId)
    }

    /** The key [vodPlayer] put in a route, from its `key`, `addon`, `headers`, `addonName` and `binge` arguments. */
    fun vodPlayerKey(
        stored: String,
        addon: String,
        headers: String = "",
        addonName: String = "",
        binge: String = "",
    ): MediaKey? {
        val key = MediaKey.parse(stored)
        if (key !is MediaKey.Title || addon.isEmpty()) return key
        val sent = headers.takeIf { it.isNotEmpty() }
            ?.let { runCatching { Json.decodeFromString<Map<String, String>>(it) }.getOrNull() }
        return MediaKey.AddonStream(key, addon, sent.orEmpty(), addonName.ifEmpty { null }, binge.ifEmpty { null })
    }
}

/**
 * Whether this launch asks to play something: a tapped reminder, or a recording switching the
 * screen to itself. Read from the intent that created the activity, not from [app.opentv.core.PlayRequests] or
 * [app.opentv.core.RecordingSignals]: a recording alarm sets those with no launch at all, sometimes long before the
 * viewer next opens the app, and that mustn't stop them being asked who's watching. Only an intent
 * that [isFreshDelivery] counts.
 */
internal fun launchedToPlay(intent: Intent?, restored: Boolean): Boolean = playRequestOf(intent, restored) != null

/** What a freshly delivered intent asks to play: a reminder's channel or a recording that's starting. */
internal data class PlayRequest(val channelId: Long, val recordingId: Long)

/** What [intent] asks to play, or null when it asks for nothing or doesn't count ([isFreshDelivery]). */
internal fun playRequestOf(intent: Intent?, restored: Boolean): PlayRequest? {
    if (intent == null || !isFreshDelivery(intent, restored)) return null
    val request = PlayRequest(
        channelId = intent.getLongExtra(MainActivity.EXTRA_PLAY_CHANNEL, 0L),
        recordingId = intent.getLongExtra(MainActivity.EXTRA_WATCH_RECORDING, 0L),
    )
    return request.takeIf { it.channelId != 0L || it.recordingId != 0L }
}

/**
 * Whether [intent] is being delivered now, so what it asks for should happen, rather than handed back
 * again: a restore after Android killed the process, a recreate (a language change), and a reopen
 * from Recents all redeliver the intent the activity started with, extras and all (#357). Both the
 * play dispatch and [launchedToPlay] ask this, so they can't disagree about which intents count.
 */
internal fun isFreshDelivery(intent: Intent, restored: Boolean): Boolean =
    !restored && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0

@Composable
private fun OpenTvApp(isTelevision: Boolean, launchedToPlay: Boolean) {
    // Answering Who's watching? starts a new navigation state rather than the one Android restored
    // after killing the process, so choosing opens Home, not whatever screen was open before. A
    // rotation keeps the same count, and with it the back stack.
    var navGeneration by rememberSaveable { mutableIntStateOf(0) }
    val navController = key(navGeneration) { rememberNavController() }
    // The screen a Crash Report names: the route's name only, which CrashReports cuts down to.
    val crashReports = ServiceLocator.get(LocalContext.current).crashReports
    val journeys = ServiceLocator.get(LocalContext.current).journeys
    DisposableEffect(navController) {
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            crashReports.screenOpened(destination.route)
            // A launch that opens on another screen, such as Setup, hasn't been slow to show Home. Who's
            // watching? and the crash question aren't destinations: each cancels the cold start itself.
            if (destination.route != Routes.MAIN) journeys.cancel(JourneyTimer.Journey.COLD_START)
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    WatchBackFromPlayer(navController, ServiceLocator.get(LocalContext.current).backFromPlayer)
    // Before anything can return early, so it shows over whichever screen opens first, Who's watching?
    // and Setup included. What's new waits for it to be answered.
    CrashQuestion(crashReports)
    val askingAboutCrash by crashReports.askAboutHeld.collectAsState()
    val sourcesViewModel: SourcesViewModel = viewModel()
    val vodViewModel: VodViewModel = viewModel()
    val profilesViewModel: ProfilesViewModel = viewModel()
    // Which Settings section was open, kept while the app runs, as the tabs keep theirs.
    val settingsMemory = rememberSettingsMemory()
    val sourcesUi by sourcesViewModel.ui.collectAsState()
    val profiles by profilesViewModel.profiles.collectAsState()
    val activeProfileId by profilesViewModel.activeProfileId.collectAsState()
    val activeProfileName = profiles.firstOrNull { it.id == activeProfileId }?.name ?: "Me"
    val loadedProfiles by profilesViewModel.loadedProfiles.collectAsState()

    // Until the saved sources have loaded from the database, we cannot tell a first run from a
    // returning user — and guessing "first run" drops a returning user on the setup screen and
    // asks for their provider again. NavHost locks in its start destination on first
    // composition, so wait for that first load before building it. The Profiles are waited for
    // too, or a household would see Home flash up before being asked who's watching.
    val knownProfiles = loadedProfiles
    // Only the background: this is usually a frame or two, and anything drawn here would flicker.
    if (!sourcesUi.loaded || knownProfiles == null) {
        Box(Modifier.fillMaxSize().background(SetteeColors.Background))
        return
    }

    val first = firstScreen(
        hasProvider = hasProvider(sourcesUi.sources),
        profileCount = knownProfiles.size,
        askedThisProcess = WhosWatchingAsked.settled,
        launchedToPlay = launchedToPlay,
    )
    // Nothing is built behind Who's watching?, so the boot-to-last-channel jump and any reminder or
    // recording that arrives meanwhile wait, and then run as the chosen Profile.
    if (first == FirstScreen.WHOS_WATCHING) {
        val stills by profilesViewModel.stills.collectAsState()
        WhosWatchingScreen(profiles = knownProfiles, lastActiveId = activeProfileId, stills = stills) { id ->
            profilesViewModel.select(id)
            navGeneration++
            WhosWatchingAsked.settled = true
        }
        return
    }
    // Settled for this process whichever screen it opened on, so adding a second Profile later
    // doesn't throw the viewer out to Who's watching? mid-session.
    SideEffect { WhosWatchingAsked.settled = true }

    // First run goes straight to setup — an empty channel list with no explanation is the
    // worst possible first impression.
    // Decided once: a NavHost whose start destination changes rebuilds its graph, which throws the
    // back stack away. Saving the first provider flips it mid-Setup (once the channels are in), so
    // without this Setup vanished into Home halfway through. Saved so a restored back stack keeps
    // the start it was built on; a new Profile chosen above starts a new navigation, and a new one.
    val start = rememberSaveable(navGeneration) {
        if (first == FirstScreen.ADD_SOURCE) Routes.ADD_SOURCE else Routes.MAIN
    }

    val bootContext = LocalContext.current

    // A tapped reminder notification asks for a specific channel. Consume it so it fires once and
    // never re-triggers on a later launch.
    val playRequest by app.opentv.core.PlayRequests.channelId.collectAsState()
    LaunchedEffect(playRequest) {
        val id = playRequest
        if (id != null && id != 0L) {
            app.opentv.core.PlayRequests.consume()
            navController.openLivePlayerOverGuide(id)
        }
    }

    // Auto-switch: a scheduled recording started, so move the live view onto the recording file
    // (single-connection safe). Ignore a stale request a long-backgrounded app only now sees.
    val watchRequest by app.opentv.core.RecordingSignals.watch.collectAsState()
    LaunchedEffect(watchRequest) {
        val req = watchRequest ?: return@LaunchedEffect
        app.opentv.core.RecordingSignals.consumeWatch()
        val fresh = System.currentTimeMillis() - req.requestedAtMillis < 10 * 60_000L
        if (req.recordingId != 0L && fresh) {
            val rec = runCatching {
                ServiceLocator.get(bootContext).recordingRepository.byId(req.recordingId)
            }.getOrNull() ?: return@LaunchedEffect
            runCatching {
                navController.switchToRecording(Routes.vodPlayer(MediaKey.Recording(rec.id)))
            }
        }
    }

    // Every cover's badge, from its title's Versions (#181).
    val coverBadges = rememberCoverBadges(ServiceLocator.get(bootContext).titleIndex)
    CompositionLocalProvider(LocalCoverBadges provides coverBadges) {
        ItemOptionsHost(
            navigator = { screen ->
                // Every card is inside a screen's entry, the main screen's being MAIN's. Falling back to
                // the screen on top keeps a card drawn anywhere else working, unguarded, as before.
                val from = screen as? NavBackStackEntry ?: navController.currentBackStackEntry
                val go = from?.let(navController::from)
                val leave: (OptionsDestination) -> Unit = { destination -> go?.open(Routes.of(destination)) }
                leave
            },
        ) {
            Box(Modifier.fillMaxSize()) {
                KeptShell(
                    navController,
                    shell = { entry ->
                        val go = navController.from(entry)
                        val tab by entry.shellTab()
                        MainScreen(
                            isTelevision = isTelevision,
                            providers = providersCarry(sourcesUi.sources),
                            isSyncing = sourcesUi.syncing,
                            loadFailure = sourcesUi.loadFailure,
                            onPlayChannel = { channel -> go.open(Routes.player(channel.id)) },
                            onOpenMovie = { movie ->
                                go.openMovieDetails(movie, vodViewModel.handover)
                            },
                            onOpenSeries = { series ->
                                go.openSeriesDetails(series, vodViewModel.handover)
                            },
                            onResume = { key -> go.open(Routes.vodPlayer(key)) },
                            onAddSource = { go.openAddProvider() },
                            onEditProvider = { go.openEditProvider(it) },
                            onRefresh = sourcesViewModel::refreshAll,
                            onOpenSearch = { go.open(Routes.SEARCH) },
                            onOpenSettings = { go.open(Routes.SETTINGS) },
                            onOpenProviders = { id -> go.openProviders(settingsMemory, id) },
                            onOpenProfiles = { go.open(Routes.PROFILES) },
                            // The player works out where the recording is stored, and follows one still capturing.
                            onPlayRecording = { rec ->
                                go.open(Routes.vodPlayer(MediaKey.Recording(rec.id)))
                            },
                            // Catch-up is a seekable archive stream — plays through the VOD player.
                            onPlayCatchup = { key -> go.open(Routes.vodPlayer(key)) },
                            activeProfileName = activeProfileName,
                            tab = tab,
                            onSelectTab = { navController.selectShellTab(it) },
                        )
                    },
                ) {
                    ScreensNavHost(navController, startDestination = start) {
                        providerRoutes(navController, sourcesViewModel, onAdded = settingsMemory::providerAdded)

                        mainShellRoute()

                        composable(Routes.PROFILES) {
                            ProfilesScreen(
                                viewModel = profilesViewModel,
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable(Routes.SEARCH) { entry ->
                            val go = navController.from(entry)
                            SearchScreen(
                                onPlayChannel = { channel -> go.open(Routes.player(channel.id)) },
                                onPlayMovie = { movie ->
                                    go.open(Routes.vodPlayer(MediaKey.Movie(movie.id)))
                                },
                                onOpenSeries = { series ->
                                    go.openSeriesDetails(series, vodViewModel.handover)
                                },
                                onBack = { navController.popBackStack() },
                                vodViewModel = vodViewModel,
                            )
                        }

                        settingsRoutes(navController, settingsMemory)

                        composable(Routes.CHANNELS) {
                            ChannelManagerScreen(onBack = { navController.popBackStack() })
                        }

                        composable(Routes.PLAYER) { entry ->
                            val channelId = entry.arguments?.getString("channelId")?.toLongOrNull()
                            PlayerScreen(
                                channelId = channelId,
                                onBack = { navController.leaveLivePlayer(entry) },
                            )
                        }

                        composable(Routes.SERIES_DETAIL) { entry ->
                            val go = navController.from(entry)
                            val seriesId = entry.arguments?.getString("seriesId")?.toLongOrNull() ?: return@composable
                            SeriesDetailScreen(
                                seriesId = seriesId,
                                viewModel = vodViewModel,
                                // Owned by this entry, so the page is kept while a player covers it (#758).
                                pageViewModel = seriesPageViewModel(seriesId, vodViewModel),
                                onPlayEpisode = { key -> go.open(Routes.vodPlayer(key)) },
                                onOpenPerson = { name -> go.open(Routes.person(name)) },
                                onOpenSeries = { id -> go.open(Routes.seriesDetail(id)) },
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable(Routes.MOVIE_DETAIL) { entry ->
                            val go = navController.from(entry)
                            val movieId = entry.arguments?.getString("movieId")?.toLongOrNull() ?: return@composable
                            MovieDetailScreen(
                                movieId = movieId,
                                viewModel = vodViewModel,
                                // Owned by this entry, so the page is kept while a player covers it (#758).
                                pageViewModel = moviePageViewModel(movieId, vodViewModel),
                                onPlay = { movie ->
                                    go.open(Routes.vodPlayer(MediaKey.Movie(movie.id)))
                                },
                                onPlayFromStart = { movie ->
                                    go.open(
                                        Routes.vodPlayer(MediaKey.Movie(movie.id), fromStart = true),
                                    )
                                },
                                onPlayAddonStream = { key -> go.open(Routes.vodPlayer(key)) },
                                onOpenMovie = { movie ->
                                    go.openMovieDetails(movie, vodViewModel.handover)
                                },
                                onOpenPerson = { name -> go.open(Routes.person(name)) },
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable(Routes.PERSON) { entry ->
                            val go = navController.from(entry)
                            val name = entry.arguments?.getString("name")?.takeIf { it.isNotBlank() }
                                ?: return@composable
                            PersonScreen(
                                name = name,
                                viewModel = vodViewModel,
                                onOpenMovie = { movie ->
                                    go.openMovieDetails(movie, vodViewModel.handover)
                                },
                                onOpenSeries = { series ->
                                    go.openSeriesDetails(series, vodViewModel.handover)
                                },
                            )
                        }

                        composable(Routes.VOD_PLAYER) { entry ->
                            fun arg(name: String) = entry.arguments?.getString(name)
                                ?.let { java.net.URLDecoder.decode(it, "UTF-8") }.orEmpty()
                            val mediaKey =
                                Routes.vodPlayerKey(
                                    arg("key"),
                                    arg("addon"),
                                    arg("headers"),
                                    arg("addonName"),
                                    arg("binge"),
                                ) ?: return@composable
                            val leaveScope = rememberCoroutineScope()
                            // The player's own, owned by this entry as VodPlayerScreen's default would be.
                            val playerViewModel: VodPlayerViewModel = viewModel()
                            VodPlayerScreen(
                                mediaKey = mediaKey,
                                fromStart = arg("fromStart").toBoolean(),
                                viewModel = playerViewModel,
                                // The page is looked up when Back is pressed rather than as the player opens,
                                // so an early press can't miss it and fall back to plain Back.
                                onBack = {
                                    val graph = ServiceLocator.get(bootContext)
                                    // So the Details Back opens draw their Hero on the first frame (#766).
                                    playerViewModel.handOverTitle(vodViewModel.handover)
                                    navController.leaveVodPlayer(entry, graph.backFromPlayer, leaveScope) {
                                        val catalog = graph.catalogRepository
                                        titlePageFor(mediaKey) { episodeId ->
                                            catalog.episode(episodeId)?.let { catalog.seriesOf(it) }?.id
                                        }
                                    }
                                },
                            )
                        }
                    }
                }

                // What's new and the launch check's update wait for the main screen (launchPromptMayShow).
                // The update gate still sits above the whole nav graph, so an update the viewer checked for
                // in Settings, and its download, show from any screen.
                val route by navController.currentBackStackEntryAsState()
                val routeName = route?.destination?.route
                var whatsNewSettled by remember { mutableStateOf(false) }
                WhatsNewGate(
                    canShow = launchPromptMayShow(routeName) && !askingAboutCrash,
                    onSettled = { whatsNewSettled = true },
                )
                UpdateGate(canShow = launchPromptMayShow(routeName, afterWhatsNew = whatsNewSettled))

                KeepHomeLive(navController, ServiceLocator.get(bootContext).homeKeptLive)

                // Warns in a Side Panel, over any screen, 30s before a recording takes this one over.
                RecordingSwitchWarning()
            }
        }
    }
}

/**
 * Opens Movie Details for [movie], handing the row over so they draw its Hero on the first frame (#766).
 * Handed over only when the page opens: an ignored second press would leave a row behind.
 */
private fun FromScreen.openMovieDetails(movie: Movie, handover: TitleHandover) =
    open(Routes.movieDetail(movie.id), before = { handover.put(movie) })

/** Opens Series Details for [series], handing the row over as [openMovieDetails] does. */
private fun FromScreen.openSeriesDetails(series: Series, handover: TitleHandover) =
    open(Routes.seriesDetail(series.id), before = { handover.put(series) })

/**
 * Detects a ten-foot device.
 *
 * Checked at runtime rather than by shipping a separate leanback build: one APK for phone,
 * tablet, Android TV and Fire TV means one thing to release and one thing to test.
 */
// Not memoised for the process: tests switch between a TV and a phone in one run, and the check is
// two cheap lookups.
fun isRunningOnTelevision(context: Context): Boolean = checkTelevision(context)

private fun checkTelevision(context: Context): Boolean {
    val uiModeManager = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
    val packageManager = context.packageManager
    return packageManager.hasSystemFeature("android.software.leanback") ||
        packageManager.hasSystemFeature("android.hardware.type.television")
}
