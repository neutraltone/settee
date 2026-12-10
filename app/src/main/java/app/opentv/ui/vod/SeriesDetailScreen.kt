/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import app.opentv.TitlePageDrawn
import app.opentv.core.ReportedSource
import app.opentv.data.model.Series
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.ShowEpisodes
import app.opentv.ui.VodViewModel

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
    pageViewModel: SeriesPageViewModel = seriesPageViewModel(seriesId, viewModel),
) {
    val page by pageViewModel.page.collectAsState()
    // Only for a failure's Error Report, which names the kind of the show's Source and nothing more.
    val sources by viewModel.sources.collectAsState()

    val s = page.series
    if (page.gone) {
        GoneDetail(onBack)
    } else if (s == null) {
        LoadingDetail()
    } else {
        val source = ReportedSource.of(sources.find { it.id == s.sourceId }?.kind)
        // Try again opens the show once more, which asks every Version's panel again.
        val episodes = EpisodeFetch(page.noEpisodes, page.failure, source, page.fromAddons, pageViewModel::tryAgain)
        ShowPage(s, page, episodes, onPlayEpisode, onOpenPerson, onOpenSeries, viewModel, pageViewModel)
    }
}

/** [series]' [page] once its row is read, with how the fetch of its episodes on opening went ([episodes]). */
@Composable
private fun ShowPage(
    series: Series,
    page: SeriesPage,
    episodes: EpisodeFetch,
    onPlayEpisode: (MediaKey) -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenSeries: (Long) -> Unit,
    viewModel: VodViewModel,
    pageViewModel: SeriesPageViewModel,
) {
    val show = page.episodes ?: ShowEpisodes()
    val favourites = viewModel.favouriteSeries.collectAsState().value
    val hasAddons by viewModel.hasAddons.collectAsState()
    if (favourites == null || !page.ready) {
        LoadingDetail()
        return
    }
    TitlePageDrawn()

    SeriesDetailContent(
        series = series,
        episodes = show.shown,
        statuses = page.statuses,
        mainAction = page.mainAction,
        status = page.status,
        favourite = viewModel.isFavourite(series, favourites),
        onPlayEpisode = onPlayEpisode,
        onSetFavourite = { viewModel.setSeriesFavourite(series, it) },
        onOpenPerson = onOpenPerson,
        versions = page.versions?.second ?: PageVersions(),
        onChooseVersion = pageViewModel::chooseVersion,
        suggestions = page.suggestions.orEmpty(),
        onOpenSeries = onOpenSeries,
        suggestionsKnown = page.suggestions != null,
        episodeFetch = episodes,
        findAddonStreams = if (hasAddons) ({ episode -> viewModel.addonStreams(series, episode) }) else null,
        onPlayAddonStream = { episode, stream -> stream.keyFor(MediaKey.Episode(episode.id))?.let(onPlayEpisode) },
        keptFromAddons = show.addons,
    )
}
