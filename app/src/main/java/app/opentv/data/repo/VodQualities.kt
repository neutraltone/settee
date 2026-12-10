/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.model.Episode
import app.opentv.data.model.PlaybackPosition
import app.opentv.data.model.Series
import app.opentv.data.model.StreamKind
import app.opentv.data.model.knownTmdbId
import app.opentv.player.DecoderList
import app.opentv.player.playsQualityRanked
import java.util.IdentityHashMap
import java.util.Locale
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Which Version of a Movie or Episode plays. A provider lists each of a title's Versions as a row of its
 * own in its own category (`4K-TOP - Superbad`, `EN - Superbad`), and the prefixes differ, so names don't
 * join them and browsing one category shows only one. What joins them is their TMDB id (ADR 0007).
 *
 * What plays is the Version the Profile last played or chose, whichever was later, when this device can
 * play it. Otherwise it's the best Quality this device can play in its language, with cam copies last.
 * Settee never switches language on its own: when only another language plays, the Plan says so and
 * the viewer is asked.
 */
class VodQualities(
    db: OpenTvDatabase,
    catalog: CatalogRepository,
    private val decoders: DecoderList,
    private val profileSettings: ProfileSettings,
    // Normalised, as an older Android names Indonesian `in` and Hebrew `iw`.
    private val deviceLanguage: () -> String = { baseLanguage(Locale.getDefault().language) ?: "" },
    versionIds: VersionIds = VersionIds.BY_TMDB,
) {
    private val versions = TitleVersionLookup(db, catalog, decoders, profileSettings.activeProfileId, versionIds)

    /** One Version: what plays it and what a viewer calls its Quality, which may be nothing. */
    data class Quality(val key: MediaKey, val label: String)

    /**
     * [start] is what plays, and [lower] what to step down to, best first. [skipped] is what the title
     * opened was called, when this device isn't going to try it at all. [otherLanguages] are the
     * Versions that would play when none in the device's language does: [start] is then the one opened,
     * and the viewer is asked before any of them plays, in [otherLanguage] if their names say which.
     * [fromAddons] are the title's copies kept from an add-on, for where to resume.
     */
    data class Plan(
        val start: Quality,
        val lower: List<Quality> = emptyList(),
        val skipped: String? = null,
        val otherLanguages: List<Quality> = emptyList(),
        val otherLanguage: String? = null,
        val fromAddons: List<MediaKey> = emptyList(),
    ) {
        /**
         * Where to resume [start] from: its own progress, or a copy kept from an add-on's when that's newer.
         * A copy kept from an add-on is never what plays unasked, so a film watched through an add-on resumes
         * where it stopped on the Provider's copy once there is one. A Provider's Versions keep their own, as
         * the one played last is what plays.
         */
        val resumeKeys: List<String> get() = (listOf(start.key) + fromAddons).map { it.stored }.distinct()

        /** Nothing of the title plays on this device, in any language: Play can only fail. */
        fun playsNothing(decoders: DecoderList) =
            otherLanguages.isEmpty() && lower.isEmpty() && !decoders.playsQualityRanked(qualityRankOf(start.label))
    }

    /**
     * One entry in the Quality pill: a Version, standing for every other that differs from it in nothing
     * a viewer would notice. [traits] leave out the device's own language, which a shelf only names when
     * the others are in it too. [playing] is the one that plays now.
     */
    data class Choice(val key: MediaKey, val traits: VersionTraits, val playable: Boolean, val playing: Boolean)

    /** The Plan for what was opened. Anything without Versions of this kind just plays. */
    suspend fun planFor(opened: MediaKey): Plan = versions.of(opened)?.let { plan(it) } ?: Plan(Quality(opened, ""))

    /**
     * The Quality pill's entries for what was opened, best Quality first: one per way its Versions
     * differ. One entry, or none, means there's nothing to choose and no pill.
     */
    suspend fun choicesFor(opened: MediaKey): List<Choice> =
        versions.of(opened)?.let { choicesIn(it, plan(it)) }.orEmpty()

    /**
     * The Plan and the Quality pill's entries together, from one look at the title's Versions, for a page.
     * Only what's stored, so a page never waits on a provider for another Version's episodes (#769): opening
     * a show's page fetches them anyway, and the page asks again once it has.
     */
    suspend fun pageFor(opened: MediaKey): Pair<Plan, List<Choice>> {
        val title = versions.of(opened, fetch = false) ?: return Plan(Quality(opened, "")) to emptyList()
        val plan = plan(title)
        return plan to choicesIn(title, plan)
    }

    private fun choicesIn(title: TitleVersionLookup.Versions, plan: Plan): List<Choice> {
        val playing = plan.start.key
        val language = deviceLanguage()
        return title.all
            .sortedWith(
                compareBy<Candidate> { it.traits.fromAddons }
                    .thenBy { it.traits.cam }
                    .thenByDescending { it.traits.qualityRank }
                    .thenByDescending { it.traits.inLanguage(language) }
                    .thenByDescending { it.quality.key == playing },
            )
            .groupBy { it.traits.copy(language = it.traits.language.takeUnless { code -> code == language }) }
            .map { (traits, alike) ->
                val shown = alike.firstOrNull { it.quality.key == playing } ?: alike.first()
                Choice(
                    key = shown.quality.key,
                    traits = traits,
                    playable = alike.any { decoders.playsQualityRanked(it.traits.qualityRank) },
                    playing = alike.any { it.quality.key == playing },
                )
            }
    }

    /**
     * The viewer chose [version] in the Quality pill, or agreed to a Version in another language: it's
     * what plays for this Profile from now on, until it plays another. A title with no TMDB id has no
     * other Versions to choose between here, so nothing is kept.
     */
    suspend fun choose(version: MediaKey) {
        versions.chosenAs(version)?.let { (title, id) -> profileSettings.chooseVersion(title, id) }
    }

    private suspend fun plan(title: TitleVersionLookup.Versions): Plan = planOf(
        title,
        title.key?.let {
            profileSettings.chosenVersion(it)
        },
    ).copy(fromAddons = title.all.filter { it.traits.fromAddons }.map { it.quality.key })

    private fun planOf(
        title: TitleVersionLookup.Versions,
        choice: ProfileSettings.Choice?,
        preferred: Preferred? = preferredOf(decoders.playableOf(title), choice),
    ): Plan {
        val opened = title.opened
        val playable = decoders.playableOf(title)
        val language = deviceLanguage()
        // A copy kept from an add-on comes last: it plays only through the picker, so Play stands for a
        // Provider's copy whenever there is one (ADR 0011).
        val usual = playable.filter { it.traits.inLanguage(language) }.sortedWith(
            compareBy<Candidate> { it.traits.fromAddons }
                .thenBy { it.traits.cam }
                .thenByDescending { it.traits.qualityRank }
                // The same shelf next: a provider's shelves differ in more than their names say.
                .thenByDescending { it.shelf != null && it.shelf == opened.shelf }
                .thenByDescending { it === opened },
        )
        val first = preferred?.candidate
        val ordered = listOfNotNull(first) + usual.filter { it !== first }
        return when {
            ordered.isEmpty() && playable.isNotEmpty() -> {
                val others = playable.sortedByDescending { it.traits.qualityRank }
                Plan(
                    opened.quality,
                    otherLanguages = others.map {
                        it.quality
                    },
                    otherLanguage = others.first().traits.language,
                )
            }
            ordered.isEmpty() -> Plan(opened.quality)
            else -> Plan(
                start = ordered.first().quality,
                // Never stepped down to: it has no stream to step down to.
                lower = ordered.drop(1).filterNot { it.traits.fromAddons }.map { it.quality },
                skipped = opened.quality.label.takeUnless { opened in playable },
            )
        }
    }

    /**
     * What Play would start for each of [movies] and [episodes], for a hand mark to mark that Version and
     * leave it the one that plays (#725). Never waits on a Provider, as opening an episode to play it may.
     */
    internal suspend fun nextPlays(movies: List<MediaKey.Movie>, episodes: List<Episode> = emptyList()): NextPlays {
        val titles = buildMap {
            movies.forEach { key -> versions.of(key)?.let { put(key.stored, it) } }
            putAll(versions.ofEpisodes(episodes))
        }
        return NextPlays { positions ->
            val choices = titles.values.mapNotNull { it.key }.distinct()
                .associateWith { profileSettings.chosenVersion(it) }
            val lastPlayed = LastPlayed(positions)
            titles.mapValues { (_, title) -> nextPlay(title.given(lastPlayed), choices[title.key]) }
        }
    }

    private fun nextPlay(title: TitleVersionLookup.Versions, choice: ProfileSettings.Choice?): NextPlay {
        val preferred = preferredOf(decoders.playableOf(title), choice)
        val plan = planOf(title, choice, preferred)
        return NextPlay(
            start = (plan.otherLanguages.firstOrNull() ?: plan.start).key.stored,
            preferred = preferred?.let {
                NextPlay.Preferred(
                    key = it.candidate.quality.key.stored,
                    rows = it.candidate.rows,
                    atMillis = it.atMillis,
                    choice = title.key?.let { key ->
                        it.candidate.version?.let { version -> VersionChoice(key, version) }
                    },
                    chosen = it.atMillis == choice?.atMillis && it.candidate.version == choice.version,
                )
            },
        )
    }

    /** [choice]'s Version of its title stays the one that plays, as of [atMillis]. */
    internal suspend fun keepPlaying(choice: VersionChoice, atMillis: Long) =
        profileSettings.chooseVersion(choice.title, choice.version, atMillis)
}

/**
 * What this Profile last played or chose of the title, whichever was later, if it plays here. A copy
 * kept from an add-on counts only when chosen: played last, it's the Provider's copy that carries on.
 */
private fun preferredOf(playable: List<Candidate>, choice: ProfileSettings.Choice?): Preferred? {
    val lastPlayed = playable.filter { it.playedAt != null && !it.traits.fromAddons }
        .maxByOrNull { it.playedAt ?: 0 }
    val chosen = choice?.let { c -> playable.firstOrNull { it.version == c.version } }
    return when {
        chosen != null && choice.atMillis >= (lastPlayed?.playedAt ?: 0) -> Preferred(chosen, choice.atMillis)
        else -> lastPlayed?.let { Preferred(it, it.playedAt ?: 0) }
    }
}

private class Preferred(val candidate: Candidate, val atMillis: Long)

private fun DecoderList.playableOf(title: TitleVersionLookup.Versions) =
    title.all.filter { playsQualityRanked(it.traits.qualityRank) }

/** A title, by the key its Quality choice is kept under, and one of its Versions. */
internal data class VersionChoice(val title: String, val version: String)

/** What Play would start for some titles, by the stored key each was asked for with. */
internal fun interface NextPlays {
    /** Going by [positions], one Profile's by stored key, rather than those stored. */
    suspend fun given(positions: Map<String, PlaybackPosition>): Map<String, NextPlay>

    companion object {
        /** Each title plays as itself, for what has no [VodQualities], such as a test of the library alone. */
        val AS_OPENED = NextPlays { emptyMap() }
    }
}

/**
 * [start] is the Version Play would start, the one in another language it would ask about included.
 * [preferred] is the Version last played or chosen, when one of them is why.
 */
internal class NextPlay(val start: String, val preferred: Preferred?) {
    /**
     * [rows] are the keys whose positions make [key]'s Version the one last played, [atMillis] when it was
     * played or [chosen], and [choice] how choosing it is stored, for a title that can be chosen for.
     */
    class Preferred(
        val key: String,
        val rows: Set<String>,
        val atMillis: Long,
        val choice: VersionChoice?,
        val chosen: Boolean,
    )
}

/**
 * When a Version was last played: the newest position among its rows, if any was ever played. One only
 * marked by hand doesn't make it the Version that plays, or marking a film that plays only in another
 * language would have Play stop asking.
 */
private class LastPlayed(private val positions: Map<String, PlaybackPosition>) {
    // By the set itself: a show's episodes share each Version's, and a Version can have hundreds.
    private val known = IdentityHashMap<Set<String>, Long>()

    fun of(rows: Set<String>): Long? = known.getOrPut(rows) {
        val mine = rows.mapNotNull { positions[it] }
        if (mine.any { it.wasPlayed }) mine.maxOf { it.updatedAtMillis } else NEVER
    }.takeIf { it != NEVER }

    private val PlaybackPosition.wasPlayed get() = mark == null || positionMillis > 0 || durationMillis > 0

    private companion object {
        const val NEVER = Long.MIN_VALUE
    }
}

/** Finds the Versions of what was opened, with what [VodQualities] weighs them by. */
private class TitleVersionLookup(
    private val db: OpenTvDatabase,
    private val catalog: CatalogRepository,
    private val decoders: DecoderList,
    private val activeProfileId: StateFlow<Long>,
    private val versionIds: VersionIds,
) {
    /** [opened] among [all] a title's Versions; [key] names the title for a chosen Version, if it has an id. */
    class Versions(val opened: Candidate, val all: List<Candidate>, val key: String?) {
        fun given(lastPlayed: LastPlayed): Versions {
            val now = all.map { it.playedAt(lastPlayed.of(it.rows)) }
            return Versions(now[all.indexOf(opened)], now, key)
        }
    }

    /**
     * [fetch] lets a show's episode wait on the provider for another Version's episodes where it must; a
     * page passes false, as only what plays is worth that wait.
     */
    suspend fun of(opened: MediaKey, fetch: Boolean = true): Versions? = when (opened) {
        is MediaKey.Movie -> movie(opened)
        is MediaKey.Episode -> episode(opened, fetch)
        else -> null
    }

    /** The title [version] is a Version of, and how that Version is named in a choice. */
    suspend fun chosenAs(version: MediaKey): Pair<String, String>? {
        val found = when (version) {
            is MediaKey.Movie -> db.movies().byId(version.movieId)
                ?.let { Triple(knownTmdbId(it.tmdbId)?.let { id -> "movie:$id" }, it.sourceId, it.streamId) }
            is MediaKey.Episode -> db.episodes().byId(version.episodeId)
                ?.let { db.series().bySeriesId(it.sourceId, it.seriesId) }
                ?.let { Triple(knownTmdbId(it.tmdbId)?.let { id -> "series:$id" }, it.sourceId, it.seriesId) }
            else -> null
        }
        val title = found?.first ?: return null
        return versionId(found.second, found.third)?.let { title to it }
    }

    private suspend fun movie(opened: MediaKey.Movie): Versions? {
        val movie = db.movies().byId(opened.movieId) ?: return null
        val tmdbId = knownTmdbId(movie.tmdbId)
        val addons = db.sources().addonsSourceId()
        val rows = (listOf(movie) + db.versionsOf(movie, versionIds)).distinctBy { it.id }
        val profile = activeProfileId.value
        val positions = rows.mapNotNull { db.positions().get(profile, MediaKey.Movie(it.id).stored) }
        val lastPlayed = LastPlayed(positions.associateBy { it.mediaKey })
        val candidates = rows.map { row ->
            val key = MediaKey.Movie(row.id)
            val category = row.categoryId?.let { db.categories().nameOf(row.sourceId, it, StreamKind.MOVIE) }
            candidate(
                key = key,
                name = row.name,
                traits = versionTraits(row.name, category).copy(fromAddons = addons.keeps(row.sourceId)),
                version = versionId(row.sourceId, row.streamId),
                rows = VersionRows(setOf(key.stored), lastPlayed),
            )
        }
        return Versions(candidates.first(), candidates, tmdbId?.let { "movie:$it" })
    }

    private suspend fun episode(opened: MediaKey.Episode, fetch: Boolean): Versions? {
        val episode = db.episodes().byId(opened.episodeId)
        val series = episode?.let { db.series().bySeriesId(it.sourceId, it.seriesId) }
        if (episode == null || series == null) return null
        // Read once for every Version, rather than once each.
        val played = episodesPlayed()
        val addons = db.sources().addonsSourceId()
        val self = seriesVersion(series, played, addons).candidate(opened)
        return Versions(
            self,
            listOf(self) + copiesOf(episode, series, played, addons, fetch),
            knownTmdbId(series.tmdbId)?.let {
                "series:$it"
            },
        )
    }

    private suspend fun episodesPlayed() =
        LastPlayed(db.positions().ofKind(activeProfileId.value, EPISODE_PREFIX).associateBy { it.mediaKey })

    /**
     * Many episodes' Versions by stored key, each show's read once rather than once an episode, and only
     * what's stored: an episode never fetched for another Version isn't among them.
     */
    suspend fun ofEpisodes(episodes: List<Episode>): Map<String, Versions> = buildMap {
        if (episodes.isEmpty()) return@buildMap
        val played = episodesPlayed()
        val addons = db.sources().addonsSourceId()
        val read = HashMap<Long, SeriesVersion>()
        for ((ref, ofSeries) in episodes.groupBy { it.sourceId to it.seriesId }) {
            val series = db.series().bySeriesId(ref.first, ref.second) ?: continue
            val self = read.getOrPut(series.id) { seriesVersion(series, played, addons) }
            val copies = db.versionsOf(series, versionIds)
                .filter { it.id != series.id && decoders.playsName(it.name) }
                .map { read.getOrPut(it.id) { seriesVersion(it, played, addons) } }
            val title = knownTmdbId(series.tmdbId)?.let { "series:$it" }
            for (episode in ofSeries) {
                val opened = self.candidate(MediaKey.Episode(episode.id))
                val others = copies.mapNotNull { copy -> copy.sameAs(episode)?.let { copy.candidate(it) } }
                put(MediaKey.Episode(episode.id).stored, Versions(opened, listOf(opened) + others, title))
            }
        }
    }

    private suspend fun copiesOf(
        episode: Episode,
        series: Series,
        played: LastPlayed,
        addons: AddonsSourceId,
        mayFetch: Boolean,
    ): List<Candidate> {
        // A series' episodes are fetched when its page is opened, so another Version's may never have
        // been. Waiting on the provider is only worth it when this device won't try the one opened, and
        // only for what plays (the Plan, at Play): a page reads what's stored, as a blocking request can
        // outlast any limit put on it, and opening the page is already fetching them (#769).
        val fetch = mayFetch && !decoders.playsName(series.name)
        val copies = db.versionsOf(series, versionIds).filter { it.id != series.id }
        return copies.filter { decoders.playsName(it.name) }.mapNotNull { copy ->
            sameEpisodeIn(copy, episode, fetch)?.let {
                seriesVersion(copy, played, addons).candidate(MediaKey.Episode(it))
            }
        }
    }

    private suspend fun seriesVersion(series: Series, played: LastPlayed, addons: AddonsSourceId): SeriesVersion {
        val episodes = db.episodes().forSeries(series.sourceId, series.seriesId)
        val category = series.categoryId?.let { db.categories().nameOf(series.sourceId, it, StreamKind.SERIES) }
        val traits = versionTraits(series.name, category).copy(fromAddons = addons.keeps(series.sourceId))
        val rows = VersionRows(episodes.mapTo(HashSet()) { MediaKey.Episode(it.id).stored }, played)
        val version = versionId(series.sourceId, series.seriesId)
        return SeriesVersion(episodes) { key -> candidate(key, series.name, traits, version, rows) }
    }

    /** One Version of a show: its [episodes], and the [candidate] each of them plays as. */
    private class SeriesVersion(episodes: List<Episode>, val candidate: (MediaKey.Episode) -> Candidate) {
        private val byNumber = episodes.asReversed().associateBy({ it.season to it.episodeNumber }, { it.id })

        fun sameAs(episode: Episode): MediaKey.Episode? =
            byNumber[episode.season to episode.episodeNumber]?.let { MediaKey.Episode(it) }
    }

    /** [copy]'s episode numbered as [episode], if stored; first asking the provider for its episodes if [fetch]. */
    private suspend fun sameEpisodeIn(copy: Series, episode: Episode, fetch: Boolean): Long? {
        suspend fun stored() = db.episodes().forSeries(copy.sourceId, copy.seriesId)
            .firstOrNull { it.season == episode.season && it.episodeNumber == episode.episodeNumber }?.id

        val source = if (fetch && stored() == null) db.sources().byId(copy.sourceId) else null
        source?.let { withTimeoutOrNull(FETCH_LIMIT_MILLIS) { catalog.ensureEpisodes(it, copy.seriesId) } }
        return stored()
    }

    /** A Version by its source's name and the provider's id, as a Favourite is, so it syncs (ADR 0004). */
    private suspend fun versionId(sourceId: Long, providerId: String): String? =
        db.sources().byId(sourceId)?.name?.let { "$providerId|$it" }

    private companion object {
        const val FETCH_LIMIT_MILLIS = 10_000L
        const val EPISODE_PREFIX = "ep:"
    }
}

/**
 * One Version as the Plan weighs it: what plays it, what it is, and when this Profile last played it,
 * going by its [rows]' positions.
 */
private class Candidate(
    val quality: VodQualities.Quality,
    val traits: VersionTraits,
    val shelf: String?,
    val version: String?,
    val rows: Set<String>,
    val playedAt: Long?,
) {
    fun playedAt(millis: Long?) = Candidate(quality, traits, shelf, version, rows, millis)
}

/** The position [keys] that say when a Version was last played, going by [lastPlayed]. */
private class VersionRows(val keys: Set<String>, val lastPlayed: LastPlayed)

/** [traits] are what [versionTraits] reads from [name] and its category, and where the row came from. */
private fun candidate(
    key: MediaKey,
    name: String,
    traits: VersionTraits,
    version: String?,
    rows: VersionRows,
): Candidate {
    val shelf = SHELF.find(name)?.groupValues?.get(1)?.lowercase()
    val quality = VodQualities.Quality(key, traits.qualityLabel)
    return Candidate(quality, traits, shelf, version, rows.keys, rows.lastPlayed.of(rows.keys))
}

/** What's before the title in `4K-EN - Superbad` and `EN - Superbad`: the same shelf, EN. */
private val SHELF = Regex("""^\s*(?:[48]K-)?(.+?)\s+-\s""", RegexOption.IGNORE_CASE)

/** Whether a Version could play here, going by the Quality its name promises. */
private fun DecoderList.playsName(name: String) = playsQualityRanked(versionTraits(name, null).qualityRank)

/** The rank of a Quality's label, as [VersionTraits.qualityLabel] writes it. */
private fun qualityRankOf(label: String) = versionTraits(label, null).qualityRank
