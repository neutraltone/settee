/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import androidx.room.withTransaction
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.db.PlaybackPositionDao
import app.opentv.data.db.SeriesDismissalDao
import app.opentv.data.model.Episode
import app.opentv.data.model.HandMark
import app.opentv.data.model.PlaybackPosition
import app.opentv.data.model.SeriesDismissal
import app.opentv.data.model.SeriesRef
import kotlinx.coroutines.flow.StateFlow

/**
 * The hand-set half of [ViewerLibrary], reached as `viewerLibrary.marks`: a Profile marking a title
 * Watched or Unwatched, or taking a card out of Continue Watching, and where it stands with one
 * title, which is what the options panel offers marks from. Only ViewerLibrary builds one.
 */
class HandMarks internal constructor(
    private val versions: VersionMarks,
    private val dismissals: SeriesDismissalDao,
    private val activeProfileId: StateFlow<Long>,
    private val clock: () -> Long,
) {
    /** Where the active Profile is with the movie or episode [mediaKey] across its Versions, as its page says. */
    suspend fun statusOf(mediaKey: String): WatchStatus = versions.statusOf(mediaKey)

    /** Where the active Profile is with [mediaKey] itself, whatever its other Versions say. */
    suspend fun ownStatusOf(mediaKey: String): WatchStatus = versions.ownStatusOf(mediaKey)

    /**
     * Marks the title of [mediaKey] Watched for the active Profile, whether or not it was ever played: the
     * Version Play would start, and any other In Progress one, which would otherwise stay in Continue
     * Watching.
     */
    suspend fun markWatched(mediaKey: String) = versions.markWatched(mediaKey, playing = false)

    /** As [markWatched], but marks [mediaKey] itself, the Version the player is on. */
    suspend fun markWatchedPlaying(mediaKey: String) = versions.markWatched(mediaKey, playing = true)

    /**
     * Marks the title of [mediaKey] Unwatched for the active Profile, in every Version with a position that
     * isn't already: no resume point, and Up Next worked out without it.
     */
    suspend fun markUnwatched(mediaKey: String) = versions.markUnwatched(mediaKey)

    /** Takes [card] out of the active Profile's Continue Watching. */
    suspend fun removeFromContinueWatching(card: ContinueWatchingCard) {
        when (card) {
            // Removing a movie is giving up on it, so it is not picked back up there either.
            is ContinueWatchingCard.Movie -> markUnwatched(MediaKey.Movie(card.movieId).stored)
            is ContinueWatchingCard.Series -> {
                if (card.progress != null) markUnwatched(card.episode.mediaKey)
                // Each Version played has a card of its own behind the one shown, which would take its place.
                versions.playedVersionsOf(card.episode).forEach { last ->
                    dismissals.upsert(
                        SeriesDismissal(
                            profileId = activeProfileId.value,
                            sourceId = last.sourceId,
                            seriesId = last.seriesId,
                            dismissedAtMillis = clock(),
                            lastSeason = last.season,
                            lastEpisode = last.episodeNumber,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Takes a series' removal from Continue Watching synced from another device if it is newer
     * than this device's for the same Profile and series. Returns whether it was taken.
     */
    internal suspend fun mergeSynced(dismissal: SeriesDismissal): Boolean {
        val existing = dismissals.get(dismissal.profileId, dismissal.sourceId, dismissal.seriesId)
        if (!isNewerChange(dismissal.dismissedAtMillis, existing?.dismissedAtMillis)) return false
        dismissals.upsert(dismissal)
        return true
    }
}

/**
 * Marks by the batch, for catching up on a series started elsewhere: a run of episodes or a whole
 * season, each reaching the database as one write. Reached as `viewerLibrary.catchUp`.
 */
class CatchUpMarks internal constructor(private val versions: VersionMarks) {
    /** Marks [episode] and every earlier episode of its show Watched for the active Profile. */
    suspend fun markWatchedUpTo(episode: Episode) {
        val show = versions.lookup.seriesOf(episode)
        versions.markEpisodesWatched(show, upTo(show, episode))
    }

    /** Marks every one of [season]'s episodes Watched, so Up Next is the episode after its last. */
    suspend fun markSeasonWatched(season: List<Episode>) {
        val first = season.firstOrNull() ?: return
        versions.markEpisodesWatched(versions.lookup.seriesOf(first), season)
    }

    /**
     * Marks [season]'s played episodes Unwatched, so Up Next is worked out from what remains. One
     * never played here is Unwatched already, and a mark on it would beat another device's progress.
     */
    suspend fun markSeasonUnwatched(season: List<Episode>) {
        val first = season.firstOrNull() ?: return
        versions.markEpisodesUnwatched(versions.lookup.seriesOf(first), season)
    }

    /** Whether [markWatchedUpTo] would mark an episode before [episode], rather than only [episode] itself. */
    suspend fun hasEarlierToMark(episode: Episode): Boolean {
        val show = versions.lookup.seriesOf(episode)
        val earlier = upTo(show, episode).filter { it.id != episode.id }
        return versions.statusesOf(show, earlier).any { it != WatchStatus.Watched }
    }

    /** Where the active Profile is with each of [season]'s episodes across its Versions, as its page says. */
    suspend fun statusesOf(season: List<Episode>): List<WatchStatus> {
        val first = season.firstOrNull() ?: return emptyList()
        return versions.statusesOf(versions.lookup.seriesOf(first), season)
    }

    private fun upTo(show: SeriesAcrossVersions, episode: Episode): List<Episode> = show.listed
        .filter { EPISODE_ORDER.compare(it, episode) <= 0 }
        // Specials sort first but aren't part of the story being caught up on.
        .filter { it.season > 0 || episode.season == 0 }
}

/** A series' episodes across its Versions: [listed] as its page lists them, opened on one of them, and [all]. */
internal class SeriesAcrossVersions(val listed: List<Episode>, val all: List<Episode>) {
    private val byNumber = all.groupBy { it.season to it.episodeNumber }

    /** [episode] and the same episode of every other Version; a repeat in its own Version is another episode. */
    fun inEveryVersion(episode: Episode): List<Episode> = listOf(episode) +
        byNumber[episode.season to episode.episodeNumber].orEmpty()
            .filter { it.sourceId != episode.sourceId || it.seriesId != episode.seriesId }
}

/**
 * Writes hand marks over a title's Versions (ADR 0007), for [HandMarks] and [CatchUpMarks], keeping the
 * Version that plays next the one it was: what plays follows the newest stamp, and a mark stamps rows.
 */
internal class VersionMarks(
    private val db: OpenTvDatabase,
    private val activeProfileId: StateFlow<Long>,
    private val clock: () -> Long,
    versionIds: VersionIds,
    private val qualities: () -> VodQualities?,
    private val positions: PlaybackPositionDao = db.positions(),
) {
    val lookup = VersionLookup(db, versionIds)

    suspend fun ownStatusOf(mediaKey: String): WatchStatus =
        positions.get(activeProfileId.value, mediaKey)?.let(::statusOf) ?: WatchStatus.Unwatched

    suspend fun statusOf(mediaKey: String): WatchStatus = when (val key = MediaKey.parse(mediaKey)) {
        is MediaKey.Movie -> {
            val mine = playedBy(MOVIE_PREFIX)
            filmStatusAcross(lookup.filmVersions(key).mapNotNull { mine[it] })
        }
        is MediaKey.Episode -> db.episodes().byId(key.episodeId)
            ?.let { statusesOf(lookup.seriesOf(it), listOf(it)).single() }
            ?: ownStatusOf(mediaKey)
        else -> ownStatusOf(mediaKey)
    }

    suspend fun statusesOf(show: SeriesAcrossVersions, episodes: List<Episode>): List<WatchStatus> {
        val mine = playedBy(EPISODE_PREFIX)
        return episodes.map { acrossVersions(show, it, mine) }
    }

    suspend fun markWatched(mediaKey: String, playing: Boolean) {
        val title = lookup.titleOf(mediaKey)
        write(title.opened, HandMark.WATCHED) { mine, plays ->
            val acted = if (playing) mediaKey else plays[mediaKey]?.start ?: mediaKey
            othersInProgress(title.versions, acted, mine) + acted
        }
    }

    suspend fun markUnwatched(mediaKey: String) {
        val title = lookup.titleOf(mediaKey)
        write(title.opened, HandMark.UNWATCHED) { mine, _ -> toUnmark(title.versions, mine) }
    }

    suspend fun markEpisodesWatched(show: SeriesAcrossVersions, titles: List<Episode>) {
        val ordered = titles.sortedWith(EPISODE_ORDER)
        write(lookup.openedIn(show, titles), HandMark.WATCHED) { mine, plays ->
            ordered.flatMap { episode ->
                // Already Watched ones are left as they are, so sync carries only what changed; the last
                // is written regardless, as Up Next follows the newest stamp.
                val acted = (plays[episode.mediaKey]?.start ?: episode.mediaKey).takeIf {
                    episode == ordered.last() || acrossVersions(show, episode, mine) != WatchStatus.Watched
                }
                othersInProgress(show.inEveryVersion(episode).map { it.mediaKey }, acted, mine) + listOfNotNull(acted)
            }
        }
    }

    suspend fun markEpisodesUnwatched(show: SeriesAcrossVersions, titles: List<Episode>) {
        val ordered = titles.sortedWith(EPISODE_ORDER)
        write(lookup.openedIn(show, titles), HandMark.UNWATCHED) { mine, _ ->
            ordered.flatMap { episode -> toUnmark(show.inEveryVersion(episode).map { it.mediaKey }, mine) }
        }
    }

    /** The last episode of [episode]'s own Version of its show, and of each other the active Profile has played. */
    suspend fun playedVersionsOf(episode: Episode): List<Episode> {
        val mine = playedBy(EPISODE_PREFIX)
        val own = SeriesRef(episode.sourceId, episode.seriesId)
        return (lookup.seriesOf(episode).all + episode).groupBy { SeriesRef(it.sourceId, it.seriesId) }
            .filter { (ref, ofVersion) -> ref == own || ofVersion.any { it.mediaKey in mine } }
            .map { (_, ofVersion) -> ofVersion.maxWith(EPISODE_ORDER) }
    }

    private suspend fun playedBy(
        prefix: String,
        profileId: Long = activeProfileId.value,
    ): Map<String, PlaybackPosition> = positions.ofKind(profileId, prefix).associateBy { it.mediaKey }

    /**
     * Marks the keys [choose] picks, last one newest, from the Profile's positions and what Play would start
     * for each of [opened]. The titles' Versions are looked up before the transaction: grouping them
     * reads the database from elsewhere.
     */
    private suspend fun write(
        opened: VersionLookup.Opened,
        mark: HandMark,
        choose: (mine: Map<String, PlaybackPosition>, plays: Map<String, NextPlay>) -> List<String>,
    ) {
        val profileId = activeProfileId.value
        val nextPlays = qualities()?.nextPlays(opened.films, opened.episodes) ?: NextPlays.AS_OPENED
        db.withTransaction {
            val mine = playedBy(MOVIE_PREFIX, profileId) + playedBy(EPISODE_PREFIX, profileId)
            val before = nextPlays.given(mine)
            val keys = choose(mine, before).distinct()
            if (keys.isEmpty()) return@withTransaction
            val newest = clock()
            val rows = keys.associateWith { markedPosition(profileId, it, mine[it], mark, newest) }
            val now = mine + stamped(keys, rows, newest)
            val after = nextPlays.given(now)
            val moved = before.filter { (key, play) ->
                play.preferred != null && after[key]?.preferred?.key != play.preferred.key
            }
            val kept = KeptPlaying.of(before.values, moved.values)
            kept.choices.forEach { qualities()?.keepPlaying(it, newest) }
            val order = withRestamped(keys, kept.rowsToRestamp(now), now, followed(opened.episodes, now), mark)
            positions.upsertAll(stamped(order, now, newest).values.toList())
        }
    }
}

private fun acrossVersions(
    show: SeriesAcrossVersions,
    episode: Episode,
    mine: Map<String, PlaybackPosition>,
): WatchStatus {
    val everyVersion = show.inEveryVersion(episode)
    val known = everyVersion.mapNotNull { one -> mine[one.mediaKey]?.let { one.id to statusOf(it) } }
    return EpisodeStatuses(known.toMap()).anyOf(everyVersion.map { it.id })
}

/** [versions] part way through, but for [acted], oldest first; those never played are left alone. */
private fun othersInProgress(versions: List<String>, acted: String?, mine: Map<String, PlaybackPosition>) =
    versions.mapNotNull { mine[it] }
        .filter { it.mediaKey != acted && statusOf(it) is WatchStatus.InProgress }
        .sortedBy { it.updatedAtMillis }
        .map { it.mediaKey }

/** Those of [versions] with a position that isn't Unwatched already, oldest first. */
private fun toUnmark(versions: List<String>, mine: Map<String, PlaybackPosition>) = versions.mapNotNull { mine[it] }
    .filter { statusOf(it) != WatchStatus.Unwatched }
    .sortedBy { it.updatedAtMillis }
    .map { it.mediaKey }

/** Finds a title's rows across its Versions, for marking them together. */
internal class VersionLookup(private val db: OpenTvDatabase, private val versionIds: VersionIds) {
    /** A title's [versions] by key, and what [opened] asks about what plays. */
    class Title(val versions: List<String>, val opened: Opened)

    /** What a mark could change the next Version of: a film's Versions, or every episode of a show's. */
    class Opened(val films: List<MediaKey.Movie> = emptyList(), val episodes: List<Episode> = emptyList())

    suspend fun seriesOf(episode: Episode): SeriesAcrossVersions {
        val series = db.series().bySeriesId(episode.sourceId, episode.seriesId)
        val others = series?.let { db.versionsOf(it, versionIds) }.orEmpty().filter { it.id != series?.id }
        val page = ShowEpisodes.of(
            opened = db.episodes().forSeries(episode.sourceId, episode.seriesId),
            others = others.map { db.episodes().forSeries(it.sourceId, it.seriesId) },
        )
        return SeriesAcrossVersions(page.shown, page.all)
    }

    suspend fun titleOf(mediaKey: String): Title = when (val key = MediaKey.parse(mediaKey)) {
        is MediaKey.Movie -> {
            val versions = filmVersions(key)
            Title(versions, Opened(films = versions.mapNotNull { MediaKey.parse(it) as? MediaKey.Movie }))
        }
        is MediaKey.Episode -> db.episodes().byId(key.episodeId)?.let { episode ->
            val show = seriesOf(episode)
            Title(show.inEveryVersion(episode).map { it.mediaKey }, openedIn(show, listOf(episode)))
        } ?: Title(listOf(mediaKey), Opened())
        else -> Title(listOf(mediaKey), Opened())
    }

    fun openedIn(show: SeriesAcrossVersions, titles: List<Episode>) =
        Opened(episodes = (titles + show.all).distinctBy { it.id })

    suspend fun filmVersions(key: MediaKey.Movie): List<String> {
        val versions = db.movies().byId(key.movieId)?.let { db.versionsOf(it, versionIds) }.orEmpty()
        return (listOf(key.stored) + versions.map { it.mediaKey }).distinct()
    }
}
