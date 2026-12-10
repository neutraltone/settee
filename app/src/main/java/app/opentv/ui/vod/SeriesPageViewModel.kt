/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.opentv.core.ViewerError
import app.opentv.data.model.Series
import app.opentv.data.repo.CoverStatus
import app.opentv.data.repo.EpisodeStatuses
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Opened
import app.opentv.data.repo.SeriesMainAction
import app.opentv.data.repo.ShowEpisodes
import app.opentv.data.repo.TitleCover
import app.opentv.ui.VodViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything Series Details draws, as one value. [ready] is the first showing's gate: until it passes the
 * page shows [LoadingDetail], or the Hero of [handedOver] when whatever opened it handed one over (#766),
 * and once it has it stays passed, so the page then only updates in place.
 */
data class SeriesPage(
    val series: Series? = null,
    val gone: Boolean = false,
    /** The provider was asked and listed no episodes. */
    val noEpisodes: Boolean = false,
    /** Why the episodes didn't come, when every fetch for the show's Versions failed. */
    val failure: ViewerError? = null,
    val fromAddons: Boolean = false,
    /** The seasons the Provider lacks have been looked for (#683). */
    val addonSeasons: Boolean = false,
    /** Every Version's fetch on opening has ended. */
    val fetched: Boolean = false,
    /** The show's stored episodes across its Versions (#181); null until first read. */
    val episodes: ShowEpisodes? = null,
    val statuses: EpisodeStatuses = EpisodeStatuses(),
    val mainAction: SeriesMainAction? = null,
    val status: CoverStatus? = null,
    /** The Versions read for the main episode, with that episode's key. */
    val versions: Pair<MediaKey, PageVersions>? = null,
    /** More like this; null while it's being picked. */
    val suggestions: List<TitleCover>? = null,
    val ready: Boolean = false,
    /** The show as whatever opened the page had it ([TitleHandover]), to draw the Hero from until [series] is read. */
    val handedOver: Series? = null,
)

/**
 * The state of one Series Details, owned by its back stack entry (#758), so it lives while a player
 * covers the page and is drawn at once on Back, rather than read again from nothing: NavHost composes only
 * the entry on top, so state the page held itself was gone by then. Popping the entry clears it.
 *
 * The show is opened, which asks its provider, once per entry and again only for Try again. Everything
 * else is read from what's stored, and read again while the page is watched, so what the player
 * recorded meanwhile (Watched, In Progress, Up Next) shows on Back in place.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesPageViewModel(private val vod: VodViewModel, private val seriesId: Long) : ViewModel() {
    // Taken once, as the entry is made: the Hero draws from it on the first frame, before any read is back.
    private val first = SeriesPage(handedOver = vod.handover.series(seriesId))
    private val opened = MutableStateFlow(first)
    private val suggestions = MutableStateFlow<List<TitleCover>?>(null)

    // More like this's rows by cover, so the show opened from one is handed over (#766).
    private var suggested: Map<Long, Series> = emptyMap()
    private val versionsChosen = MutableStateFlow(0)
    private var opening: Job? = null

    // What the stored reads last gave, so a re-subscription (the page back after more than
    // KEEP_MILLIS under a player) starts from it rather than an empty Episode List.
    private var lastRead: StoredRead? = null

    // Set once, and never reset by a re-subscription: the gate is for the first showing only.
    private var shown = false

    init {
        open()
        // Picked once per entry, so it doesn't change under the viewer (#757): TMDB recommendations that
        // arrive meanwhile are used next time, unless there were none, as More like this's pill is last,
        // and appearing late moves nothing.
        viewModelScope.launch {
            opened.mapNotNull { it.series }
                .distinctUntilChanged { a, b -> a.id == b.id && a.tmdbRecommendations == b.tmdbRecommendations }
                .collect { series ->
                    if (suggestions.value.isNullOrEmpty()) {
                        val shows = vod.suggestedShows(series)
                        suggested = shows.associate { it.cover.id to it.series }
                        suggestions.value = shows.map { it.cover }
                    }
                }
        }
    }

    private fun open() {
        opening?.cancel()
        opening = viewModelScope.launch {
            vod.openShow(seriesId).collect { show ->
                when (show) {
                    Opened.Gone -> opened.update { it.copy(gone = true) }
                    is Opened.Found -> opened.update {
                        it.copy(
                            series = show.title.series,
                            noEpisodes = show.title.noEpisodes,
                            failure = show.title.failure,
                            fromAddons = show.title.fromAddons,
                            addonSeasons = show.title.addonSeasons,
                            fetched = show.title.fetched,
                        )
                    }
                }
            }
        }
    }

    /**
     * Try again: back to waiting at once, so the page shows the skeleton Episode List while it asks again,
     * and not [SeriesPage.fetched], so the Versions are read again once this retry's fetches end (#769).
     */
    fun tryAgain() {
        opened.update { it.copy(noEpisodes = false, failure = null, fetched = false) }
        open()
    }

    /**
     * The viewer opened [seriesId] from More like this: its row is handed over, so its Series Details draw
     * the Hero on the first frame rather than a blank one while they read it (#766).
     */
    fun handOverSuggestion(seriesId: Long) {
        suggested[seriesId]?.let(vod.handover::put)
    }

    /** The viewer chose [chosen] in the Quality pill. */
    fun chooseVersion(chosen: MediaKey) {
        viewModelScope.launch {
            vod.chooseVersion(chosen)
            versionsChosen.value++
        }
    }

    // The episodes are read again once the seasons the Provider lacks have been looked for, as an Add-ons
    // copy may be new (#683), and once TMDB has filled the series in. flatMapLatest keeps the last read
    // until the new one comes, so the Episode List never empties under the Highlight meanwhile.
    private val storedRead: Flow<StoredRead?> = opened
        .mapNotNull { page -> page.series?.let { it to page.addonSeasons } }
        .distinctUntilChanged()
        .flatMapLatest { (series, _) -> vod.showEpisodes(series) }
        .flatMapLatest { show ->
            combine(
                vod.seriesMainAction(show.all),
                vod.seriesStatus(show.all),
                vod.episodeStatuses,
                versionsChosen,
                // The Versions are read from what's stored, so again once opening has fetched every
                // Version's episodes (#769): the pill fills in where it is, without the page waiting again.
                opened.map { it.fetched }.distinctUntilChanged(),
            ) { action, status, played, _, _ ->
                StoredRead(show, show.statusesFrom(played), action?.let(show::shownAs), status)
            }
        }
        .mapLatest { read ->
            // The whole show's Versions, as its main episode has them.
            val key = (read.mainAction?.episode ?: read.episodes.shown.firstOrNull())?.let { MediaKey.Episode(it.id) }
            read.copy(versions = key?.let { it to vod.pageVersions(it) })
        }
        .onEach { lastRead = it }

    /** The page, for as long as its entry is on the back stack; the last value comes back at once on return. */
    val page: StateFlow<SeriesPage> = combine(
        opened,
        // Null until first read, so the page can say Gone, or wait, before any episodes are read.
        storedRead.onStart { emit(lastRead) },
        suggestions,
    ) { page, read, likeThis ->
        shown = shown || (read != null && showButtonsKnown(read))
        page.copy(
            episodes = read?.episodes,
            statuses = read?.statuses ?: EpisodeStatuses(),
            mainAction = read?.mainAction,
            status = read?.status,
            versions = read?.versions,
            suggestions = likeThis,
            ready = shown,
        )
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(KEEP_MILLIS), first)

    /**
     * Whether Series Details' buttons are all known from stored data, so they're there when Details show
     * rather than arriving one by one. Never the network (#757): a show opened for the first time, with no
     * episodes stored, shows at once with Play standing in for its main episode over a skeleton Episode List.
     */
    private fun showButtonsKnown(read: StoredRead): Boolean = read.episodes.all.isEmpty() || read.mainAction != null

    private data class StoredRead(
        val episodes: ShowEpisodes,
        val statuses: EpisodeStatuses,
        val mainAction: SeriesMainAction?,
        val status: CoverStatus?,
        val versions: Pair<MediaKey, PageVersions>? = null,
    )

    private companion object {
        const val KEEP_MILLIS = 5_000L
    }
}

/** [seriesId]'s page state, owned by the back stack entry composing it. */
@Composable
fun seriesPageViewModel(seriesId: Long, vod: VodViewModel): SeriesPageViewModel =
    viewModel(key = "series-page:$seriesId") { SeriesPageViewModel(vod, seriesId) }
