/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.opentv.R
import app.opentv.core.ReportedSource
import app.opentv.core.ViewerError
import app.opentv.data.model.Episode
import app.opentv.data.model.Series
import app.opentv.data.model.StremioStream
import app.opentv.data.model.personNames
import app.opentv.data.parser.displayTitle
import app.opentv.data.repo.AddonsSourceId
import app.opentv.data.repo.CoverStatus
import app.opentv.data.repo.EpisodeStatuses
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.SeriesMainAction
import app.opentv.data.repo.TitleCover
import app.opentv.ui.HelpButton
import app.opentv.ui.ReportButton
import app.opentv.ui.design.ButtonFlow
import app.opentv.ui.design.ButtonRow
import app.opentv.ui.design.ErrorMessage
import app.opentv.ui.design.Pill
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeSpace
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.SkeletonRows
import app.opentv.ui.design.Text
import app.opentv.ui.design.rememberButtonRow
import app.opentv.ui.options.OptionsSubject
import app.opentv.ui.options.openOptionsOn
import app.opentv.ui.rememberErrorReport
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A show's page once the show is known: the hero with its main button (Resume or Play the right
 * episode, from [mainAction]) and the Favourite toggle, the season pills, and the selected season's
 * episodes. Cast, when the show lists any, opens a panel of them, and a name picked there calls
 * [onOpenPerson]. [status] is where the Profile is with the show, for the meta line. [favourite] is null
 * until the Profile's Favourites have loaded, and the toggle does nothing till then. [versions] adds the
 * Quality pill for the whole show, as the film page has it. [suggestions] are its More like this: with
 * any, a More like this pill comes last in the pill row, and highlighting it shows them as a grid in the
 * episodes' place; OK on one calls [onOpenSeries]. Until [suggestionsKnown], a one-season show's episodes
 * wait, since a pill row may yet come above them. When the fetch on opening leaves it with none, the
 * page says why ([episodeFetch]). With [findAddonStreams], each episode's options offer its add-on streams
 * in a picker, and the one picked calls [onPlayAddonStream]; for a show kept from an add-on, OK on an
 * episode, and its main button, open that picker.
 */
@Composable
internal fun SeriesDetailContent(
    series: Series,
    episodes: List<Episode>,
    statuses: EpisodeStatuses,
    mainAction: SeriesMainAction?,
    status: CoverStatus?,
    favourite: Boolean?,
    onPlayEpisode: (MediaKey) -> Unit,
    onSetFavourite: (Boolean) -> Unit,
    onOpenPerson: (String) -> Unit,
    versions: PageVersions = PageVersions(),
    onChooseVersion: (MediaKey) -> Unit = {},
    suggestions: List<TitleCover> = emptyList(),
    onOpenSeries: (Long) -> Unit = {},
    suggestionsKnown: Boolean = true,
    episodeFetch: EpisodeFetch = EpisodeFetch(),
    findAddonStreams: ((Episode) -> Flow<AddonSearch>)? = null,
    onPlayAddonStream: (Episode, StremioStream) -> Unit = { _, _ -> },
    keptFromAddons: AddonsSourceId = AddonsSourceId(null),
) {
    val cast = remember(series.cast) { personNames(series.cast) }
    var castShown by remember(series.id) { mutableStateOf(false) }
    var choosingQuality by remember(series.id) { mutableStateOf(false) }
    var askingFor by remember(series.id) { mutableStateOf<MediaKey?>(null) }
    // Play asks first when only another language plays, and when nothing plays here an episode doesn't
    // either: the hero says why, and the player would only fail (#181).
    // An episode of a show kept from an add-on has no stream of its own: it plays through the add-on
    // picker, and can't without add-ons (ADR 0011).
    val addons = rememberEpisodeAddons(series.id, findAddonStreams)
    val play: (MediaKey) -> Unit = addons.playing(episodes, keptFromAddons) { key ->
        when {
            !versions.plays -> Unit
            versions.otherLanguage != null -> askingFor = key
            else -> onPlayEpisode(key)
        }
    }
    val seasons = remember(episodes) { seasonsOf(episodes) }
    val nav = remember(series.id) { ShowPageNav() }
    val spot = rememberReturnSpot(series.id)
    val hasLikeThis = suggestions.isNotEmpty()
    val shown = remember(seasons, mainAction, nav.pickedSeason, hasLikeThis, suggestionsKnown) {
        ShowSeasons(seasons, mainAction, nav.pickedSeason, hasLikeThis, suggestionsKnown)
    }
    val showingLikeThis = nav.showsLikeThis(shown)
    val pillRow = rememberLazyListState()
    // A list position per season listed, so a season starts at its first episode and Down from its pill
    // reaches Episode 1 (#428); one shared position opened each season where the last had been. Coming
    // back from More like this lists from the top too. Wherever a season should open elsewhere (the main
    // button's episode, an episode chosen from the list) the effects scroll this season's own position.
    val episodeList = rememberSaveable(shown.selected?.number, showingLikeThis, saver = LazyListState.Saver) {
        LazyListState()
    }
    // A show opened for the first time, its episodes still on their way: Play stands in for the main episode
    // from the first frame, with the Highlight on it, so it's already in place when they land (#757).
    val awaitingEpisodes = episodes.isEmpty() && !episodeFetch.noEpisodes
    // The one rule for where "the hero's button" is, for the first highlight and every move back (#433).
    val mainTakesHighlight = (shown.mainAction != null || awaitingEpisodes) && versions.plays
    ShowPageFocusEffects(
        nav,
        shown,
        pillRow,
        episodeList,
        showingLikeThis,
        mainTakesHighlight,
        comingBack = spot.start != null,
    )
    ReturnEffect(nav, spot, shown, ShowCovers(suggestions, suggestionsKnown), mainTakesHighlight)
    EpisodeListScrollEffects(nav, shown, episodeList)
    BackHandler(enabled = nav.backGoesToPills(shown)) { nav.pillTarget = PillTarget() }

    val backdrop: (@Composable BoxScope.() -> Unit)? =
        if (nav.heroAway) null else ({ HeroBackdrop(series.backdropUrl, series.posterUrl, HeroFade.AboveRows) })
    ScreenFrame(backdrop = backdrop) {
        Column(Modifier.fillMaxWidth().onFocusChanged { nav.pageHasFocus = it.hasFocus }) {
            Text(series.displayTitle, style = SetteeType.Hero, maxLines = 2)
            if (!nav.heroAway) {
                val more = moreButtonLabels(versions.showsPill, cast.isNotEmpty())
                val hero = ShowHeroState(series, shown, status, favourite, versions.cantPlay, awaitingEpisodes)
                ShowHero(hero, nav, spot, play, onSetFavourite, more) { row ->
                    ShowMoreButtons(
                        row,
                        more,
                        spot,
                        onQuality = { choosingQuality = true },
                        onCast = { castShown = true },
                    )
                }
            }
            Spacer(Modifier.height(SetteeSpace.RowGap))
            if (shown.hasPills) {
                SeasonPills(nav, spot, shown, pillRow, showingLikeThis, keptFromAddons)
                Spacer(Modifier.height(SetteeSpace.RowGap))
            }
            if (showingLikeThis) {
                LikeThisGrid(
                    suggestions,
                    spot = spot,
                    firstCover = nav.focus.firstCover,
                    onFocusChanged = nav::gridFocusChanged,
                    onUpFromFirstRow = { nav.pillTarget = PillTarget() },
                    onOpenSeries = onOpenSeries,
                )
            } else {
                if (shown.selected == null && episodeFetch.noEpisodes) {
                    NoEpisodes(nav, episodeFetch)
                } else {
                    EpisodeList(series, nav, spot, shown, statuses, episodeList, play, suggestions) { episode ->
                        addons.ask.takeUnless { keptFromAddons.keeps(episode.sourceId) }
                    }
                }
            }
        }
    }

    VersionPrompts(
        versions,
        choosingQuality = choosingQuality,
        askingLanguage = askingFor != null,
        onChooseVersion = onChooseVersion,
        onPlay = { askingFor?.let(onPlayEpisode) },
        onClose = {
            choosingQuality = false
            askingFor = null
        },
    )

    EpisodeAddonPicker(addons, onPlayAddonStream)

    if (castShown) {
        CastPanel(
            title = stringResource(R.string.vod_cast),
            cast = cast,
            onPick = {
                castShown = false
                onOpenPerson(it)
            },
            onBack = { castShown = false },
        )
    }
}

/** What a show's hero shows: the show, its seasons, its status, whether it's a Favourite, and why it can't play. */
private data class ShowHeroState(
    val series: Series,
    val shown: ShowSeasons,
    val status: CoverStatus?,
    val favourite: Boolean?,
    val cantPlay: String?,
    /** No episodes stored yet, and the fetch still out: Play stands in, and OK on it does nothing. */
    val awaitingEpisodes: Boolean = false,
)

/**
 * The hero beneath the title: the meta line, the synopsis and the buttons, [moreButtons] last, each of
 * [more] a key and its label. One row, where the highlighted button keeps its whole label and the
 * others all show their icon alone, if they don't all fit.
 */
@Composable
private fun ShowHero(
    hero: ShowHeroState,
    nav: ShowPageNav,
    spot: ReturnSpot,
    onPlayEpisode: (MediaKey) -> Unit,
    onSetFavourite: (Boolean) -> Unit,
    more: List<Pair<String, String>>,
    moreButtons: @Composable (ButtonRow) -> Unit,
) {
    val series = hero.series
    val shown = hero.shown
    val status = hero.status
    val favourite = hero.favourite
    val cantPlay = hero.cantPlay
    Spacer(Modifier.height(8.dp))
    val seasonCount = shown.all.count { it.number > 0 }
    HeroMetaLine(
        heroMeta(
            firstGenre(series.genre),
            seasonCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.vod_season_count, it, it) },
            series.year?.toString(),
            heroStatusText(status),
        ),
    )
    series.plot?.takeIf { it.isNotBlank() }?.let {
        Spacer(Modifier.height(10.dp))
        Text(it, style = SetteeType.Synopsis, maxLines = 3, modifier = Modifier.fillMaxWidth(SYNOPSIS_WIDTH))
    }
    Spacer(Modifier.height(18.dp))
    val action = shown.mainAction
    val main = action?.let { mainActionLabel(it) }
        ?: stringResource(R.string.vod_play).takeIf { hero.awaitingEpisodes }
    val star = favouriteLabel(favourite)
    BoxWithConstraints {
        val row =
            rememberButtonRow(listOfNotNull(main?.let { "main" to it }, "star" to star) + more, constraints.maxWidth)
        Row(
            Modifier.onPreviewKeyEvent { e -> e.isPress(Key.DirectionDown) && nav.goDownFromButtons(shown) },
            horizontalArrangement = Arrangement.spacedBy(SetteeSpace.CardGap),
        ) {
            // One button whether it stands in or plays the main episode, so the Highlight stays on it as
            // the episodes land.
            if (main != null) {
                PillButton(
                    label = main,
                    icon = Icons.Filled.PlayArrow,
                    onClick = { action?.let { onPlayEpisode(MediaKey.Episode(it.episode.id)) } },
                    modifier = Modifier.focusRequester(
                        nav.focus.main,
                    ).returnSpot(spot, null).then(row.tracking("main")),
                    enabled = cantPlay == null,
                    fit = row.fit("main"),
                )
            }
            FavouriteButton(
                favourite = favourite,
                onSetFavourite = onSetFavourite,
                modifier = Modifier
                    .focusRequester(nav.focus.favourite)
                    .returnSpot(spot, null)
                    .onFocusChanged { nav.favouriteFocused = it.isFocused }
                    .then(row.tracking("star")),
                fit = row.fit("star"),
            )
            moreButtons(row)
        }
    }
    cantPlay?.let {
        Text(
            cantPlayText(it),
            style = SetteeType.Body,
            color = SetteeColors.QuietText,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun mainActionLabel(action: SeriesMainAction): String = stringResource(
    when (action) {
        is SeriesMainAction.Resume -> R.string.vod_resume_episode
        is SeriesMainAction.Play -> R.string.vod_play_episode
    },
    action.episode.season,
    action.episode.episodeNumber,
)

/**
 * The row of season pills, and More like this last when the show has suggestions. Moving the Highlight
 * onto one selects it: a season's episodes, or the suggestions, show beneath.
 */
@Composable
private fun SeasonPills(
    nav: ShowPageNav,
    spot: ReturnSpot,
    shown: ShowSeasons,
    pillRow: LazyListState,
    showingLikeThis: Boolean,
    keptFromAddons: AddonsSourceId,
) {
    val fromAddons = remember(shown.all, keptFromAddons) { seasonsFromAddons(shown.all, keptFromAddons) }
    val addonsMark = stringResource(R.string.settings_pane_addons)
    LazyRow(
        state = pillRow,
        horizontalArrangement = Arrangement.spacedBy(SetteeSpace.CardGap),
        modifier = Modifier.onPreviewKeyEvent { e -> e.isPress(Key.DirectionUp) && nav.backToHero() },
    ) {
        items(shown.all, key = { it.number }) { season ->
            val label = seasonLabel(season.number)
            val isSelected = !showingLikeThis && season.number == shown.selected?.number
            // OK opens the options too: arriving on a pill has already chosen its season.
            val openOptions = openOptionsOn(OptionsSubject.OfSeason(season.episodes, label))
            Pill(
                label = label,
                selected = isSelected,
                onClick = { openOptions?.invoke() },
                onOptions = openOptions,
                icon = Icons.Filled.Extension.takeIf { season.number in fromAddons },
                iconDescription = addonsMark.takeIf { season.number in fromAddons },
                modifier = Modifier
                    .then(if (isSelected) Modifier.focusRequester(nav.focus.pill) else Modifier)
                    .returnSpot(spot, null)
                    .onFocusChanged { if (it.isFocused) nav.pickSeason(season.number) },
            )
        }
        if (shown.hasLikeThis) {
            item(key = LIKE_THIS_KEY) {
                // No options: there's nothing to mark watched or unwatched. Last, so having it moves nothing.
                Pill(
                    label = stringResource(R.string.vod_more_like_this),
                    selected = showingLikeThis,
                    onClick = {},
                    modifier = Modifier
                        .then(if (showingLikeThis) Modifier.focusRequester(nav.focus.pill) else Modifier)
                        .focusRequester(nav.focus.likeThisPill)
                        .returnSpot(spot, null)
                        .onFocusChanged { if (it.isFocused) nav.likeThis = true }
                        // To the first cover, which the focus search wouldn't pick from a pill this far along.
                        .onPreviewKeyEvent { e -> e.isPress(Key.DirectionDown) && nav.goDownToGrid() },
                )
            }
        }
    }
}

/**
 * How the fetch on opening a show went, for its page: whether it left the show with [noEpisodes] stored,
 * why when every fetch [failure]d, and [onTryAgain] to ask again.
 */
@Stable
class EpisodeFetch(
    val noEpisodes: Boolean = false,
    val failure: ViewerError? = null,
    /** The kind of the show's Source, for its [failure]'s Error Report. */
    val source: ReportedSource? = null,
    /** A show kept from an add-on, which has no provider to say has listed none of its episodes. */
    val fromAddons: Boolean = false,
    val onTryAgain: () -> Unit = {},
)

/**
 * In the episodes' place when a show has none once they've been asked for: why, with Try again, when
 * every fetch failed ([EpisodeFetch.failure]), or else a plain line, as a provider listing none isn't an error.
 */
@Composable
private fun NoEpisodes(nav: ShowPageNav, fetch: EpisodeFetch) {
    val failure = fetch.failure
    if (failure == null) {
        val none = if (fetch.fromAddons) R.string.vod_no_episodes_addons else R.string.vod_no_episodes
        Text(stringResource(none), style = SetteeType.Body, color = SetteeColors.QuietText)
        return
    }
    val report = rememberErrorReport(failure, fetch.source)
    val tryAgainFocus = remember { FocusRequester() }
    val buttons = @Composable {
        ButtonFlow(gap = BUTTON_GAP, alignment = Alignment.Start) {
            PillButton(
                label = stringResource(R.string.common_try_again),
                icon = Icons.Filled.Refresh,
                onClick = {
                    // Up to the hero first: this button goes while it asks, and the Highlight would go with
                    // it. From there it moves on to Play when the episodes come, as on a first opening.
                    nav.backToHero()
                    fetch.onTryAgain()
                },
                modifier = Modifier.focusRequester(tryAgainFocus),
            )
            ReportButton(report, returnTo = tryAgainFocus)
        }
    }
    ErrorMessage(
        failure.sentence,
        report?.detail ?: failure.detailLine,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth(SYNOPSIS_WIDTH),
        help = { HelpButton(failure) },
        actions = buttons,
    )
}

/**
 * The selected season's episodes, or while they're on their way a skeleton of blank episode rows under
 * the one slow pulse (docs/LOOK.md, Waiting).
 */
@Composable
private fun EpisodeList(
    series: Series,
    nav: ShowPageNav,
    spot: ReturnSpot,
    shown: ShowSeasons,
    statuses: EpisodeStatuses,
    episodeList: LazyListState,
    onPlayEpisode: (MediaKey) -> Unit,
    suggestions: List<TitleCover>,
    addonSourcesFor: (Episode) -> ((Episode) -> Unit)?,
) {
    val season = shown.selected
    // A one-season show's wait for its suggestions too, rather than be pushed down a row when More like
    // this's pill row arrives.
    if (season == null || shown.waiting) {
        SkeletonRows(rowHeight = EPISODE_ROW_HEIGHT, gap = EPISODE_GAP)
        return
    }
    LazyColumn(
        state = episodeList,
        verticalArrangement = Arrangement.spacedBy(EPISODE_GAP),
        modifier = Modifier
            .onFocusChanged { nav.listFocusChanged(it.hasFocus) }
            // The list itself takes the Highlight only while it changes season (see ShowPageNav.parking).
            .focusProperties { canFocus = nav.parking }
            .focusRequester(nav.focus.list)
            .focusable()
            .onPreviewKeyEvent { e ->
                when {
                    e.isPress(Key.DirectionUp) -> nav.goUpFromList(shown)
                    e.isPress(Key.DirectionDown) -> nav.goDownFromList(shown)
                    else -> false
                }
            },
    ) {
        items(season.episodes, key = { it.id }) { ep ->
            val targeted = ep.id == nav.episodeTarget?.episode?.id
            EpisodeRow(
                ep = ep,
                status = statuses[ep.id],
                seriesArt = listOfNotNull(series.backdropUrl, series.posterUrl),
                onPlay = onPlayEpisode,
                // Not offered again in its options where OK already opens the picker.
                onAddonSources = addonSourcesFor(ep)?.let { ask -> { ask(ep) } },
                modifier = Modifier
                    .then(if (targeted) Modifier.focusRequester(nav.focus.episode) else Modifier)
                    .returnSpot(spot, PageSpot.Episode(ep.id))
                    .onFocusChanged { if (it.isFocused) nav.focusedEpisode = ep.id },
            )
        }
        // The next season's first episode, faded and out of the Highlight's reach, says Down carries on.
        shown.after(season)?.episodes?.firstOrNull()?.let { next ->
            item(key = PEEK_KEY) {
                EpisodePeek(next, statuses[next.id], listOfNotNull(series.backdropUrl, series.posterUrl))
            }
        }
        // Under the last season, More like this's title and the tops of its covers, as Down goes on there.
        if (shown.leadsToLikeThis(season)) {
            item(key = PEEK_KEY) { LikeThisPeek(suggestions) }
        }
    }
}

/**
 * Sends the Highlight where [nav] asks once that place is composed. An episode may be in a season
 * that isn't listed until the press asking for it selects it.
 */
@Composable
private fun ShowPageFocusEffects(
    nav: ShowPageNav,
    shown: ShowSeasons,
    pillRow: LazyListState,
    episodeList: LazyListState,
    showingLikeThis: Boolean,
    mainTakesHighlight: Boolean,
    comingBack: Boolean,
) {
    val latest by rememberUpdatedState(shown)
    val latestMainTakesHighlight by rememberUpdatedState(mainTakesHighlight)
    val onLikeThis by rememberUpdatedState(showingLikeThis)
    // Choosing an episode in another season lists that season, which brings its own list position.
    val latestList by rememberUpdatedState(episodeList)
    // Episodes are fetched on demand, so the main button can appear after the page does: the
    // highlight waits on the favourite toggle until then, and moves across only if it is still
    // there, never pulling a viewer back up from wherever they have gone since. When nothing of the
    // show plays here the main button is turned off and never takes it, so Favourite keeps it; and a
    // main button turned off under the Highlight drops it off the page, which puts it back on Favourite.
    LaunchedEffect(mainTakesHighlight) {
        delay(FIRST_HIGHLIGHT_DELAY_MILLIS)
        // Back to the page, ReturnEffect places the first highlight, where the viewer left from.
        if (comingBack && !nav.highlightPlaced) return@LaunchedEffect
        if (nav.highlightPlaced && !nav.favouriteFocused && nav.pageHasFocus) return@LaunchedEffect
        runCatching { nav.focus.button(mainTakesHighlight).requestFocus() }
        nav.highlightPlaced = true
    }
    LaunchedEffect(nav.episodeTarget) {
        val ep = nav.episodeTarget?.episode ?: return@LaunchedEffect
        // Back from More like this, the episodes it replaced are listed again first.
        withFrameNanos {}
        if (latest.selected?.number != ep.season) {
            // Listing another season takes away the row with the Highlight, and Compose would hand
            // it on to whatever is nearest: a pill, which would then select its own season. So the
            // list holds the Highlight itself while the seasons swap.
            nav.parking = true
            withFrameNanos {}
            runCatching { nav.focus.list.requestFocus() }
            nav.pickedSeason = ep.season
            withFrameNanos {}
            // Moving along the pills scrolls the row itself; this follows a season chosen from the list.
            pillRow.keepInView(latest.selectedIndex)
        }
        val index = latest.selected?.episodes?.indexOfFirst { it.id == ep.id } ?: -1
        if (index >= 0) latestList.scrollToItem(index)
        withFrameNanos {}
        runCatching { nav.focus.episode.requestFocus() }
        nav.parking = false
    }
    LaunchedEffect(nav.likeThisTarget) {
        nav.likeThisTarget ?: return@LaunchedEffect
        // Highlighting More like this's pill is what shows the grid in the list's place, as moving along
        // the pills does; then on to its first cover, where Down from the pill goes.
        pillRow.keepInView(latest.all.size)
        withFrameNanos {}
        runCatching { nav.focus.likeThisPill.requestFocus() }
        withFrameNanos {}
        withFrameNanos {}
        runCatching { nav.focus.firstCover.requestFocus() }
    }
    LaunchedEffect(nav.pillTarget) {
        nav.pillTarget ?: return@LaunchedEffect
        pillRow.keepInView(if (onLikeThis) latest.all.size else latest.selectedIndex)
        withFrameNanos {}
        runCatching { nav.focus.pill.requestFocus() }
    }
    LaunchedEffect(nav.buttonTarget) {
        nav.buttonTarget ?: return@LaunchedEffect
        withFrameNanos {}
        runCatching { nav.focus.button(latestMainTakesHighlight).requestFocus() }
    }
}

/** A show's More like this as the page has it, and whether it has been read yet. */
private class ShowCovers(val covers: List<TitleCover>, val known: Boolean)

/**
 * Back to the page from an episode played, a person picked under Cast or a show opened from More like
 * this puts the Highlight back there ([spot]), in place of the page's first highlight on the main button,
 * which it falls back to when that place has gone.
 */
@Composable
private fun ReturnEffect(
    nav: ShowPageNav,
    spot: ReturnSpot,
    shown: ShowSeasons,
    covers: ShowCovers,
    mainTakesHighlight: Boolean,
) {
    val latest by rememberUpdatedState(shown)
    val latestMainTakesHighlight by rememberUpdatedState(mainTakesHighlight)
    val latestCovers by rememberUpdatedState(covers)
    LaunchedEffect(Unit) {
        val start = spot.start ?: return@LaunchedEffect
        delay(FIRST_HIGHLIGHT_DELAY_MILLIS)
        val back = when (start) {
            is PageSpot.Episode -> {
                val ep = latest.all.flatMap { it.episodes }.firstOrNull { it.id == start.id }
                ep != null &&
                    run {
                        // Highlighted again in its season, as Down onto another season's episode is.
                        nav.episodeTarget = EpisodeTarget(ep)
                        withTimeoutOrNull(EPISODE_WAIT_MILLIS) {
                            snapshotFlow { nav.focusedEpisode }.first { it == ep.id }
                        } != null
                    }
            }
            // Highlighting More like this's pill is what shows the grid; here there's no pill press. The grid
            // scrolls to the cover itself.
            is PageSpot.Show ->
                spot.restoreAmong({ latestCovers.takeIf { it.known }?.covers }, { PageSpot.Show(it.id) }) {
                    nav.likeThis = true
                }
            PageSpot.Cast -> spot.restore()
            else -> false
        }
        if (!back) {
            nav.likeThis = false
            runCatching { nav.focus.button(latestMainTakesHighlight).requestFocus() }
        }
        spot.settled()
        nav.highlightPlaced = true
    }
}

/** For the episode list to change season and scroll to the episode being returned to. */
private const val EPISODE_WAIT_MILLIS = 500L

/** Where the episode list scrolls by itself, apart from following the Highlight. */
@Composable
private fun EpisodeListScrollEffects(nav: ShowPageNav, shown: ShowSeasons, episodeList: LazyListState) {
    val latest by rememberUpdatedState(shown)
    val latestList by rememberUpdatedState(episodeList)
    // Opens with the main button's episode at the top of the list, so the Down that reaches it
    // doesn't also scroll the list under the viewer. Only until they've chosen a season themselves.
    val opening = shown.mainAction?.episode
    LaunchedEffect(opening?.id, shown.selected?.number) {
        if (nav.inList || nav.pickedSeason != null) return@LaunchedEffect
        val index = shown.selected?.episodes?.indexOfFirst { it.id == opening?.id } ?: -1
        if (index >= 0) episodeList.scrollToItem(index)
    }
    // On a season's last episode, bring what's faded beneath it into view: the next season's first
    // episode, or More like this. Asking for the last item scrolls only as far as the end of the list.
    LaunchedEffect(nav.focusedEpisode) {
        val season = latest.selected ?: return@LaunchedEffect
        val onLast = nav.focusedEpisode == season.episodes.lastOrNull()?.id
        if (onLast && latest.hasPeekAfter(season)) latestList.animateScrollToItem(season.episodes.size)
    }
}

/** A show's seasons as the page lists them: which is selected, from the viewer's pick or else the main button's. */
@Immutable
private class ShowSeasons(
    val all: List<Season>,
    val mainAction: SeriesMainAction?,
    picked: Int?,
    /** Whether the show has suggestions, and so a More like this pill. */
    val hasLikeThis: Boolean,
    /** Whether the show's suggestions have been read, so whether it has the pill is known. */
    suggestionsKnown: Boolean = true,
) {
    val selected: Season? = all.firstOrNull { it.number == (picked ?: openingSeason(all, mainAction)) }
    val selectedIndex: Int = all.indexOf(selected)

    /** A pill row: for more than one season, or for More like this beside a show's only season. */
    val hasPills: Boolean = all.size > 1 || (hasLikeThis && all.isNotEmpty())

    /** A one-season show's episodes wait until it's known whether a pill row comes above them. */
    val waiting: Boolean = !suggestionsKnown && all.size == 1

    fun after(season: Season): Season? = all.getOrNull(all.indexOf(season) + 1)

    /** Whether Down from [season]'s last episode goes on to More like this: it's the last season. */
    fun leadsToLikeThis(season: Season) = hasLikeThis && after(season) == null

    /** Whether something faded under [season]'s last episode says where Down goes. */
    fun hasPeekAfter(season: Season) = after(season) != null || leadsToLikeThis(season)
}

/**
 * Where the Highlight goes on a show's page, and which season the viewer chose. Up and Down are
 * routed by hand rather than left to Compose's focus search, because the places they lead (an
 * episode in another season, the buttons of a hero that's away) aren't on screen until the press
 * brings them.
 */
@Stable
private class ShowPageNav {
    val focus = DetailFocus()

    /** The season the viewer chose; until then the page follows the main button's. */
    var pickedSeason by mutableStateOf<Int?>(null)

    var focusedEpisode by mutableStateOf<Long?>(null)
    var favouriteFocused by mutableStateOf(false)

    /** Whether the Highlight is anywhere on the page; a button turned off under it drops it. */
    var pageHasFocus by mutableStateOf(false)
    var highlightPlaced by mutableStateOf(false)

    var inList by mutableStateOf(false)
        private set
    var inGrid by mutableStateOf(false)
        private set

    /** Whether the viewer has moved onto More like this, so its grid shows in the episodes' place. */
    var likeThis by mutableStateOf(false)

    /** Going into the episodes moves the hero away in one step, and it stays away on the pills. */
    var heroAway by mutableStateOf(false)
        private set

    /** Whether the list is holding the Highlight itself while it changes season. */
    var parking by mutableStateOf(false)

    /** Set from outside the class too, by ReturnEffect: a returnTo() would take ShowPageNav past detekt's limit. */
    var episodeTarget by mutableStateOf<EpisodeTarget?>(null)
    var pillTarget by mutableStateOf<PillTarget?>(null)
    var likeThisTarget by mutableStateOf<LikeThisTarget?>(null)
        private set
    var buttonTarget by mutableStateOf<ButtonTarget?>(null)
        private set

    fun listFocusChanged(hasFocus: Boolean) {
        inList = hasFocus
        if (hasFocus) heroAway = true
    }

    /** Whether More like this's grid is shown in the episodes' place. */
    fun showsLikeThis(shown: ShowSeasons) = likeThis && shown.hasLikeThis

    /**
     * Back from anywhere in the episodes, or in More like this, goes to the pills first. Without pills,
     * Back leaves as it always has: there's nowhere nearer to go.
     */
    fun backGoesToPills(shown: ShowSeasons) = (inList && shown.hasPills) || (inGrid && showsLikeThis(shown))

    fun gridFocusChanged(hasFocus: Boolean) {
        inGrid = hasFocus
        if (hasFocus) heroAway = true
    }

    /** The Highlight moved onto [season]'s pill, which selects it. */
    fun pickSeason(season: Int) {
        pickedSeason = season
        likeThis = false
    }

    /** Down from the buttons skips the pills, to the main button's episode, even from More like this. */
    fun goDownFromButtons(shown: ShowSeasons): Boolean {
        val ep = shown.mainAction?.episode ?: shown.selected?.episodes?.firstOrNull()
        ep?.let {
            likeThis = false
            episodeTarget = EpisodeTarget(it)
        }
        return ep != null
    }

    /** Down from More like this's pill reaches its first cover. */
    fun goDownToGrid(): Boolean = runCatching { focus.firstCover.requestFocus() }.isSuccess

    /**
     * Off a season's last episode onto the next season's first, or from the last season's onto More like
     * this's first cover. Without suggestions, the last season's last episode stays put.
     */
    fun goDownFromList(shown: ShowSeasons): Boolean {
        val season = shown.selected
        val onLast = season != null && focusedEpisode == season.episodes.lastOrNull()?.id
        if (season == null || !onLast) return false
        val next = shown.after(season)
        when {
            next != null -> episodeTarget = EpisodeTarget(next.episodes.first())
            shown.hasLikeThis -> likeThisTarget = LikeThisTarget()
        }
        return true
    }

    /** Up from a season's first episode reaches the pills, or the buttons when there are none. */
    fun goUpFromList(shown: ShowSeasons): Boolean {
        val onFirst = focusedEpisode == shown.selected?.episodes?.firstOrNull()?.id
        when {
            !onFirst -> Unit
            !shown.hasPills -> backToHero()
            else -> pillTarget = PillTarget()
        }
        return onFirst
    }

    fun backToHero(): Boolean {
        heroAway = false
        buttonTarget = ButtonTarget()
        return true
    }
}

/** Where the page can send the Highlight itself. */
private class DetailFocus {
    val main = FocusRequester()
    val favourite = FocusRequester()
    val episode = FocusRequester()
    val pill = FocusRequester()
    val list = FocusRequester()
    val firstCover = FocusRequester()

    /** More like this's pill, selected or not. */
    val likeThisPill = FocusRequester()

    /**
     * The main button, or Favourite while there's none or it's turned off because nothing of the show
     * plays here: a turned-off button can't take the Highlight, and asking it to fails quietly (#433).
     */
    fun button(mainTakesHighlight: Boolean) = if (mainTakesHighlight) main else favourite
}

/** A request to highlight the hero's main button, or Favourite when the main button can't take it. */
private class ButtonTarget

/** A request to highlight the selected season's pill. */
private class PillTarget

/** A request to move from the episodes onto More like this's first cover. */
private class LikeThisTarget

/** A request to highlight [episode]; a fresh one each time, so asking twice for the same episode still moves. */
private class EpisodeTarget(val episode: Episode)

private fun KeyEvent.isPress(key: Key) = type == KeyEventType.KeyDown && this.key == key

/** Test tag on the faded next-season episode under a season's last. */
internal const val NEXT_SEASON_PEEK = "next_season_peek"

private const val PEEK_KEY = "next-season-peek"
private const val LIKE_THIS_KEY = "more-like-this"

private const val FIRST_HIGHLIGHT_DELAY_MILLIS = 60L

/** Between the Episode List's rows, and its skeleton's. */
private val EPISODE_GAP = 6.dp

/** An episode row's height, its thumbnail and padding, for the skeleton's blank rows (EpisodeRow). */
private val EPISODE_ROW_HEIGHT = 88.dp
private const val SYNOPSIS_WIDTH = 0.6f
private val BUTTON_GAP = 12.dp
