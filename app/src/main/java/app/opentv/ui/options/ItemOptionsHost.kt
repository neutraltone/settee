/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.options

import android.app.Application
import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.opentv.R
import app.opentv.core.ServiceLocator
import app.opentv.core.requestIgnoreBatteryOptimizations
import app.opentv.data.model.Episode
import app.opentv.data.model.GuideProgramme
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.shownName
import app.opentv.data.parser.displayTitle
import app.opentv.data.repo.CatalogRepository
import app.opentv.data.repo.CatchUpMarks
import app.opentv.data.repo.ContinueWatchingCard
import app.opentv.data.repo.LineupChannel
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.VodTitle
import app.opentv.data.repo.mediaKey
import app.opentv.ui.ChannelsViewModel
import app.opentv.ui.RecordingBackgroundDialog
import app.opentv.ui.RecordingBackgroundPrompt
import app.opentv.ui.ResumeItem
import app.opentv.ui.channels.ProgrammeDetails
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** What an options panel is open on, and the heading it shows. */
sealed interface OptionsSubject {
    val title: String

    data class OfMovie(val movie: Movie) : OptionsSubject {
        override val title get() = movie.displayTitle
    }

    data class OfSeries(val series: Series) : OptionsSubject {
        override val title get() = series.displayTitle
    }

    /**
     * [title] is how the series page lists the episode. [onAddonSources] opens the page's picker of the
     * episode's add-on streams, and is null when the viewer has no add-ons: only the page has the picker.
     */
    data class OfEpisode(val episode: Episode, override val title: String, val onAddonSources: (() -> Unit)? = null) :
        OptionsSubject

    /** A season header on the series page: [episodes] are the season's, [title] how the header reads. */
    data class OfSeason(val episodes: List<Episode>, override val title: String) : OptionsSubject

    data class OfContinueWatching(val item: ResumeItem) : OptionsSubject {
        override val title get() = item.title
    }

    /**
     * A channel with all its Qualities, which every action covers. [onWatch] is what Select does on
     * the surface it was opened from: only that surface knows what has to happen before playing,
     * such as Home stopping its preview, and the player switches channel rather than opening another.
     */
    data class OfChannel(val channel: LineupChannel, val onWatch: () -> Unit = {}) : OptionsSubject {
        override val title get() = channel.primary.shownName
    }

    data class OfRecentSearch(override val title: String) : OptionsSubject
}

/**
 * Opens the options panel on a subject, for the card's `screen`; null where no [ItemOptionsHost] is
 * above, so a card drawn on its own (a test, a preview) is plainly clickable. Cards read it through
 * [currentOpenOptions], which says which screen they're on.
 */
val LocalOpenOptions =
    staticCompositionLocalOf<((OptionsSubject, LeaveScreen, screen: LifecycleOwner) -> Unit)?> { null }

/**
 * Opens the options panel on a subject from the screen this is called in; null with no
 * [ItemOptionsHost] above. The screen is the card's own, not whichever is on top when the panel opens:
 * a long press landing as the screen changes would otherwise tie the panel to the incoming screen.
 */
@Composable
fun currentOpenOptions(): ((OptionsSubject, LeaveScreen) -> Unit)? {
    val open = LocalOpenOptions.current ?: return null
    val screen = LocalLifecycleOwner.current
    return remember(open, screen) { { subject, leave -> open(subject, leave, screen) } }
}

/**
 * How an option that leaves the screen gets where it says. The app ties each move to the card's
 * [screen][leaving], so it's dropped once the viewer has left that screen.
 */
fun interface OptionsNavigator {
    /** Where the options of a panel opened on [screen] go. */
    fun leaving(screen: LifecycleOwner): (OptionsDestination) -> Unit
}

/**
 * How a screen lets the panel leave it for the next one: whatever it does before a card's usual
 * Select leaves, then `go`. The panel sits above the screens, so it can't know what that is.
 */
typealias LeaveScreen = (go: () -> Unit) -> Unit

/** For a screen with nothing to do before leaving. */
val LeaveDirectly: LeaveScreen = { go -> go() }

/** To call whenever a recording is started or booked, wherever from. */
val LocalRecordingStarted = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Holds the app's one options panel. Cards anywhere below open it through [LocalOpenOptions]
 * rather than each screen threading a callback and a panel of its own down to every card.
 * [navigator] takes the options that leave the screen where they say.
 */
@Composable
fun ItemOptionsHost(
    navigator: OptionsNavigator = OptionsNavigator { {} },
    viewModel: ItemOptionsViewModel = viewModel(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var open by remember { mutableStateOf<OpenPanel?>(null) }
    var scheduling by remember { mutableStateOf<Scheduling?>(null) }
    var showBackgroundPrompt by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val currentNavigator by rememberUpdatedState(navigator)
    val openOptions: (OptionsSubject, LeaveScreen, LifecycleOwner) -> Unit = remember(viewModel, scope) {
        { subject, leave, screen ->
            val navigate = currentNavigator.leaving(screen)
            scope.launch {
                open = OpenPanel(
                    subject,
                    viewModel.optionsFor(subject),
                    viewModel.destinationsFor(subject),
                    leave,
                    navigate,
                )
            }
        }
    }
    // First time the viewer records or schedules while the app isn't exempt from battery optimisation,
    // offer the exemption so the capture survives standby. Once per session; never blocks recording.
    val recordingStarted: () -> Unit = remember(context) {
        {
            if (RecordingBackgroundPrompt.shouldShow(context)) {
                RecordingBackgroundPrompt.markShown()
                showBackgroundPrompt = true
            }
        }
    }

    fun chooseForChannel(subject: OptionsSubject.OfChannel, option: ItemOption) {
        when (option) {
            ItemOption.ScheduleLater -> scope.launch {
                // The panel stays up, moving on to its next list.
                val later = viewModel.channels.laterProgrammes(subject.channel).map(ItemOption::LaterProgramme)
                open = OpenPanel(subject, later, destinations = emptyMap(), leave = LeaveDirectly, navigate = {})
            }
            is ItemOption.LaterProgramme -> {
                open = null
                scheduling = Scheduling(ChannelsViewModel.Row(subject.channel), option.programme.listed(), subject)
            }
            ItemOption.Watch -> {
                open = null
                subject.onWatch()
            }
            ItemOption.OpenInExternalPlayer -> {
                open = null
                scope.launch { viewModel.channels.openInExternalPlayer(context, subject.channel) }
            }
            else -> {
                open = null
                viewModel.choose(subject, option)
                tellViewer(context, subject, option, recordingStarted)
            }
        }
    }

    val activeRecordings by viewModel.channels.activeRecordings.collectAsState(initial = emptyList())
    val sources by viewModel.channels.sources.collectAsState(initial = emptyList())
    ConfirmLiveHost(activeRecordings, viewModel.channels::stopRecording) {
        CompositionLocalProvider(
            LocalOpenOptions provides openOptions,
            LocalRecordingStarted provides recordingStarted,
        ) {
            content()
            scheduling?.let { (row, programme, subject) ->
                ProgrammeDetails(
                    targetRow = row,
                    programme = programme,
                    nowMillis = System.currentTimeMillis(),
                    sources = sources,
                    activeRecordings = activeRecordings,
                    scope = scope,
                    onWatch = { subject.onWatch() },
                    // Only a finished programme offers catch-up, and these are all still to come.
                    onPlayCatchup = {},
                    onDismiss = { scheduling = null },
                )
            }
        }
        open?.let { panel ->
            OptionsPanel(
                title = panel.subject.title,
                options = panel.options,
                onChoose = { option ->
                    val subject = panel.subject
                    if (subject is OptionsSubject.OfChannel) {
                        chooseForChannel(subject, option)
                    } else {
                        open = null
                        // Known before the panel opened: looking it up now would hand the highlight back
                        // to the card first, where a quick Select would navigate as well.
                        when (val destination = panel.destinations[option]) {
                            null -> viewModel.choose(subject, option)
                            else -> panel.leave { panel.navigate(destination) }
                        }
                    }
                },
                onDismiss = { open = null },
            )
        }
    }
    if (showBackgroundPrompt) {
        RecordingBackgroundDialog(
            onAllow = {
                showBackgroundPrompt = false
                context.requestIgnoreBatteryOptimizations()
            },
            onDismiss = { showBackgroundPrompt = false },
        )
    }
}

/** The programme picked from a channel's Schedule a later programme list. */
private data class Scheduling(
    val row: ChannelsViewModel.Row,
    val programme: GuideProgramme,
    val subject: OptionsSubject.OfChannel,
)

/** Says what a channel action did, as the guide always has, and where a hidden channel can be found. */
private fun tellViewer(
    context: Context,
    subject: OptionsSubject.OfChannel,
    option: ItemOption,
    recordingStarted: () -> Unit,
) {
    val name = subject.channel.primary.shownName
    val message = when (option) {
        ItemOption.HideChannel -> context.getString(R.string.options_channel_hidden, name)
        ItemOption.RecordNow -> context.getString(R.string.rec_recording_started_see_tab, name)
        ItemOption.StopRecording -> context.getString(R.string.rec_recording_stopped)
        is ItemOption.RecordWholeSeries ->
            context.getString(R.string.rec_series_recording_set, option.programme.title)
        else -> return
    }
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    if (option == ItemOption.RecordNow || option is ItemOption.RecordWholeSeries) recordingStarted()
}

private class OpenPanel(
    val subject: OptionsSubject,
    val options: List<ItemOption>,
    val destinations: Map<ItemOption, OptionsDestination>,
    val leave: LeaveScreen,
    val navigate: (OptionsDestination) -> Unit,
)

/** Where an option that leaves the screen goes; the app's navigation turns it into a route. */
sealed interface OptionsDestination {
    /** The player, at 0 rather than [key]'s resume point. */
    data class PlayFromStart(val key: MediaKey) : OptionsDestination

    data class MoviePage(val movieId: Long) : OptionsDestination

    data class SeriesPage(val seriesId: Long) : OptionsDestination
}

/** Works out what a subject's panel offers, and does what was chosen, for the active Profile. */
class ItemOptionsViewModel @JvmOverloads constructor(
    app: Application,
    private val graph: ServiceLocator.Graph = ServiceLocator.get(app),
) : AndroidViewModel(app) {
    private val library get() = graph.viewerLibrary
    private val catalog get() = graph.catalogRepository

    val channels = ChannelOptions(graph)

    suspend fun optionsFor(subject: OptionsSubject): List<ItemOption> = when (subject) {
        is OptionsSubject.OfMovie -> OptionsFor.Movie(
            library.marks.statusOf(subject.movie.mediaKey),
            isFavourite(subject.movie),
        )
        is OptionsSubject.OfSeries -> OptionsFor.Series(isFavourite(subject.series))
        is OptionsSubject.OfEpisode -> OptionsFor.Episode(
            library.marks.statusOf(subject.episode.mediaKey),
            library.catchUp.hasEarlierToMark(subject.episode),
            addonSources = subject.onAddonSources != null,
        )
        is OptionsSubject.OfSeason -> {
            OptionsFor.Season(library.catchUp.statusesOf(subject.episodes))
        }
        is OptionsSubject.OfChannel -> {
            val ids = library.favourites.channelIds().first()
            channels.factsAbout(subject.channel, ids)
        }
        is OptionsSubject.OfContinueWatching -> {
            val favourite = when (val title = catalog.resolve(subject.item)) {
                is Resolved.MovieCard -> isFavourite(title.movie)
                is Resolved.SeriesCard -> title.series?.let { isFavourite(it) }
                null -> null
            }
            OptionsFor.ContinueWatching(
                // The card's own, unlike a cover's: a rewatch of a title Watched in another Version still resumes.
                library.marks.ownStatusOf(subject.item.key.stored),
                inCatalogue = favourite != null,
                favourite = favourite == true,
            )
        }
        is OptionsSubject.OfRecentSearch -> OptionsFor.RecentSearch
    }.options()

    /** Where the options that leave the screen go on [subject]; the rest stay on it. */
    suspend fun destinationsFor(subject: OptionsSubject): Map<ItemOption, OptionsDestination> = buildMap {
        playKeyOf(subject)?.let { put(ItemOption.PlayFromStart, OptionsDestination.PlayFromStart(it)) }
        catalog.pageOf(subject)?.let { put(ItemOption.ShowInfo, it) }
    }

    fun choose(subject: OptionsSubject, option: ItemOption): Job = viewModelScope.launch {
        when (subject) {
            is OptionsSubject.OfMovie -> chooseFor(subject.movie, option)
            is OptionsSubject.OfSeries -> setFavourite(subject.series, option)
            is OptionsSubject.OfEpisode -> {
                // Only the page it was opened from has the picker, so the panel hands Add-on sources back.
                if (option == ItemOption.AddonSources) subject.onAddonSources?.invoke()
                mark(subject.episode.mediaKey, option)
                library.catchUp.chooseUpToHere(subject.episode, option)
            }
            is OptionsSubject.OfSeason -> library.catchUp.chooseForSeason(subject.episodes, option)
            is OptionsSubject.OfChannel -> channels.choose(subject.channel, option)
            is OptionsSubject.OfContinueWatching -> chooseFor(subject.item, option)
            is OptionsSubject.OfRecentSearch -> if (option == ItemOption.RemoveRecentSearch) {
                library.recentSearches.remove(subject.title)
            }
        }
    }

    private suspend fun chooseFor(movie: Movie, option: ItemOption) {
        mark(movie.mediaKey, option)
        setFavourite(movie, option)
    }

    private suspend fun chooseFor(item: ResumeItem, option: ItemOption) {
        val title = catalog.resolve(item) ?: return
        mark(item.key.stored, option)
        if (option == ItemOption.RemoveFromContinueWatching) library.marks.removeFromContinueWatching(title.card)
        when (title) {
            is Resolved.MovieCard -> setFavourite(title.movie, option)
            is Resolved.SeriesCard -> title.series?.let { setFavourite(it, option) }
        }
    }

    private suspend fun mark(mediaKey: String, option: ItemOption) = when (option) {
        ItemOption.MarkWatched -> library.marks.markWatched(mediaKey)
        ItemOption.MarkUnwatched -> library.marks.markUnwatched(mediaKey)
        else -> Unit
    }

    private suspend fun setFavourite(movie: Movie, option: ItemOption) = favouriteChoice(option)?.let {
        library.favourites.set(movie, it)
    }

    private suspend fun setFavourite(series: Series, option: ItemOption) = favouriteChoice(option)?.let {
        library.favourites.set(series, it)
    }

    private suspend fun isFavourite(movie: Movie) = library.favourites.isFavourite(VodTitle.OfMovie(movie))

    private suspend fun isFavourite(series: Series) = library.favourites.isFavourite(VodTitle.OfSeries(series))
}

/** The title behind a Continue Watching card, or null when it has left the catalogue. */
private suspend fun CatalogRepository.resolve(item: ResumeItem): Resolved? = when (
    val card =
        item.card ?: cardOf(item)
) {
    is ContinueWatchingCard.Movie -> movie(card.movieId)?.let { Resolved.MovieCard(it, card) }
    is ContinueWatchingCard.Series -> Resolved.SeriesCard(seriesOf(card.episode), card)
    null -> null
}

/**
 * The card of one drawn from the Home saved last time, which keeps only its key (#595): looked up again
 * by that, so its options work before the fresh rows come. Null when its title has gone since.
 */
private suspend fun CatalogRepository.cardOf(item: ResumeItem): ContinueWatchingCard? = when (val key = item.key) {
    is MediaKey.Movie -> movie(key.movieId)?.let { ContinueWatchingCard.Movie(it.id, item.progress ?: 0f) }
    is MediaKey.Episode -> episode(key.episodeId)?.let {
        ContinueWatchingCard.Series(it, item.progress, item.newEpisode)
    }
    else -> null
}

private sealed interface Resolved {
    val card: ContinueWatchingCard

    data class MovieCard(val movie: Movie, override val card: ContinueWatchingCard) : Resolved

    data class SeriesCard(val series: Series?, override val card: ContinueWatchingCard) : Resolved
}

private suspend fun CatalogRepository.pageOf(subject: OptionsSubject): OptionsDestination? = when (subject) {
    is OptionsSubject.OfMovie -> OptionsDestination.MoviePage(subject.movie.id)
    is OptionsSubject.OfSeries -> OptionsDestination.SeriesPage(subject.series.id)
    is OptionsSubject.OfContinueWatching -> when (val title = resolve(subject.item)) {
        is Resolved.MovieCard -> OptionsDestination.MoviePage(title.movie.id)
        is Resolved.SeriesCard -> title.series?.let { OptionsDestination.SeriesPage(it.id) }
        null -> null
    }
    else -> null
}

private fun playKeyOf(subject: OptionsSubject): MediaKey? = when (subject) {
    is OptionsSubject.OfMovie -> MediaKey.Movie(subject.movie.id)
    is OptionsSubject.OfEpisode -> MediaKey.Episode(subject.episode.id)
    is OptionsSubject.OfContinueWatching -> subject.item.key
    else -> null
}

private suspend fun CatchUpMarks.chooseUpToHere(episode: Episode, option: ItemOption) {
    if (option == ItemOption.MarkWatchedUpToHere) markWatchedUpTo(episode)
}

private suspend fun CatchUpMarks.chooseForSeason(episodes: List<Episode>, option: ItemOption) = when (option) {
    ItemOption.MarkSeasonWatched -> markSeasonWatched(episodes)
    ItemOption.MarkSeasonUnwatched -> markSeasonUnwatched(episodes)
    else -> Unit
}

private fun favouriteChoice(option: ItemOption): Boolean? = when (option) {
    ItemOption.AddFavourite -> true
    ItemOption.RemoveFavourite -> false
    else -> null
}
