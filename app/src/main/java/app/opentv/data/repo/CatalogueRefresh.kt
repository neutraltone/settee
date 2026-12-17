/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import android.util.Log
import app.opentv.R
import app.opentv.core.AppSettings
import app.opentv.core.JourneyTimer
import app.opentv.core.JourneyTimer.Journey
import app.opentv.core.ReportedSource
import app.opentv.core.UnfinishedRefreshes
import app.opentv.core.ViewerError
import app.opentv.core.waiting
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Every Catalogue Refresh goes through here, whatever asked for it. Callers say which [Trigger] they
 * are; what to fetch, in what order and how fresh is fresh enough is decided here, so the triggers
 * can't drift apart. [CatalogRepository] still does each provider's fetching and merging.
 */
// One refresh() per trigger is the point of the module, so its count grows with the triggers. sources
// writes each provider's refresh result on its row, since CatalogRepository is already too large to.
@Suppress("TooManyFunctions", "LongParameterList")
class CatalogueRefresh(
    private val catalog: CatalogRepository,
    private val sources: SourceRepository,
    private val guide: EpgRepository,
    private val settings: AppSettings,
    private val rescanSeriesRules: suspend () -> Unit,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    /** Times each refresh of every provider, as the `catalogue-refresh` journey (ADR 0010). */
    private val journeys: JourneyTimer? = null,
    /**
     * Waits until Room observes every table (#844; docs/ARCHITECTURE.md): installing the triggers
     * needs the write lock, so a screen's first read would otherwise wait behind a long write.
     */
    private val everyTableObserved: suspend () -> Unit = {},
    /** Keeps a marker of every refresh running, for one the process dies in to be reported (#848). */
    private val unfinished: UnfinishedRefreshes? = null,
) {
    sealed interface Trigger {
        /** The fixed word a report of a refresh that never finished names this trigger by (#848). */
        val tag: String

        /** Everything, for every enabled provider. */
        sealed interface Catalogue : Trigger

        data object Periodic : Catalogue {
            override val tag get() = "periodic"
        }

        /** Refresh now in Settings and Home's refresh: the viewer asked, so the guide is forced. */
        data object Manual : Catalogue {
            override val tag get() = "manual"
        }

        /**
         * A [Manual] refresh run again after Android stopped it part way (#817): forced still, but
         * the guides downloaded since the viewer pressed Refresh, at [pressedAt], are kept, so a
         * rerun doesn't start the guide over.
         */
        data class ManualAgain(val pressedAt: Long) : Catalogue {
            override val tag get() = "manual-again"
        }

        companion object {
            /**
             * The manual refresh the viewer pressed at [pressedAt] (0 when unknown); [again] when this
             * is a rerun of one Android stopped.
             */
            fun manual(pressedAt: Long, again: Boolean): Catalogue =
                if (again && pressedAt > 0) ManualAgain(pressedAt) else Manual
        }

        /**
         * On the TV or from a phone: channels now, to show the login works, the guide afterwards.
         * Without [keepIfFails], a provider whose channels don't load is removed again: a phone puts
         * the details right and sends them again, and can't say which provider it means, so keeping
         * the first would make that try a second copy.
         */
        data class ProviderAdded(val source: Source, val keepIfFails: Boolean = true) : Trigger {
            override val tag get() = "provider-added"
        }

        /**
         * The first provider, saved while none was: [ProviderAdded], with movies and shows fetched
         * straight after the guide and each step's progress in [State.setup].
         */
        data class Setup(val source: Source) : Trigger {
            override val tag get() = "setup"
        }

        data object OpenedMoviesOrShows : Trigger {
            override val tag get() = "opened-vod"
        }

        sealed interface GuideOnly : Trigger

        data object AppLaunch : GuideOnly {
            override val tag get() = "app-launch"
        }

        data object GuideSettings : GuideOnly {
            override val tag get() = "guide-settings"
        }
    }

    sealed interface Outcome {
        data class Refreshed(
            val channels: Int,
            val guide: EpgRepository.SyncSummary,
            /** Why each provider whose channels couldn't be downloaded failed, by source id. */
            val failures: Map<Long, ViewerError> = emptyMap(),
        ) : Outcome {
            val providerProblems: Int get() = failures.size
            val feedProblems: Int get() = guide.feedsFailed
            val problems: Int get() = providerProblems + feedProblems
        }

        sealed interface Added : Outcome

        data class ChannelsLoaded(val channels: Int) : Added

        data class AddFailed(val reason: ViewerError) : Added

        /** Setup was undone before the channels came in: the provider is gone, as if never saved. */
        data object Undone : Outcome

        /** The background half of adding a provider. */
        data class GuideLoaded(val guide: EpgRepository.SyncSummary) : Outcome

        data class GuideRefreshed(val guide: EpgRepository.SyncSummary) : Outcome

        /** How many providers were downloaded; the others kept what's stored. */
        data class VodChecked(val fetched: Int) : Outcome
    }

    /**
     * What screens show. [refreshing] covers the periodic and manual refreshes, which run as
     * background work the screen can't otherwise see; [last] is the latest of those or of adding a
     * provider, not the guide-only and Movies-and-Shows checks, which their callers answer themselves.
     */
    data class State(
        val refreshing: Boolean = false,
        val refreshingChannels: Boolean = false,
        /** Movies and shows downloading, whatever started it; [loadingVod] is only Movies or Shows opening. */
        val refreshingMoviesAndShows: Boolean = false,
        val loadingVod: Boolean = false,
        val refreshingGuide: Boolean = false,
        /** How far through the running guide pass is, 0 to 1; null when there isn't one. */
        val guideProgress: Float? = null,
        val last: Outcome? = null,
        /** The running or latest [Trigger.Setup]; null until one starts. */
        val setup: Setup? = null,
        val vodFailures: VodFailures = VodFailures(),
    )

    /**
     * Each provider whose latest download of its movies or of its shows failed, with why, whatever
     * trigger fetched it, so a tab with nothing to show can say. A download of that list that works
     * takes the provider off again. Kept apart: one list can fail while the other arrives.
     */
    data class VodFailures(
        val movies: Map<Long, ViewerError> = emptyMap(),
        val shows: Map<Long, ViewerError> = emptyMap(),
        /**
         * What each failed list was worded from, for Setup sharing the download, which words it with
         * its own step's sentence rather than the tab's.
         */
        private val movieCauses: Map<Long, Throwable> = emptyMap(),
        private val showCauses: Map<Long, Throwable> = emptyMap(),
    ) {
        fun after(sourceId: Long, vod: VodFetch) = VodFailures(
            movies.after(sourceId, vod.movies),
            shows.after(sourceId, vod.shows),
            movieCauses.causesAfter(sourceId, vod.movies),
            showCauses.causesAfter(sourceId, vod.shows),
        )

        /** The cause of [sourceId]'s failed [step] list, where there is one. */
        fun causeOf(sourceId: Long, step: SetupStep): Throwable? =
            (if (step == SetupStep.MOVIES) movieCauses else showCauses)[sourceId]

        private fun Map<Long, Throwable>.causesAfter(sourceId: Long, list: ListFetch?) = when {
            list == null -> this
            list.cause == null -> this - sourceId
            else -> this + (sourceId to list.cause)
        }

        private fun Map<Long, ViewerError>.after(sourceId: Long, list: ListFetch?) = when {
            list == null -> this
            list.failure == null -> this - sourceId
            else -> this + (sourceId to list.failure)
        }
    }

    /** Where a [Trigger.Setup] has got to. [steps] are the ones that apply, in the order they run. */
    data class Setup(
        val steps: List<SetupStep>,
        val running: SetupStep? = steps.first(),
        /** How full the bar is, 0 to 1; see [SetupBar]. */
        val bar: Float = 0f,
        /**
         * How many the running step has found so far, where it can tell: the guide's programmes. A
         * guide can't always move the bar, and a count going up still shows it's arriving.
         */
        val found: Int = 0,
        val done: List<StepDone> = emptyList(),
        val finished: Boolean = false,
        /** The login failed, so setup stopped: the provider is gone, and the form says why. */
        val loginFailed: Boolean = false,
    ) {
        /** The steps that didn't load, for the finished screen to say so. */
        val failed: List<SetupStep> get() = done.filter { it.failed }.map { it.step }
    }

    /**
     * A finished Setup step: how many it found ([of] how many, for the guide's channels), or that it
     * failed, with why where it's known.
     */
    data class StepDone(
        val step: SetupStep,
        val count: Int,
        val of: Int? = null,
        val failed: Boolean = false,
        val failure: ViewerError? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val refreshes = AtomicInteger()
    private val vodChecks = AtomicInteger()
    private val guideBuilds = AtomicInteger()
    private val channelUpdates = AtomicInteger()
    private val vodUpdates = AtomicInteger()

    private val providerTurns = ConcurrentHashMap<Long, Mutex>()
    private val liveDownloads = OneAtATime<CatalogRepository.SyncResult>()
    private val vodDownloads = OneAtATime<Job?>()

    /** The latest [Trigger.Setup], for [undoSetup]; null once undone. */
    private val setupRunning = AtomicReference<SetupJobs?>()

    /** Serialises the guide: feeds are shared by every provider, so overlapping passes download twice. */
    private val guideLock = Mutex()

    /** When the guide pass in progress started; 0 when there isn't one. */
    private val guidePassStarted = AtomicLong()

    suspend fun refresh(trigger: Trigger.Catalogue): Outcome.Refreshed {
        var outcome: Outcome.Refreshed? = null
        // Finishing and the result are one state, so a result equal to the last still reaches screens.
        return marking(refreshes, { copy(refreshing = it, last = outcome ?: last) }) {
            watching(trigger) { refreshEverything(trigger) }.also { outcome = it }
        }
    }

    private suspend fun refreshEverything(trigger: Trigger.Catalogue): Outcome.Refreshed {
        journeys?.start(Journey.CATALOGUE_REFRESH)
        var channels = 0
        val failures = LinkedHashMap<Long, ViewerError>()
        val enabled = catalog.enabledSources()
        val everyProvider = PhaseTag.everyProvider(enabled)
        for ((index, source) in enabled.withIndex()) {
            val provider = PhaseTag.provider(index, source)
            // Already-fetched rows are left untouched by a switch that's off: turning the type
            // back on and refreshing restores it.
            val live = if (settings.liveEnabled.value) {
                phase(Phase.CHANNELS, provider, failed = { it is CatalogRepository.SyncResult.Failed }) {
                    live(source)
                }
            } else {
                CatalogRepository.SyncResult.Success(0, 0, 0)
            }
            when (live) {
                is CatalogRepository.SyncResult.Failed -> failures[source.id] = live.reason
                is CatalogRepository.SyncResult.Success -> {
                    channels += live.channelCount
                    // Nobody is watching this one, and waiting lets providers take turns.
                    phase(Phase.MOVIES_AND_SHOWS, provider) { vod(source, waitForNewEpisodes = true) }
                }
            }
        }
        val summary = when (trigger) {
            Trigger.Periodic -> syncGuide(force = false, timed = everyProvider)
            Trigger.Manual -> syncGuide(force = true, timed = everyProvider)
            is Trigger.ManualAgain ->
                syncGuide(force = true, timed = everyProvider, fetchedSince = trigger.pressedAt)
        }
        // Written, guide and all: the rescan after is the recordings', not the catalogue's. A
        // refresh of providers of more than one kind isn't any one kind's.
        val kind = ReportedSource.of(enabled.map { it.kind }.distinct().singleOrNull())
        journeys?.end(Journey.CATALOGUE_REFRESH, kind, refreshSize = watched()?.size())?.let { took ->
            logPhase(Phase.CATALOGUE_REFRESH, everyProvider, took, PhaseOutcome.OK)
        }
        phase(Phase.SERIES_RULES, everyProvider) { rescan() }
        return Outcome.Refreshed(channels, summary, failures)
    }

    // In the module's scope: whoever asked leaving must not cost the provider its guide and rescan.
    suspend fun refresh(trigger: Trigger.ProviderAdded): Outcome.Added = scope.async {
        watching(trigger) { addProvider(trigger) }
    }.await()

    private suspend fun addProvider(trigger: Trigger.ProviderAdded): Outcome.Added {
        // Before anything else, so a login that fails doesn't leave another account's record behind.
        settings.setVodFetchedAtMillis(trigger.source.id, 0L)
        val outcome = when (val result = phase(Phase.CHANNELS, null) { live(trigger.source) }) {
            is CatalogRepository.SyncResult.Failed -> Outcome.AddFailed(result.reason)
            is CatalogRepository.SyncResult.Success -> Outcome.ChannelsLoaded(result.channelCount)
        }
        if (outcome is Outcome.AddFailed && !trigger.keepIfFails) catalog.deleteSource(trigger.source.id)
        _state.update { it.copy(last = outcome) }
        if (outcome is Outcome.ChannelsLoaded) {
            scope.launch {
                watching(trigger) {
                    runCatching { syncGuide(force = false) }
                        .onSuccess { summary -> _state.update { it.copy(last = Outcome.GuideLoaded(summary)) } }
                        .onFailure { Log.w(TAG, "Guide failed to load for a new provider", it) }
                    phase(Phase.SERIES_RULES, null) { rescan() }
                }
            }
        }
        return outcome
    }

    suspend fun refresh(trigger: Trigger.Setup): Outcome {
        val source = trigger.source
        // The channels always run: they're what proves the login works.
        val steps = buildList {
            add(SetupStep.CHANNELS)
            // The guide is only for live channels.
            if (settings.liveEnabled.value) add(SetupStep.GUIDE)
            if (source.kind.carriesMoviesAndShows) {
                if (settings.moviesEnabled.value) add(SetupStep.MOVIES)
                if (settings.seriesEnabled.value) add(SetupStep.SHOWS)
            }
        }
        // Before anything suspends, so the screen opening next never sees the last try's state.
        val run = SetupRun(steps)
        val jobs = SetupJobs(source.id).also { setupRunning.set(it) }
        val channels = scope.async { watching(trigger) { setUp(source, steps, run, jobs) } }
        jobs.channels = channels
        return try {
            channels.await()
        } catch (e: CancellationException) {
            // Whoever asked being cancelled is theirs to hear; only undoing answers Undone.
            currentCoroutineContext().ensureActive()
            if (!jobs.undoing) throw e
            jobs.undone.await()
            Outcome.Undone
        }
    }

    /**
     * Takes back the latest [Trigger.Setup], as the viewer going back from the step after saving its
     * provider: stops its steps and this provider's downloads, then removes the provider and all it
     * saved, as if it had never been saved. Waits for the downloads to let go first, so none writes
     * after the provider has gone; that's also why the form can't save again until this returns.
     * Returns the provider it removed; null when there was no Setup to take back.
     */
    suspend fun undoSetup(): Long? {
        val jobs = setupRunning.getAndSet(null) ?: return null
        jobs.undoing = true
        jobs.channels?.cancelAndJoin()
        // Set by the time the channels' coroutine is over, if it got as far as starting them.
        jobs.steps?.cancelAndJoin()
        liveDownloads.cancel(jobs.sourceId)
        vodDownloads.cancel(jobs.sourceId)
        val turns = providerTurns.getOrPut(jobs.sourceId) { Mutex() }
        turns.takingTurn { catalog.deleteSource(jobs.sourceId) }
        settings.setSetupSourceId(0L)
        settings.setVodFetchedAtMillis(jobs.sourceId, 0L)
        _state.update { it.copy(setup = null, last = null) }
        jobs.undone.complete(Unit)
        return jobs.sourceId
    }

    /** What [undoSetup] stops: the channels, then the steps after them, of one provider's Setup. */
    private class SetupJobs(val sourceId: Long) {
        @Volatile var channels: Deferred<Outcome.Added>? = null

        @Volatile var steps: Job? = null

        @Volatile var undoing = false
        val undone = CompletableDeferred<Unit>()
    }

    private suspend fun setUp(source: Source, steps: List<SetupStep>, run: SetupRun, jobs: SetupJobs): Outcome.Added {
        settings.setVodFetchedAtMillis(source.id, 0L)
        settings.setSetupSourceId(source.id)
        val outcome = when (val result = phase(Phase.CHANNELS, null) { live(source) }) {
            is CatalogRepository.SyncResult.Failed -> Outcome.AddFailed(result.reason)
            is CatalogRepository.SyncResult.Success -> Outcome.ChannelsLoaded(result.channelCount)
        }
        _state.update { it.copy(last = outcome) }
        if (outcome is Outcome.AddFailed) {
            // A provider that never loaded isn't there yet: the form's next try is the first provider
            // again, and a restart opens on the provider choice rather than an empty Home.
            catalog.deleteSource(source.id)
            run.update { copy(running = null, loginFailed = true) }
        }
        // Gone or a provider now, either way not a leftover.
        settings.setSetupSourceId(0L)
        if (outcome is Outcome.ChannelsLoaded) {
            run.stepDone(StepDone(SetupStep.CHANNELS, outcome.channels))
            jobs.steps = scope.launch { watching(Trigger.Setup(source)) { setUpTheRest(source, steps, run) } }
        }
        return outcome
    }

    /** Setup's steps after the channels, the guide, movies and shows, each in turn. */
    private suspend fun setUpTheRest(source: Source, steps: List<SetupStep>, run: SetupRun) {
        // One step after another, never two at once: two big downloads compete for a
        // Stick's 1 GB and its network.
        if (SetupStep.GUIDE in steps) {
            run.running(SetupStep.GUIDE)
            // Reported as adding a provider does, so whoever left for Live TV hears how the
            // guide went the way they would have without Setup.
            var thrown: Throwable? = null
            val guide = runCatching {
                syncGuide(force = false) { done ->
                    run.update {
                        copy(bar = run.bar.advance(SetupStep.GUIDE, done.share), found = done.programmes)
                    }
                }
            }
                .onSuccess { summary -> _state.update { it.copy(last = Outcome.GuideLoaded(summary)) } }
                .onFailure {
                    Log.w(TAG, "Guide failed to load during setup", it)
                    thrown = it
                }
                .getOrNull()
            // Only when nothing came through: one dead feed among good ones still gives a guide.
            val failed = guide == null || (guide.feedsSucceeded == 0 && guide.feedsFailed > 0)
            val failure = thrown?.let { setupFailure(it, SetupStep.GUIDE) } ?: guide?.failure
            val step = StepDone(
                SetupStep.GUIDE,
                guide?.channelsMatched ?: 0,
                guide?.channelsTotal,
                failed,
                failure = failure.takeIf { failed },
            )
            run.stepDone(step)
        }
        phase(Phase.MOVIES_AND_SHOWS, null) { vod(source, waitForNewEpisodes = false, setup = run) }
        run.sharedListsDone(source)
        run.update { copy(running = null, finished = true, bar = run.bar.finish()) }
        phase(Phase.SERIES_RULES, null) { rescan() }
    }

    /** One [Trigger.Setup]'s steps and bar, kept in [State.setup] as they move. */
    private inner class SetupRun(steps: List<SetupStep>) {
        val bar = SetupBar(steps)
        private val steps = steps

        init {
            _state.update { it.copy(setup = Setup(steps)) }
        }

        fun update(change: Setup.() -> Setup) = _state.update { it.copy(setup = it.setup?.change()) }

        /** [step] starts, with nothing found yet. */
        fun running(step: SetupStep) = update { copy(running = step, found = 0) }

        fun stepDone(step: StepDone) = update {
            copy(done = done + step, bar = this@SetupRun.bar.advance(step.step, 1f))
        }

        /**
         * Movies and shows this setup didn't fetch itself: another refresh's download was running
         * (Movies opened during the guide) and setup shared it. They count what's stored now, and
         * failed only if that download didn't leave them fresh.
         */
        suspend fun sharedListsDone(source: Source) {
            val missing = listOf(SetupStep.MOVIES, SetupStep.SHOWS)
                .filter { step -> step in steps && _state.value.setup?.done?.none { it.step == step } == true }
            for (step in missing) {
                val failed = vodIsStale(source)
                // Worded again from what the shared download threw, with this step's own sentence.
                val failures = _state.value.vodFailures
                val failure = (if (step == SetupStep.MOVIES) failures.movies else failures.shows)[source.id]
                    ?.let { worded -> failures.causeOf(source.id, step)?.let { setupFailure(it, step) } ?: worded }
                stepDone(StepDone(step, catalog.storedCount(source.id, step), failed = failed, failure = failure))
            }
        }

        /** Movies then shows, those of them in this setup, as one shared download's worth. */
        suspend fun fetchLists(source: Source): VodFetch {
            val movies = list(SetupStep.MOVIES) { catalog.fetchMovies(source, it) }
            val shows = list(SetupStep.SHOWS) { catalog.fetchShows(source, it) }
            return VodFetch.of(movies, shows)
        }

        private suspend fun list(
            step: SetupStep,
            fetch: suspend ((CatalogRepository.SaveProgress) -> Unit) -> ListFetch,
        ) = if (step in steps) {
            running(step)
            fetch { saving ->
                update { copy(bar = this@SetupRun.bar.saving(step, saving.share), found = saving.saved) }
            }
                .also { list ->
                    val failure = list.cause?.let { setupFailure(it, step) } ?: list.failure
                    stepDone(StepDone(step, list.count, failed = !list.complete, failure = failure))
                }
        } else {
            null
        }
    }

    suspend fun refresh(trigger: Trigger.OpenedMoviesOrShows): Outcome.VodChecked {
        val wanted = settings.moviesEnabled.value || settings.seriesEnabled.value
        // Whether or not the list is due a fetch: tied to the fetch alone, it ran at most twice a day.
        if (settings.moviesEnabled.value) catalog.fillEveryProvidersGenres()
        // Only Xtream has movies and shows; the others would flash "Loading" over nothing.
        val stale = catalog.enabledSources().filter { wanted && it.kind.carriesMoviesAndShows && vodIsStale(it) }
        if (stale.isEmpty()) return Outcome.VodChecked(0)
        return marking(vodChecks, { copy(loadingVod = it) }) { watching(trigger) { checkVod(stale) } }
    }

    private suspend fun checkVod(stale: List<Source>): Outcome.VodChecked {
        // Checked again each time: a big provider's list takes minutes, and another refresh
        // may have fetched the next one by the time its turn comes.
        val fetching = stale.filter { source ->
            vodIsStale(source).also {
                // The viewer is looking at a spinner, so New Episode detection doesn't hold it up.
                if (it) phase(Phase.MOVIES_AND_SHOWS, null) { vod(source, waitForNewEpisodes = false) }
            }
        }
        return Outcome.VodChecked(fetching.size)
    }

    suspend fun refresh(trigger: Trigger.GuideOnly): Outcome.GuideRefreshed = watching(trigger) {
        if (trigger == Trigger.AppLaunch && settings.moviesEnabled.value) catalog.fillEveryProvidersGenres()
        Outcome.GuideRefreshed(syncGuide(force = trigger == Trigger.GuideSettings))
    }

    /**
     * Runs [block] as a refresh started by [trigger], on the marker of the refreshes running (#848) until
     * it ends, however it ends: cancelled, as WorkManager stopping the worker does, included. Its phases
     * find it through the coroutine's context, which a coroutine started in [scope] doesn't share, so
     * work this goes on in the background is watched there on its own.
     */
    private suspend fun <T> watching(trigger: Trigger, block: suspend () -> T): T {
        val refresh = unfinished?.begin(trigger.tag) ?: return block()
        try {
            return withContext(Watched(refresh)) { block() }
        } finally {
            refresh.end()
        }
    }

    /** The refresh this coroutine is part of, on the marker; null when none is. */
    private suspend fun watched(): UnfinishedRefreshes.Refresh? = currentCoroutineContext()[Watched]?.refresh

    /** Which running refresh a coroutine is part of, for its phases to say how far it has got. */
    private class Watched(val refresh: UnfinishedRefreshes.Refresh) : AbstractCoroutineContextElement(Watched) {
        companion object Key : CoroutineContext.Key<Watched>
    }

    /**
     * Marks something as running in [state] while [block] runs. The count is changed outside
     * `update`, whose lambda runs again whenever it loses a race, and read inside it, so the
     * last to write always saw the latest count.
     */
    private suspend fun <T> marking(count: AtomicInteger, mark: State.(Boolean) -> State, block: suspend () -> T): T {
        count.incrementAndGet()
        _state.update { it.mark(count.get() > 0) }
        try {
            return block()
        } finally {
            count.decrementAndGet()
            _state.update { it.mark(count.get() > 0) }
        }
    }

    /**
     * Why Setup's [step] didn't load, for its finished screen: the step's own sentence, which says
     * Settee will try again, where [error] says nothing more a viewer could act on.
     */
    private fun setupFailure(error: Throwable, step: SetupStep): ViewerError {
        // A list too big for the heap is about this hardware, not the provider, as the channels' is.
        if (error is OutOfMemoryError) {
            val tv = R.string.error_channel_list_memory_tv
            return catalog.wording.ofHardware(tv, R.string.error_channel_list_memory_device, OUT_OF_MEMORY)
        }
        val fallback = when (step) {
            SetupStep.MOVIES -> R.string.setup_failed_movies
            SetupStep.SHOWS -> R.string.setup_failed_shows
            // The channels never get here: a login that fails goes back to the form.
            SetupStep.GUIDE, SetupStep.CHANNELS -> R.string.setup_failed_guide
        }
        return catalog.wording.ofProvider(error, fallback)
    }

    private fun vodIsStale(source: Source) = clock() - settings.vodFetchedAtMillis(source.id) >= VOD_FRESH_MILLIS

    /**
     * Saved on the provider by whichever trigger downloaded, inside the shared download so a second
     * caller doesn't write it twice: a later success replaces an old failure, and screens read it there.
     */
    private suspend fun live(source: Source): CatalogRepository.SyncResult = liveDownloads.share(source) {
        val fetched = marking(channelUpdates, { copy(refreshingChannels = it) }) {
            everyTableObserved()
            catalog.fetchLive(source, clock())
        }
        fetched.also { result ->
            val failure = (result as? CatalogRepository.SyncResult.Failed)?.reason
            runCatching { sources.saveRefreshResult(source.id, failure) }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Couldn't save how source ${source.id}'s refresh went", e)
            }
        }
    }.also { result ->
        // Counted for each refresh that waited on it, sharing or not: it's how many each of them wrote.
        (result as? CatalogRepository.SyncResult.Success)?.let { watched()?.channels(it.channelCount) }
    }

    /** With [setup], movies and shows are fetched as its steps, those it has only. */
    private suspend fun vod(source: Source, waitForNewEpisodes: Boolean, setup: SetupRun? = null) {
        val detecting = vodDownloads.share(source) {
            val now = clock()
            val vod = runCatching {
                // A refresh's list of providers can be minutes old by the time this one's turn comes,
                // and the old account's titles would overwrite the new one's.
                if (!catalog.holdsAccountOf(source)) return@share null
                marking(vodUpdates, { copy(refreshingMoviesAndShows = it) }) {
                    everyTableObserved()
                    setup?.fetchLists(source) ?: catalog.fetchVod(source, now)
                }
            }.getOrElse { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Movies and shows failed for source ${source.id}", e)
                _state.update {
                    it.copy(vodFailures = it.vodFailures.after(source.id, vodFailed(e, catalog.wording, settings)))
                }
                return@share null
            }
            _state.update { it.copy(vodFailures = it.vodFailures.after(source.id, vod)) }
            // Recorded by whichever refresh fetched, so opening Movies straight after doesn't repeat it.
            // Failing to must not cost the shows below their one chance at New Episode detection.
            runCatching {
                if (vod.complete) {
                    settings.setVodFetchedAtMillis(source.id, now)
                    // After the write, not before: saving a provider then clears this record, so
                    // whichever order the two land in, a new account's titles never look fresh.
                    if (!catalog.holdsAccountOf(source)) settings.setVodFetchedAtMillis(source.id, 0L)
                }
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Couldn't record the movies and shows for source ${source.id}", e)
            }
            if (vod.updated.isEmpty()) return@share null
            scope.launch {
                // Its panel requests take the provider's turn like any other download.
                providerTurns.getValue(source.id).takingTurn {
                    runCatching { catalog.detectNewEpisodes(source, vod.updated, now) }
                        .onFailure { Log.w(TAG, "New Episode detection failed for source ${source.id}", it) }
                }
            }
        }
        // Each caller's own rule, whoever started the download they're sharing.
        if (waitForNewEpisodes) detecting?.join()
    }

    /**
     * Guide passes take turns. One forced while another runs leaves out the feeds that pass has just
     * downloaded, since they're as fresh as the viewer could ask, but still downloads any it skipped.
     * Every pass is marked, with how far through it is, whichever trigger started it: the periodic
     * refresh's pass is the one most often running while someone browses. A refresh's pass logs the
     * guide and matching as phases for the providers [timed]. A forced pass leaves out the feeds
     * downloaded since [fetchedSince] too.
     */
    private suspend fun syncGuide(
        force: Boolean,
        timed: PhaseTag? = null,
        fetchedSince: Long? = null,
        progress: (EpgRepository.SyncProgress) -> Unit = {},
    ): EpgRepository.SyncSummary {
        val runningSince = guidePassStarted.get()
        val watched = watched()
        // From before taking the guide's turn, so the guide's phase counts waiting for another pass.
        val guideBegun = begin(timed)
        // Inside the phase, so a slow wait is the guide's time, not lost between phases.
        everyTableObserved()
        return guideLock.takingTurn {
            val now = clock()
            guidePassStarted.set(now)
            try {
                marking(guideBuilds, { copy(refreshingGuide = it, guideProgress = if (it) guideProgress else null) }) {
                    // Either is as fresh as the viewer asked for, so the earlier leaves out both.
                    val skip = listOfNotNull(runningSince.takeIf { it > 0 }, fetchedSince)
                        .minOrNull()
                        ?.takeIf { force }
                    val written = phase(Phase.GUIDE, timed, begun = guideBegun, failed = { it.anyFailed }) {
                        guide.writeGuides(now, force, skipFetchedSince = skip) { done ->
                            _state.update { it.copy(guideProgress = done.share) }
                            watched?.guideEntries(done.programmes)
                            progress(done)
                        }
                    }
                    phase(Phase.MATCHING, timed) { written.match() }
                        .also { summary -> watched?.guideEntries(summary.programmesWritten) }
                }
            } finally {
                guidePassStarted.set(0)
            }
        }
    }

    /**
     * Holds this lock while [block] runs, marking the wait for it, behind another download or guide
     * pass, as waiting rather than the running journeys' own time.
     */
    private suspend fun <T> Mutex.takingTurn(block: suspend () -> T): T {
        when {
            tryLock() -> Unit
            journeys == null -> lock()
            else -> journeys.waiting { lock() }
        }
        try {
            return block()
        } finally {
            unlock()
        }
    }

    /** A phase of the refresh for [tag]'s providers starting now, or null when nothing's timed. */
    private fun begin(tag: PhaseTag?): JourneyTimer.Part? = tag?.let { journeys?.part(Journey.CATALOGUE_REFRESH) }

    /**
     * Runs one phase of a refresh of every provider, [begun] when it started, and logs how long it
     * took and how it went, for the Stick's measurements to read in a release build too
     * (docs/PERFORMANCE.md): [failed] says whether its result was a failure the refresh carries on
     * past, as a provider's channels failing is.
     */
    private suspend inline fun <T> phase(
        name: Phase,
        tag: PhaseTag?,
        begun: JourneyTimer.Part? = begin(tag),
        failed: (T) -> Boolean = { false },
        block: () -> T,
    ): T {
        // Whatever the trigger, so the marker says how far a refresh the process died in had got (#848).
        watched()?.reached(name.tag, guide = name == Phase.GUIDE)
        if (tag == null || begun == null) return block()
        var outcome = PhaseOutcome.THREW
        try {
            return block().also { outcome = if (failed(it)) PhaseOutcome.FAILED else PhaseOutcome.OK }
        } catch (e: CancellationException) {
            outcome = PhaseOutcome.CANCELLED
            throw e
        } finally {
            logPhase(name, tag, begun.done(), outcome)
        }
    }

    private fun logPhase(name: Phase, tag: PhaseTag, took: JourneyTimer.TimeTaken, outcome: PhaseOutcome) {
        val waited = took.waitedMillis?.let { " waited_ms=$it" }.orEmpty()
        val time = "ms=${took.totalMillis}$waited"
        Log.i(TAG, "phase=${name.tag} provider=${tag.provider} kind=${tag.kind} $time outcome=${outcome.tag}")
    }

    /** A rule that can't be booked must not fail the refresh that revealed it. */
    private suspend fun rescan() {
        runCatching { rescanSeriesRules() }.onFailure { Log.w(TAG, "Series rule rescan failed", it) }
    }

    /**
     * One download of a part of a provider at a time: a second request awaits the running one and gets
     * its result, and a provider's parts take turns. It runs in [scope], not the caller's, so whoever
     * asked first leaving the screen doesn't take the download away from the rest.
     */
    private inner class OneAtATime<T> {
        private val running = HashMap<Source, Deferred<T>>()

        suspend fun share(source: Source, fetch: suspend () -> T): T {
            // Changed login details need their own download.
            val key = source.details()
            val turns = providerTurns.getOrPut(source.id) { Mutex() }
            val download = synchronized(running) {
                running.getOrPut(key) {
                    scope.async {
                        try {
                            turns.takingTurn { fetch() }
                        } finally {
                            synchronized(running) { running.remove(key) }
                        }
                    }
                }
            }
            return download.await()
        }

        /** Stops [sourceId]'s downloads, and waits for them to let go. */
        suspend fun cancel(sourceId: Long) {
            val downloads = synchronized(running) { running.filterKeys { it.id == sourceId }.values.toList() }
            downloads.forEach { it.cancelAndJoin() }
        }
    }

    private companion object {
        const val TAG = "CatalogueRefresh"
        const val VOD_FRESH_MILLIS = 12L * 60 * 60 * 1000
        const val OUT_OF_MEMORY = "OutOfMemory"
    }
}

/** A refresh's phases, by the name their log line gives them (docs/PERFORMANCE.md). */
private enum class Phase(val tag: String) {
    CHANNELS("channels"),
    MOVIES_AND_SHOWS("movies-and-shows"),
    GUIDE("guide"),
    MATCHING("matching"),
    CATALOGUE_REFRESH(Journey.CATALOGUE_REFRESH.tag),
    SERIES_RULES("series-rules"),
}

/**
 * How a phase went: [FAILED] when its result was a failure the refresh carries on past, [THREW] and
 * [CANCELLED] when the refresh stops there, with no lines after.
 */
private enum class PhaseOutcome(val tag: String) {
    OK("ok"),
    FAILED("failed"),
    THREW("threw"),
    CANCELLED("cancelled"),
}

/**
 * Which providers a phase line is about, without saying which, since logs end up in bug reports:
 * [provider] is the provider's place in the refresh, from 1, or `all`, and [kind] their kind's
 * [ReportedSource.tag], `mixed` for more than one kind, `none` for none and `other` for a kind with no tag.
 */
private class PhaseTag private constructor(val provider: String, val kind: String) {
    companion object {
        fun provider(index: Int, source: Source) = PhaseTag("${index + 1}", kindOf(listOf(source.kind)))

        fun everyProvider(sources: List<Source>) = PhaseTag("all", kindOf(sources.map { it.kind }))

        private fun kindOf(kinds: List<SourceKind>): String {
            val distinct = kinds.distinct()
            return when (distinct.size) {
                0 -> "none"
                1 -> ReportedSource.of(distinct.single())?.tag ?: "other"
                else -> "mixed"
            }
        }
    }
}

/** Only what reaches the provider: the name and the sync time moving on change nothing there. */
private fun Source.details() = copy(name = "", enabled = true, lastCatalogSyncMillis = 0L)

/** Whether [source] is still enabled with the login it was read with; a new live format is the same account. */
private suspend fun CatalogRepository.holdsAccountOf(source: Source) = enabledSources().any {
    it.id == source.id &&
        it.url == source.url &&
        it.username == source.username &&
        it.password == source.password &&
        it.macAddress == source.macAddress
}
