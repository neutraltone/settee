/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.data.model.SeriesRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Chooses the Title Logos of the titles a viewer is likely to open next, before any Hero shows them (#795):
 * the [library]'s (Continue Watching, recently played, Favourites) and the first cards of each row [offer]ed
 * by Home and For you. Without it, a title's first visit always showed its written title, since a Hero
 * only chose once it had drawn it. Choosing downloads a logo to the disk cache and saves the choice on the
 * row ([choose]); nothing goes into memory, where a card taking the Highlight puts it ([TitleLogos.promote]
 * in the UI). The rows' candidates come from TMDB's background pass, newest titles first, so a title it
 * hasn't reached yet is asked about at once ([askTmdb]).
 *
 * One title at a time, and each at most once for the candidates it has, so it never competes with the
 * screen for more than one download: the Stick has four slow cores.
 */
class TitleLogosAhead(
    /** The library's titles, most likely to be opened first. */
    private val library: Flow<List<TitleRef>>,
    /** These titles' rows as stored, and again whenever they change; those gone left out. */
    private val stored: (List<TitleRef>) -> Flow<List<TitleLogoSubject>>,
    /** Asks TMDB about a title it hasn't answered yet, as its Details do, saving the answer on its row. */
    private val askTmdb: suspend (TitleLogoSubject) -> Unit,
    /** Chooses a title's logo, onto the disk only, saving the choice on its row ([TitleLogos.chooseAhead]). */
    private val choose: suspend (TitleLogoSubject) -> Unit,
) {
    private val rows = MutableStateFlow<Map<String, List<TitleRef>>>(emptyMap())

    /** Asked TMDB about in this process: one it has no match for stays unanswered. */
    private val asked = HashSet<TitleRef>()

    /** Looked at with these candidates: a choice left undecided is tried again only once they change. */
    private val tried = HashSet<Pair<TitleRef, String>>()

    /**
     * Forgets which titles TMDB was asked about and which were looked at, as the language in use changes and
     * every title's logos are cleared, to be fetched in the new one.
     */
    fun forget() {
        asked.clear()
        tried.clear()
    }

    /** [row]'s cards have loaded: its first few are worth choosing ahead. Replaces what [row] offered before. */
    fun offer(row: String, titles: List<TitleRef>) = rows.update { it + (row to titles.take(ROW_CARDS)) }

    /** Chooses ahead until cancelled, again whenever the titles or their stored candidates change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun run() {
        combine(library, rows) { library, rows -> (library + rows.values.flatten()).distinct().take(MOST_TITLES) }
            .distinctUntilChanged()
            .flatMapLatest { refs ->
                stored(refs).map { found ->
                    val byRef = found.associateBy { it.ref }
                    refs.mapNotNull(byRef::get)
                }
            }
            .distinctUntilChanged()
            // Each pass runs to its end, so a choice isn't cut off half downloaded by the save before it.
            .conflate()
            .collect(::chooseAmong)
    }

    private suspend fun chooseAmong(titles: List<TitleLogoSubject>) {
        // TMDB first, so a title it answers with candidates is chosen in the next pass.
        for (title in titles) {
            if (title.logos == null && title.ref !in asked) {
                attempt { askTmdb(title) }
                asked += title.ref
            }
        }
        val undecided = titles.filter { it.chosen == null && splitTitleLogos(it.logos).isNotEmpty() }
        for (title in undecided) {
            if (tried.add(title.ref to title.logos.orEmpty())) attempt { choose(title) }
        }
    }

    /** [step], a failure in it left for a Hero to meet: one title's mustn't stop the rest being chosen. */
    private suspend fun attempt(step: suspend () -> Unit) {
        runCatching { step() }.onFailure { if (it is CancellationException) throw it }
    }

    private companion object {
        /** A row's cards worth choosing ahead: about as many as a row shows before it scrolls. */
        const val ROW_CARDS = 10

        /** The most titles chosen ahead, which also keeps the read of their rows well inside SQLite's limit. */
        const val MOST_TITLES = 200
    }
}

/**
 * The library's titles to choose Title Logos ahead for, most likely to be opened first: the active Profile's
 * [continueWatching] (the film, or the episode's show), the films and shows it played last ([recentFilms],
 * [recentShows]), then its [favourites], most recently starred first. Each list capped, and read again
 * whenever Continue Watching or the Favourites change, as playing anything changes the first.
 */
fun libraryTitles(
    continueWatching: Flow<List<ContinueWatchingCard>>,
    favourites: Flow<List<VodTitle>>,
    recentFilms: suspend (limit: Int) -> List<Long>,
    recentShows: suspend (limit: Int) -> List<SeriesRef>,
    /** The local id of the show a provider lists by its id; null if it isn't stored. */
    showId: suspend (sourceId: Long, seriesId: String) -> Long?,
): Flow<List<TitleRef>> = combine(continueWatching, favourites) { watching, starred ->
    val inProgress = watching.take(CONTINUE_WATCHING).mapNotNull { card ->
        when (card) {
            is ContinueWatchingCard.Movie -> TitleRef(TitleKind.MOVIE, card.movieId)
            is ContinueWatchingCard.Series ->
                showId(card.episode.sourceId, card.episode.seriesId)?.let { TitleRef(TitleKind.SERIES, it) }
        }
    }
    val played = recentFilms(RECENTLY_PLAYED).map { TitleRef(TitleKind.MOVIE, it) } +
        recentShows(RECENTLY_PLAYED).mapNotNull { ref ->
            showId(ref.sourceId, ref.seriesId)?.let { TitleRef(TitleKind.SERIES, it) }
        }
    val favouriteTitles = starred.take(FAVOURITES).map { it.titleLogoSubject.ref }
    (inProgress + played + favouriteTitles).distinct()
}

private const val CONTINUE_WATCHING = 30
private const val RECENTLY_PLAYED = 20
private const val FAVOURITES = 50
