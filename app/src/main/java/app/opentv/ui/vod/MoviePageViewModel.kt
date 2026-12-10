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
import app.opentv.data.model.Movie
import app.opentv.data.repo.CoverStatus
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Opened
import app.opentv.ui.VodViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything Movie Details draw, as one value. [ready] is the first showing's gate: until it passes the
 * page shows [LoadingDetail], or the Hero of [handedOver] when whatever opened it handed one over (#766),
 * and once it has it stays passed, so the page then only updates in place.
 */
data class MoviePage(
    val movie: Movie? = null,
    val gone: Boolean = false,
    /** Playing it would pick up partway, so the main button is Resume. */
    val resumes: Boolean = false,
    val versions: PageVersions = PageVersions(),
    val status: CoverStatus? = null,
    /** More like this; null while it's being picked. */
    val similar: List<Movie>? = null,
    val ready: Boolean = false,
    /** The film as whatever opened the page had it ([TitleHandover]), to draw the Hero from until [movie] is read. */
    val handedOver: Movie? = null,
)

/**
 * The state of one Movie Details, owned by its back stack entry (#758), as [SeriesPageViewModel] is for
 * Series Details: kept while a player covers the page, drawn at once on Back, cleared when it's popped.
 * The film is opened, which asks its provider and TMDB, once per entry; the rest is read from what's
 * stored, again while the page is watched, so a resume point the player recorded shows on Back in place.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MoviePageViewModel(private val vod: VodViewModel, private val movieId: Long) : ViewModel() {
    // Taken once, as the entry is made: the Hero draws from it on the first frame, before any read is back.
    private val first = MoviePage(handedOver = vod.handover.movie(movieId))
    private val opened = MutableStateFlow(first)
    private val similar = MutableStateFlow<List<Movie>?>(null)

    // Bumped after a choice or a mark, which change what's stored without changing the film's status.
    private val changed = MutableStateFlow(0)

    // What the stored reads last gave, so a re-subscription starts from it rather than from nothing.
    private var lastRead: StoredRead? = null

    // Set once, and never reset by a re-subscription: the gate is for the first showing only.
    private var shown = false

    init {
        viewModelScope.launch {
            vod.openMovie(movieId).collect { film ->
                when (film) {
                    Opened.Gone -> opened.update { it.copy(gone = true) }
                    is Opened.Found -> opened.update { it.copy(movie = film.title) }
                }
            }
        }
        // Once per entry, so it doesn't change under the viewer when TMDB's recommendations arrive: they're
        // used next time. Apart from the film's own load, so the Hero never waits on it.
        viewModelScope.launch {
            similar.value = vod.moreLikeThis(opened.mapNotNull { it.movie }.first())
        }
    }

    /** The viewer chose [chosen] in the Quality pill. */
    fun chooseVersion(chosen: MediaKey) {
        viewModelScope.launch {
            vod.chooseVersion(chosen)
            changed.value++
        }
    }

    /** Marks the film watched or not; outlives the page, as [VodViewModel.markMovie] does. */
    fun setWatched(watched: Boolean) {
        val movie = opened.value.movie ?: return
        viewModelScope.launch {
            vod.markMovie(movie, watched).join()
            changed.value++
        }
    }

    // What the buttons depend on, read side by side, so they're all there when the page shows rather than
    // arriving one by one: Resume replacing Play. Again for a fill-in, as a bare film that gains a TMDB id
    // may join other Versions (ADR 0007), and whenever its status changes, as a resume point may have.
    private val storedRead: Flow<StoredRead?> = opened
        .mapNotNull { it.movie }
        .distinctUntilChanged()
        .flatMapLatest { movie ->
            combine(vod.movieStatus(movieId), changed) { status, _ -> status }
                .mapLatest { status ->
                    coroutineScope {
                        val resumes = async { vod.resumesPartway(movie) }
                        val versions = async { vod.pageVersions(MediaKey.Movie(movie.id)) }
                        StoredRead(resumes.await(), versions.await(), status)
                    }
                }
        }
        .onEach { lastRead = it }

    /** The page, for as long as its entry is on the back stack; the last value comes back at once on return. */
    val page: StateFlow<MoviePage> = combine(
        opened,
        // Null until first read, so the page can say Gone, or wait, before it's read.
        storedRead.onStart { emit(lastRead) },
        similar,
    ) { page, read, likeThis ->
        shown = shown || (page.movie != null && read != null)
        if (read == null) {
            page.copy(similar = likeThis, ready = shown)
        } else {
            page.copy(
                resumes = read.resumes,
                versions = read.versions,
                status = read.status,
                similar = likeThis,
                ready = shown,
            )
        }
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(KEEP_MILLIS), first)

    private data class StoredRead(val resumes: Boolean, val versions: PageVersions, val status: CoverStatus?)

    private companion object {
        const val KEEP_MILLIS = 5_000L
    }
}

/** [movieId]'s page state, owned by the back stack entry composing it. */
@Composable
fun moviePageViewModel(movieId: Long, vod: VodViewModel): MoviePageViewModel =
    viewModel(key = "movie-page:$movieId") { MoviePageViewModel(vod, movieId) }
