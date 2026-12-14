/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.opentv.R
import app.opentv.TitlePageDrawn
import app.opentv.core.ReportedSource
import app.opentv.data.model.Series
import app.opentv.data.parser.displayTitle
import app.opentv.data.repo.CoverStatus
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.ShowEpisodes
import app.opentv.data.repo.titleLogoSubject
import app.opentv.ui.VodViewModel
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Text
import app.opentv.ui.detailLine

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
    // Decided once for the whole visit, as Movie Details' is.
    val titleLogo = rememberTitleLogo((s ?: page.handedOver)?.titleLogoSubject)
    if (page.gone) {
        GoneDetail(onBack)
    } else if (s == null) {
        Waiting(page, page.handedOver, titleLogo)
    } else {
        val source = ReportedSource.of(sources.find { it.id == s.sourceId }?.kind)
        // Try again opens the show once more, which asks every Version's panel again.
        val episodes = EpisodeFetch(page.noEpisodes, page.failure, source, page.fromAddons, pageViewModel::tryAgain)
        ShowPage(s, page, episodes, onPlayEpisode, onOpenPerson, onOpenSeries, viewModel, pageViewModel, titleLogo)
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
    titleLogo: ImageBitmap?,
) {
    val show = page.episodes ?: ShowEpisodes()
    val favourites = viewModel.favouriteSeries.collectAsState().value
    val hasAddons by viewModel.hasAddons.collectAsState()
    if (favourites == null || !page.ready) {
        Waiting(page, series, titleLogo)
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
        onOpenSeries = { id ->
            pageViewModel.handOverSuggestion(id)
            onOpenSeries(id)
        },
        suggestionsKnown = page.suggestions != null,
        episodeFetch = episodes,
        findAddonStreams = if (hasAddons) ({ episode -> viewModel.addonStreams(series, episode) }) else null,
        onPlayAddonStream = { episode, stream -> stream.keyFor(MediaKey.Episode(episode.id))?.let(onPlayEpisode) },
        keptFromAddons = show.addons,
        titleLogo = titleLogo,
    )
}

/**
 * Series Details before their buttons are known: the Hero of [series] when whatever opened them handed the
 * show over (#766), else only the background, as a show opened by id has always waited.
 */
@Composable
private fun Waiting(page: SeriesPage, series: Series?, titleLogo: ImageBitmap?) {
    if (page.handedOver != null && series != null) SeriesDetailWaiting(series, titleLogo) else LoadingDetail()
}

/**
 * Series Details while their buttons wait, for a show whose opener handed it over ([SeriesPage.handedOver]):
 * the title and Hero laid out as [SeriesDetailContent] lays them out, with skeleton pills where the buttons go and
 * nothing below until the stored episodes are read. Nothing here takes the Highlight.
 */
@Composable
internal fun SeriesDetailWaiting(series: Series, titleLogo: ImageBitmap? = null) {
    ScreenFrame(backdrop = { HeroBackdrop(series.backdropUrl, series.posterUrl, HeroFade.AboveRows) }) {
        Column(Modifier.fillMaxWidth()) {
            HeroTitle(HeroHeading(series.displayTitle, titleLogo), lines = DETAILS_TITLE_LINES)
            // No season count yet: the seasons come with the stored episodes.
            ShowHeroText(series, seasonCount = 0, status = null)
            HeldButtonRow(SHOW_HELD_BUTTONS)
        }
    }
}

/** The Hero's meta line and synopsis under the title, and the gap down to the buttons. */
@Composable
internal fun ShowHeroText(series: Series, seasonCount: Int, status: CoverStatus?) {
    Spacer(Modifier.height(8.dp))
    HeroMetaLine(
        detailLine(
            listOf(
                firstGenre(series.genre),
                seasonCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.vod_season_count, it, it) },
                series.year?.toString(),
                heroStatusText(status),
            ),
        ),
    )
    series.plot?.takeIf { it.isNotBlank() }?.let {
        Spacer(Modifier.height(10.dp))
        Text(it, style = SetteeType.Synopsis, maxLines = 3, modifier = Modifier.fillMaxWidth(SHOW_SYNOPSIS_WIDTH))
    }
    Spacer(Modifier.height(18.dp))
}
