/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.opentv.R
import app.opentv.data.model.Movie
import app.opentv.data.model.StremioStream
import app.opentv.data.parser.displayTitle
import app.opentv.data.repo.CoverStatus
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Opened
import app.opentv.ui.VodViewModel
import app.opentv.ui.design.ArtCard
import app.opentv.ui.design.ArtCardSize
import app.opentv.ui.design.ConfirmPanel
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.PillLabel
import app.opentv.ui.design.ScreenFrame
import app.opentv.ui.design.ScreenFrameScope
import app.opentv.ui.design.SetteeColors
import app.opentv.ui.design.SetteeSpace
import app.opentv.ui.design.SetteeType
import app.opentv.ui.design.Shelf
import app.opentv.ui.design.SkeletonShelf
import app.opentv.ui.design.Text
import app.opentv.ui.design.rememberButtonLabels
import app.opentv.ui.design.rememberShelfMemory
import app.opentv.ui.design.shelfCard
import app.opentv.ui.options.OptionsSubject
import app.opentv.ui.options.openOptionsOn
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * A film's page. Opening it enriches the row from the provider (backdrop, genre and so on) if those
 * fields are still bare, so a title that was plain in a grid fills out here. A film no longer stored
 * says so, with a Back that calls [onBack].
 */
@Composable
fun MovieDetailScreen(
    movieId: Long,
    onPlay: (Movie) -> Unit,
    onPlayFromStart: (Movie) -> Unit,
    onPlayAddonStream: (MediaKey.AddonStream) -> Unit,
    onOpenMovie: (Movie) -> Unit,
    onOpenPerson: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: VodViewModel = viewModel(),
) {
    var movie by remember(movieId) { mutableStateOf<Movie?>(null) }
    var gone by remember(movieId) { mutableStateOf(false) }
    var similar by remember(movieId) { mutableStateOf<List<Movie>?>(null) }
    var resumes by remember(movieId) { mutableStateOf(false) }
    var versions by remember(movieId) { mutableStateOf(PageVersions()) }
    val hasAddons by viewModel.hasAddons.collectAsState()
    val scope = rememberCoroutineScope()

    // The page waits for everything its buttons depend on, read side by side, so they're all there when it
    // shows rather than arriving one by one: Resume replacing Play, the Quality pill pushing the star along.
    LaunchedEffect(movieId) {
        val opened = viewModel.openMovie(movieId)
        if (opened !is Opened.Found) {
            gone = true
            return@LaunchedEffect
        }
        val loaded = opened.title
        coroutineScope {
            val resuming = async { viewModel.resumesPartway(loaded) }
            val versionsOf = async { viewModel.pageVersions(MediaKey.Movie(loaded.id)) }
            resumes = resuming.await()
            versions = versionsOf.await()
        }
        movie = loaded
    }
    // Apart from the film's own load, so the hero never waits on the row.
    LaunchedEffect(movie?.id) { movie?.let { similar = viewModel.moreLikeThis(it) } }

    if (gone) {
        GoneDetail(onBack)
        return
    }

    val m = movie
    // Waited for as well: the line it adds to the hero would push the buttons up.
    val status = remember(movieId) { viewModel.movieStatus(movieId).loaded() }.collectAsState(initial = null).value
    // Null until the Profile's Favourites have loaded, which the page waits for too, so the star doesn't change.
    val favourites = viewModel.favouriteMovies.collectAsState().value
    if (m == null || favourites == null || status == null) {
        LoadingDetail()
        return
    }

    MovieDetailContent(
        movie = m,
        resumes = resumes,
        status = status.value,
        favourite = viewModel.isFavourite(m, favourites),
        findAddonStreams = if (hasAddons) ({ viewModel.addonStreams(m) }) else null,
        similar = similar,
        onOpenMovie = onOpenMovie,
        onOpenPerson = onOpenPerson,
        onPlay = { onPlay(m) },
        onPlayFromStart = { onPlayFromStart(m) },
        onPlayAddonStream = { stream -> stream.keyFor(MediaKey.Movie(m.id))?.let(onPlayAddonStream) },
        onSetFavourite = { viewModel.setMovieFavourite(m, it) },
        onSetWatched = { watched ->
            scope.launch {
                viewModel.markMovie(m, watched).join()
                resumes = viewModel.resumesPartway(m)
            }
        },
        versions = versions,
        onChooseVersion = { chosen ->
            scope.launch {
                viewModel.chooseVersion(chosen)
                versions = viewModel.pageVersions(MediaKey.Movie(m.id))
                resumes = viewModel.resumesPartway(m)
            }
        },
    )
}

/**
 * A film's page once the film is known: the hero, and beneath it [similar] films as More like this,
 * whose covers call [onOpenMovie]; [similar] is null while they're still being picked. Between them
 * are the film's people as rows of names ([PeopleRows]), which call [onOpenPerson]. The main button resumes
 * when [resumes], else plays. [findAddonStreams] is null unless add-ons are set up, and then adds an
 * Add-on sources button, last, whose picker plays the stream chosen. [favourite] is null until the
 * Profile's Favourites have loaded, and the toggle does nothing till then. When what Play stands for is a
 * film kept from an add-on ([PageVersions.playOpensPicker]), Play opens that picker instead, and is
 * off with no add-on set up. [versions] adds the Quality
 * pill when the film's Versions differ, whose choice goes to [onChooseVersion]; Play asks first when only
 * another language plays, and is off, saying why, when nothing does. Mark watched, or Mark unwatched on
 * a Watched film, calls [onSetWatched]. Holding OK on Resume, Menu or a long press asks whether to play
 * it from the start instead, which calls [onPlayFromStart].
 */
@Composable
internal fun MovieDetailContent(
    movie: Movie,
    resumes: Boolean,
    status: CoverStatus?,
    favourite: Boolean?,
    findAddonStreams: (() -> Flow<AddonSearch>)?,
    similar: List<Movie>?,
    onOpenMovie: (Movie) -> Unit,
    onOpenPerson: (String) -> Unit,
    onPlay: () -> Unit,
    onPlayFromStart: () -> Unit,
    onPlayAddonStream: (StremioStream) -> Unit,
    onSetFavourite: (Boolean) -> Unit,
    onSetWatched: (Boolean) -> Unit,
    versions: PageVersions = PageVersions(),
    onChooseVersion: (MediaKey) -> Unit = {},
) {
    val playFocus = remember { FocusRequester() }
    val spot = rememberReturnSpot(movie.id)
    val likeThisRow = rememberLazyListState()
    val prompts = remember(movie.id) { MoviePrompts() }
    val scope = rememberCoroutineScope()
    val picker = rememberAddonPickerState(movie.id)
    // A film kept from an add-on plays only through the picker, so with no add-on left it can't play.
    val throughPicker = findAddonStreams.takeIf { versions.playOpensPicker }
    val plays = versions.plays && (!versions.playOpensPicker || throughPicker != null)

    FirstHighlight(movie, spot, similar, likeThisRow, playFocus)

    val play = { fromStart: Boolean -> if (fromStart) onPlayFromStart() else onPlay() }
    val playOrAsk = { fromStart: Boolean -> if (!prompts.asksFirst(versions, fromStart)) play(fromStart) }

    val page = rememberScrollState()
    ScreenFrame(backdrop = { HeroBackdrop(movie.backdropUrl, movie.posterUrl) }) {
        // The hero fills the screen but for the top of More like this, which shows there's more below.
        // It leaves that room even before the row has loaded, and when there turns out to be none, so
        // the hero never moves under the viewer.
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val heroHeight = maxHeight - ROW_PEEK
            Column(Modifier.fillMaxSize().verticalScroll(page)) {
                Column(Modifier.fillMaxWidth().height(heroHeight), verticalArrangement = Arrangement.Bottom) {
                    MovieHero(movie, status)
                    Spacer(Modifier.height(18.dp))
                    MovieButtons(
                        resumes = resumes,
                        plays = plays,
                        showsPill = versions.showsPill,
                        favourite = favourite,
                        onSetFavourite = onSetFavourite,
                        watched = status == CoverStatus.Watched,
                        onSetWatched = onSetWatched,
                        onPlay = throughPicker?.let { find -> { picker.ask(find) } } ?: { playOrAsk(false) },
                        // The picker's streams have no one Version to play from the start.
                        onResumeOptions = prompts::askFromStart.takeIf { resumes && !versions.playOpensPicker },
                        onQuality = { prompts.choosingQuality = true },
                        // Play is already this film's way to the picker when it's kept from an add-on.
                        onAddonSources = findAddonStreams?.takeUnless { versions.playOpensPicker }
                            ?.let { find -> { picker.ask(find) } },
                        playFocus = playFocus,
                        spot = spot,
                        // Back on the buttons, the whole hero comes back, not just as much as shows them.
                        modifier = Modifier.onFocusChanged {
                            if (it.hasFocus) scope.launch { page.animateScrollTo(0) }
                        },
                    )
                }
                CantPlayLine(versions)
                PeopleRows(movie, onOpenPerson, spot, Modifier.padding(top = SetteeSpace.RowGap))
                if (similar == null) {
                    Spacer(Modifier.height(SetteeSpace.RowGap))
                    SkeletonShelf(stringResource(R.string.vod_more_like_this))
                } else if (similar.isNotEmpty()) {
                    Spacer(Modifier.height(SetteeSpace.RowGap))
                    MoreLikeThis(
                        similar,
                        onOpenMovie,
                        likeThisRow,
                        spot,
                        Modifier.onFocusChanged {
                            if (it.hasFocus) scope.launch { page.animateScrollTo(page.maxValue) }
                        },
                    )
                }
            }
        }
    }

    MoviePromptPanels(prompts, versions, onChooseVersion, playOrAsk, play)

    if (findAddonStreams != null) AddonStreamPicker(picker, findAddonStreams) { onPlayAddonStream(it.stream) }
}

/** Which of a film's page's questions is open over it. */
@Stable
private class MoviePrompts {
    var choosingQuality by mutableStateOf(false)
    var askingLanguage by mutableStateOf(false)
        private set
    var askingFromStart by mutableStateOf(false)
        private set

    /** Where agreeing to another language then plays from. */
    var fromStart = false
        private set

    fun askFromStart() {
        askingFromStart = true
    }

    /** Asks before playing when only another language plays; returns whether it did. */
    fun asksFirst(versions: PageVersions, fromStart: Boolean): Boolean {
        this.fromStart = fromStart
        askingLanguage = versions.otherLanguage != null
        return askingLanguage
    }

    fun close() {
        choosingQuality = false
        askingLanguage = false
        askingFromStart = false
    }
}

/**
 * The page's open question, if any. [playOrAsk] may ask about the language next; [play] plays at once. Each
 * is told whether from the start.
 */
@Composable
private fun MoviePromptPanels(
    prompts: MoviePrompts,
    versions: PageVersions,
    onChooseVersion: (MediaKey) -> Unit,
    playOrAsk: (fromStart: Boolean) -> Unit,
    play: (fromStart: Boolean) -> Unit,
) {
    VersionPrompts(
        versions,
        choosingQuality = prompts.choosingQuality,
        askingLanguage = prompts.askingLanguage,
        onChooseVersion = onChooseVersion,
        onPlay = { play(prompts.fromStart) },
        onClose = prompts::close,
    )
    if (prompts.askingFromStart) {
        PlayFromStartPanel(
            onResume = { playOrAsk(false) },
            onPlayFromStart = { playOrAsk(true) },
            onClose = prompts::close,
        )
    }
}

/** Why Play is off, when nothing of the film plays here. */
@Composable
private fun CantPlayLine(versions: PageVersions) {
    versions.cantPlay?.let {
        Text(
            cantPlayText(it),
            style = SetteeType.Body,
            color = SetteeColors.QuietText,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/** Asks, over a film part way through, whether to play it from the start rather than pick it back up. */
@Composable
private fun PlayFromStartPanel(onResume: () -> Unit, onPlayFromStart: () -> Unit, onClose: () -> Unit) {
    ConfirmPanel(
        title = stringResource(R.string.vod_play_from_start_title),
        confirm = stringResource(R.string.options_play_from_start),
        keep = stringResource(R.string.vod_resume),
        onConfirm = {
            onClose()
            onPlayFromStart()
        },
        onKeep = {
            onClose()
            onResume()
        },
        onBack = onClose,
    )
}

/**
 * The hero's buttons: Play (Resume when [resumes]), the Quality pill when [showsPill], the star, Mark
 * watched (Mark unwatched when [watched]), and Add-on sources when [onAddonSources] is given. One row,
 * where the labels don't all fit, the highlighted button keeps its whole label and the others show
 * their icon alone, longest first. Menu or a held OK on Resume calls
 * [onResumeOptions], where there is one. With Play off, [playFocus] goes on the star
 * instead, so the page opens there.
 */
@Composable
private fun MovieButtons(
    resumes: Boolean,
    plays: Boolean,
    showsPill: Boolean,
    favourite: Boolean?,
    onSetFavourite: (Boolean) -> Unit,
    watched: Boolean,
    onSetWatched: (Boolean) -> Unit,
    onPlay: () -> Unit,
    onResumeOptions: (() -> Unit)?,
    onQuality: () -> Unit,
    onAddonSources: (() -> Unit)?,
    playFocus: FocusRequester,
    spot: ReturnSpot,
    modifier: Modifier = Modifier,
) {
    val play = stringResource(if (resumes) R.string.vod_resume else R.string.vod_play)
    val quality = stringResource(R.string.vod_quality).takeIf { showsPill }
    val star = favouriteLabel(favourite)
    val mark = stringResource(if (watched) R.string.options_mark_unwatched else R.string.options_mark_watched)
    val addons = stringResource(R.string.vod_addon_sources).takeIf { onAddonSources != null }
    BoxWithConstraints(modifier) {
        val row = rememberButtonRow(
            listOfNotNull(
                "play" to play,
                quality?.let { "quality" to it },
                "star" to star,
                "mark" to mark,
                addons?.let { "addons" to it },
            ),
            constraints.maxWidth,
        )
        fun fit(label: String) = row.fit(label)
        Row(horizontalArrangement = Arrangement.spacedBy(SetteeSpace.CardGap)) {
            PillButton(
                label = play,
                icon = Icons.Filled.PlayArrow,
                onClick = onPlay,
                modifier = (
                    if (plays) {
                        Modifier.focusRequester(
                            playFocus,
                        )
                    } else {
                        Modifier
                    }
                    ).returnSpot(spot, null).then(row.tracking("play")),
                enabled = plays,
                fit = fit(play),
                onOptions = onResumeOptions,
            )
            if (quality != null) {
                PillButton(
                    label = quality,
                    icon = Icons.Filled.HighQuality,
                    onClick = onQuality,
                    modifier = Modifier.returnSpot(spot, null).then(row.tracking("quality")),
                    fit = fit(quality),
                )
            }
            FavouriteButton(
                favourite,
                onSetFavourite,
                (if (plays) Modifier else Modifier.focusRequester(playFocus))
                    .returnSpot(spot, null)
                    .then(row.tracking("star")),
                fit(star),
            )
            PillButton(
                label = mark,
                icon = if (watched) Icons.Filled.RemoveDone else Icons.Filled.Check,
                onClick = { onSetWatched(!watched) },
                modifier = Modifier.returnSpot(spot, null).then(row.tracking("mark")),
                fit = fit(mark),
            )
            if (addons != null && onAddonSources != null) {
                PillButton(
                    label = addons,
                    icon = Icons.Filled.Extension,
                    onClick = onAddonSources,
                    modifier = Modifier.returnSpot(spot, null).then(row.tracking("addons")),
                    fit = fit(addons),
                )
            }
        }
    }
}

/**
 * How a row of buttons, each a key and its label, shows its labels, following which has the Highlight
 * so its label stays whole: by key, as Mark watched's label flips under it.
 */
@Stable
private class ButtonRow(
    private val labels: List<String>,
    private val fits: List<PillLabel>,
    private val onFocus: (String, Boolean) -> Unit,
) {
    fun fit(label: String): PillLabel = fits[labels.indexOf(label)]

    /** Follows whether the button [key] has the Highlight. */
    fun tracking(key: String): Modifier = Modifier.onFocusChanged { onFocus(key, it.isFocused) }
}

@Composable
private fun rememberButtonRow(buttons: List<Pair<String, String>>, rowWidth: Int): ButtonRow {
    var highlighted by remember { mutableStateOf<String?>(null) }
    val labels = buttons.map { it.second }
    val fits = rememberButtonLabels(
        labels,
        buttons.indexOfFirst { it.first == highlighted }.takeIf { it >= 0 },
        rowWidth,
        SetteeSpace.CardGap,
    )
    return ButtonRow(labels, fits) { key, focused ->
        if (focused) {
            highlighted = key
        } else if (highlighted == key) {
            highlighted = null
        }
    }
}

/**
 * Puts the Highlight on Play when the page opens, or back where the viewer left from ([spot]) when they
 * come back to it: a person's name, or a cover in More like this ([likeThisRow]), once [similar] is read.
 */
@Composable
private fun FirstHighlight(
    movie: Movie,
    spot: ReturnSpot,
    similar: List<Movie>?,
    likeThisRow: LazyListState,
    playFocus: FocusRequester,
) {
    val similarNow by rememberUpdatedState(similar)
    LaunchedEffect(movie.id) {
        delay(60)
        val back = when (val start = spot.start) {
            is PageSpot.Film -> spot.restoreAmong({ similarNow }, { PageSpot.Film(it.id) }) { likeThisRow.bringOut(it) }
            // Its row scrolls to it as the page is built (PeopleRows), so it may take a frame or two.
            is PageSpot.Person -> start in peopleSpots(movie) && spot.restoreSoon()
            else -> false
        }
        spot.settled()
        if (!back) runCatching { playFocus.requestFocus() }
    }
}

/** The film's title, meta line, synopsis and credits. */
@Composable
private fun MovieHero(movie: Movie, status: CoverStatus?) {
    Text(movie.displayTitle, style = SetteeType.Hero, maxLines = 2)
    Spacer(Modifier.height(8.dp))
    HeroMetaLine(
        heroMeta(
            firstGenre(movie.genre),
            movie.year?.toString(),
            movie.durationSeconds?.takeIf { it > 0 }?.let { runtimeText(it) },
            heroStatusText(status),
        ),
    )
    movie.plot?.takeIf { it.isNotBlank() }?.let {
        Spacer(Modifier.height(10.dp))
        Text(it, style = SetteeType.Synopsis, maxLines = 4, modifier = Modifier.fillMaxWidth(SYNOPSIS_WIDTH))
    }
    heroCredits(movie.cast, movie.director)?.let {
        Spacer(Modifier.height(10.dp))
        Text(
            it,
            style = SetteeType.Body,
            color = SetteeColors.QuietText,
            maxLines = 1,
            modifier = Modifier.fillMaxWidth(SYNOPSIS_WIDTH),
        )
    }
}

/** Films like this one, as covers that open their own page. */
@Composable
private fun ScreenFrameScope.MoreLikeThis(
    similar: List<Movie>,
    onOpenMovie: (Movie) -> Unit,
    state: LazyListState,
    spot: ReturnSpot,
    modifier: Modifier,
) {
    val memory = rememberShelfMemory(remember(similar) { similar.map { "movie:${it.id}" } })
    Shelf(stringResource(R.string.vod_more_like_this), memory, modifier, state) {
        items(similar, key = { it.id }) { film ->
            ArtCard(
                title = film.displayTitle,
                artworkUrl = film.posterUrl,
                onClick = { onOpenMovie(film) },
                size = ArtCardSize.Portrait,
                modifier = Modifier.returnSpot(spot, PageSpot.Film(film.id)).shelfCard(memory, "movie:${film.id}"),
                onOptions = openOptionsOn(OptionsSubject.OfMovie(film)),
            )
        }
    }
}

/** The top of More like this showing under the hero: its title and the tops of its covers. */
private val ROW_PEEK = 84.dp

private const val SYNOPSIS_WIDTH = 0.6f
