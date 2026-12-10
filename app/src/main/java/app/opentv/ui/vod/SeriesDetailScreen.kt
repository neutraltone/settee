/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import app.opentv.TitlePageDrawn
import app.opentv.core.ReportedSource
import app.opentv.core.ViewerError
import app.opentv.data.model.Series
import app.opentv.data.repo.EpisodeStatuses
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Opened
import app.opentv.data.repo.ShowEpisodes
import app.opentv.data.repo.TitleCover
import app.opentv.ui.VodViewModel
import kotlinx.coroutines.launch

/**
 * A show's page. Episodes are fetched when it opens rather than during catalogue sync: pulling every
 * episode of every series up front is what makes a first sync take twenty minutes on a large
 * provider, and most of it is never looked at.
 */
@Composable
fun SeriesDetailScreen(
    seriesId: Long,
    onPlayEpisode: (MediaKey) -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenSeries: (Long) -> Unit = {},
    onBack: () -> Unit,
    viewModel: VodViewModel = viewModel(),
) {
    var series by remember(seriesId) { mutableStateOf<Series?>(null) }
    var noEpisodes by remember(seriesId) { mutableStateOf(false) }
    var failure by remember(seriesId) { mutableStateOf<ViewerError?>(null) }
    var fromAddons by remember(seriesId) { mutableStateOf(false) }
    var addonSeasons by remember(seriesId) { mutableStateOf(false) }
    var fetched by remember(seriesId) { mutableStateOf(false) }
    var gone by remember(seriesId) { mutableStateOf(false) }
    // Try again opens the show once more, which asks every Version's panel again.
    var attempt by remember(seriesId) { mutableIntStateOf(0) }
    // Only for a failure's Error Report, which names the kind of the show's Source and nothing more.
    val sources by viewModel.sources.collectAsState()

    LaunchedEffect(seriesId, attempt) {
        viewModel.openShow(seriesId).collect {
            when (it) {
                Opened.Gone -> gone = true
                is Opened.Found -> {
                    series = it.title.series
                    noEpisodes = it.title.noEpisodes
                    failure = it.title.failure
                    fromAddons = it.title.fromAddons
                    addonSeasons = it.title.addonSeasons
                    fetched = it.title.fetched
                }
            }
        }
    }

    val s = series
    if (gone) {
        GoneDetail(onBack)
    } else if (s == null) {
        LoadingDetail()
    } else {
        // Back to waiting at once, so Details show the skeleton Episode List while it asks rather than the old failure.
        val source = ReportedSource.of(sources.find { it.id == s.sourceId }?.kind)
        val episodes = EpisodeFetch(noEpisodes, failure, source, fromAddons) {
            noEpisodes = false
            failure = null
            attempt++
        }
        ShowPage(s, episodes, fetched, addonSeasons, onPlayEpisode, onOpenPerson, onOpenSeries, viewModel)
    }
}

/**
 * [series]' page once its row is read, with how the fetch of its episodes on opening went ([episodes]), whether
 * every Version's fetch has ended ([fetched]), and whether the seasons its Provider lacks have been looked for
 * since ([addonSeasons]).
 */
@Composable
private fun ShowPage(
    series: Series,
    episodes: EpisodeFetch,
    fetched: Boolean,
    addonSeasons: Boolean,
    onPlayEpisode: (MediaKey) -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenSeries: (Long) -> Unit,
    viewModel: VodViewModel,
) {
    val scope = rememberCoroutineScope()
    // From stored data only, so the page never waits on it; null until first read. Picked once per visit,
    // so it doesn't change under the viewer (#757): TMDB recommendations that arrive meanwhile are used next
    // time, unless there were none, as More like this's pill is last, and appearing late moves nothing.
    val suggestions = produceState<List<TitleCover>?>(null, series.id, series.tmdbRecommendations) {
        if (value.isNullOrEmpty()) value = viewModel.moreLikeThis(series)
    }.value
    var versions by remember(series.id) { mutableStateOf<Pair<MediaKey, PageVersions>?>(null) }
    // One row per episode across the show's Versions, and each Version's for what's been watched (#181).
    // Not collectAsState: the series is shown again once TMDB has filled it in, and a fresh read
    // would start from nothing, emptying the episode list for a moment under the highlight.
    // Read again once the seasons the Provider lacks have been looked for, as an Add-ons copy may be new (#683).
    val read = produceState<ShowEpisodes?>(null, series, addonSeasons) {
        viewModel.showEpisodes(series).collect { value = it }
    }.value
    val show = read ?: ShowEpisodes()
    val played by viewModel.episodeStatuses.collectAsState(initial = EpisodeStatuses())
    val statuses = remember(show, played) { show.statusesFrom(played) }
    val action by remember(show) { viewModel.seriesMainAction(show.all) }.collectAsState(initial = null)
    val mainAction = remember(action, show) { action?.let(show::shownAs) }
    val status = remember(show) { viewModel.seriesStatus(show.all).loaded() }.collectAsState(initial = null).value
    val favourites = viewModel.favouriteSeries.collectAsState().value
    val hasAddons by viewModel.hasAddons.collectAsState()
    // The whole show's Versions, as its main episode has them.
    val versionKey = (mainAction?.episode ?: show.shown.firstOrNull())?.let { MediaKey.Episode(it.id) }
    // Read from what's stored, so again once opening has fetched every Version's episodes (#769): the pill
    // fills in where it is, without the page going back to waiting.
    LaunchedEffect(versionKey, fetched) { versionKey?.let { versions = it to viewModel.pageVersions(it) } }

    // Only the first showing waits: a choice or a finished episode then updates the page in place.
    var ready by remember(series.id) { mutableStateOf(false) }
    if (!ready && status != null) {
        ready = showButtonsKnown(read, action != null, versions?.first, versionKey)
    }
    if (favourites == null || !ready) {
        LoadingDetail()
        return
    }
    TitlePageDrawn()

    SeriesDetailContent(
        series = series,
        episodes = show.shown,
        statuses = statuses,
        mainAction = mainAction,
        status = status?.value,
        favourite = viewModel.isFavourite(series, favourites),
        onPlayEpisode = onPlayEpisode,
        onSetFavourite = { viewModel.setSeriesFavourite(series, it) },
        onOpenPerson = onOpenPerson,
        versions = versions?.second ?: PageVersions(),
        onChooseVersion = { chosen ->
            scope.launch {
                viewModel.chooseVersion(chosen)
                versionKey?.let { versions = it to viewModel.pageVersions(it) }
            }
        },
        suggestions = suggestions.orEmpty(),
        onOpenSeries = onOpenSeries,
        suggestionsKnown = suggestions != null,
        episodeFetch = episodes,
        findAddonStreams = if (hasAddons) ({ episode -> viewModel.addonStreams(series, episode) }) else null,
        onPlayAddonStream = { episode, stream -> stream.keyFor(MediaKey.Episode(episode.id))?.let(onPlayEpisode) },
        keptFromAddons = show.addons,
    )
}

/**
 * Whether Series Details' buttons are all known from stored data, so they're there when Details show rather
 * than arriving one by one: its stored episodes [read], its main episode [hasAction], and the Versions read
 * for [versionKey] ([versionsFor]). Never the network (#757): a show opened for the first time, with no
 * episodes stored, shows at once with Play standing in for its main episode over a skeleton Episode List.
 */
private fun showButtonsKnown(
    read: ShowEpisodes?,
    hasAction: Boolean,
    versionsFor: MediaKey?,
    versionKey: MediaKey?,
): Boolean = when {
    read == null -> false
    read.all.isEmpty() -> true
    else -> hasAction && versionsFor == versionKey
}
