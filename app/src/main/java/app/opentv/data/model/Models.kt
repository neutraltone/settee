/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.opentv.core.ViewerError
import app.opentv.data.parser.ChannelNameNormalizer
import app.opentv.data.parser.SearchForm
import kotlinx.serialization.Serializable

/**
 * The domain models double as Room entities.
 *
 * A separate entity layer with mappers is the textbook answer, but for an app this size it
 * roughly doubles the code for no behavioural gain, and every extra layer is one more thing
 * a first-time contributor has to understand before they can fix a bug. If OpenTV ever grows
 * a second storage backend, split them then.
 */

/** How a source delivers its catalogue. */
enum class SourceKind {
    /** Xtream Codes / "player API" panel: username + password + host. */
    XTREAM,

    /** A plain M3U/M3U8 playlist URL, optionally with a separate XMLTV EPG URL. */
    M3U,

    /**
     * Stalker / Ministra portal (MAG-box middleware): identified by a MAC address rather than a
     * login, with a token handshake and per-play `create_link` stream resolution. Its channels
     * carry a [Channel.cmd] resolved to a real URL on demand at play time.
     */
    STALKER,

    /**
     * The built-in Add-ons source (ADR 0011): not a Provider but where titles found through add-ons are
     * kept once opened, so watch state, Favourites and sync treat them as any other. There's only ever
     * one, named [Source.ADDONS_NAME], with no address and no Catalogue Refresh, and it's never listed
     * with the Providers. An older build reads the kind as M3U, a playlist with no address.
     */
    ADDONS,
    ;

    /** Only an Xtream panel has a movies and shows API; the others bring live channels alone. */
    val carriesMoviesAndShows: Boolean get() = this == XTREAM
}

/** Live-stream container the panel is asked for. Xtream panels serve one or both. */
enum class LiveStreamFormat(val extension: String) {
    /** HLS — `.../<id>.m3u8`. ExoPlayer's HLS path. The historical default. */
    HLS("m3u8"),

    /** Raw MPEG-TS — `.../<id>.ts`. Some panels only serve this; more universally compatible. */
    MPEG_TS("ts"),
}

/**
 * A configured provider. Everything lives on-device; there is no OpenTV account
 * and no OpenTV server. See docs/ARCHITECTURE.md for why.
 */
// Indexed by name, not unique, so no insert or rename starts failing: Favourites and Live Preview join
// sources by name, and without it SQLite read the whole catalogue table instead (#819).
@Entity(tableName = "sources", indices = [Index(value = ["name"])])
data class Source(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: SourceKind,
    /** Base URL including scheme and port, e.g. `http://example.com:8080`. No trailing slash. */
    val url: String,
    val username: String? = null,
    val password: String? = null,
    /**
     * Stalker/Ministra MAC address, e.g. `00:1A:79:xx:xx:xx` — the portal's identity and credential
     * (it takes the place of username/password). Null for Xtream/M3U.
     */
    val macAddress: String? = null,
    /** Optional explicit XMLTV URL. For Xtream this is derived if left null. */
    val epgUrl: String? = null,
    /**
     * Some panels reject requests whose User-Agent they do not recognise, which is the
     * usual cause of a blanket 403 on every stream. Overridable per source.
     */
    val userAgent: String = DEFAULT_USER_AGENT,
    /**
     * Live-stream container to request from an Xtream panel. Defaults to HLS, which is what the
     * app has always used; a panel that only serves raw MPEG-TS needs this set to [LiveStreamFormat.MPEG_TS].
     * Ignored for M3U sources, whose channel URLs come straight from the playlist.
     */
    val liveFormat: LiveStreamFormat = LiveStreamFormat.HLS,
    val enabled: Boolean = true,
    val lastCatalogSyncMillis: Long = 0,
    /**
     * The time zone an Xtream panel said it runs in (`server_info.timezone`) when a catalogue sync
     * last signed in, as given: it may not be a real zone. Catch-up asks for a start time in it.
     * Null for other kinds, and for a panel that hasn't said.
     */
    val serverTimeZone: String? = null,
    /**
     * Why the latest Catalogue Refresh couldn't download this provider's channels, as
     * [ViewerError.stored]; null once one worked. Read it as [refreshFailure].
     */
    val lastRefreshFailure: String? = null,
) {
    companion object {
        const val DEFAULT_USER_AGENT: String = "OpenTV/0.1 (Android)"

        /**
         * The Add-ons source's name, the same on every device and in every language, since sync matches
         * titles by their source's name (ADR 0004). No Provider is given it.
         */
        const val ADDONS_NAME: String = "Add-ons"
    }
}

/** Why the latest Catalogue Refresh couldn't download this provider's channels; null once one worked. */
val Source.refreshFailure: ViewerError? get() = lastRefreshFailure?.let { ViewerError.fromStored(it) }

enum class StreamKind { LIVE, MOVIE, SERIES }

@Entity(
    tableName = "categories",
    primaryKeys = ["sourceId", "id", "kind"],
)
data class Category(val id: String, val sourceId: Long, val name: String, val kind: StreamKind, val sortIndex: Int = 0)

/**
 * What changes whenever programmes are stored or pruned, read in two index lookups rather than a walk
 * of the guide: every write gives a programme a new, higher [lastId] (ids are never reused), and a
 * prune removes the programmes that ended first, moving [firstEnd]. Null while the guide is empty.
 */
data class GuideFingerprint(val lastId: Long?, val firstEnd: Long?)

/** What [app.opentv.data.repo.nowOn] reads of a programme on now: no descriptions or artwork. */
data class OnNowRow(val epgChannelId: String, val startUtcMillis: Long, val title: String)

/**
 * What a cover in a category's grid is drawn from, read instead of whole rows so a category of
 * thousands opens quickly and stays light on a 1 GB Stick (#161). The year is for folding Qualities.
 */
data class CoverRow(val id: Long, val name: String, val posterUrl: String?, val year: Int?)

/**
 * What grouping a film or show into its title reads from each row, instead of whole rows, so the whole
 * catalogue fits on a 1 GB Stick (`TitleIndex`).
 */
data class VersionRow(
    val id: Long,
    val sourceId: Long,
    val name: String,
    val tmdbId: String?,
    val year: Int?,
    val categoryId: String?,
)

/** A category's name within its source, for what it says of a Version (`VersionTraits`). */
data class SourceCategoryName(val sourceId: Long, val id: String, val name: String)

@Entity(
    tableName = "channels",
    indices = [
        Index(value = ["sourceId", "streamId"], unique = true),
        // Category first: Live's category lists filter by category alone, and a filter by source alone
        // takes the (sourceId, streamId) index (#819).
        Index(value = ["categoryId", "sourceId"]),
        Index(value = ["nameKey"]),
    ],
)
// Serializable so a live list can be staged on disk, decoded, before the transaction that saves it.
@Serializable
data class Channel(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    /** Provider's own stream id (Xtream) or the tvg-id/url hash (M3U). Stable per source. */
    val streamId: String,
    /** The provider's name, verbatim: `UK| BBC ONE FHD`. Kept for search and debugging. */
    val name: String,
    /** Cleaned display name: `BBC One`. What the UI shows. */
    val displayName: String = name,
    /**
     * Normalised name and region: `uk:bbc1`, or `bbc1` when the name has no region. Only
     * [app.opentv.data.repo.ChannelLineup] reads it, to fold rows into one Channel; the EPG
     * matcher joins on its name part. See ChannelNameNormalizer.channelKey.
     */
    val groupKey: String = "",
    /**
     * [groupKey]'s name part, region dropped: `bbc1`. Stored and indexed so a Channel's rows in every
     * region are one indexed lookup; a suffix match on [groupKey] read every channel, once per
     * favourite (#582). Change [groupKey] with [withGroupKey], which sets both.
     */
    @ColumnInfo(defaultValue = "''") val nameKey: String = ChannelNameNormalizer.nameKeyOf(groupKey),
    /** Higher plays by default. 0 = the name said nothing about quality. */
    val qualityRank: Int = 0,
    /** `FHD`, `HD`, `RAW 60fps`… empty when unknown. */
    val qualityLabel: String = "",
    val categoryId: String?,
    val logoUrl: String?,
    /** Guide id supplied by the provider, when it bothers. Often blank. */
    val epgChannelId: String?,
    /** Guide id found by the name matcher. Recomputed after every guide sync. */
    val matchedEpgId: String? = null,
    /** Guide id chosen by the user by hand. Beats both of the above, survives resyncs. */
    val epgOverrideId: String? = null,
    /** Whether the provider offers catch-up/archive on this channel, and how many days back. */
    @ColumnInfo(defaultValue = "0") val tvArchive: Boolean = false,
    @ColumnInfo(defaultValue = "0") val tvArchiveDays: Int = 0,
    val number: Int?,
    /** Fully-resolved playback URL. For Stalker channels this is a placeholder; [cmd] is resolved
     *  to the real URL on demand at play time (see [SourceKind.STALKER]). */
    val streamUrl: String,
    /**
     * Stalker/Ministra play command (`ffmpeg http://…`, `auto …`, or a bare URL) that `create_link`
     * turns into a short-lived playable URL at tune time. Null for Xtream/M3U.
     */
    val cmd: String? = null,
    val hidden: Boolean = false,
    val sortIndex: Int = 0,
    /**
     * The user's manual rename, `null` until they set one. Beats [displayName] in the UI (see
     * [shownName]) and is carried across catalogue re-syncs, so a rename is not lost on refresh.
     */
    val customName: String? = null,
    /**
     * Stamp of the last catalogue sync that saw this channel.
     *
     * Used to prune channels the provider has dropped. The obvious alternative —
     * `DELETE ... WHERE streamId NOT IN (:allCurrentIds)` — breaks on real providers, because
     * SQLite caps bound variables (999 on older Android, 32766 on newer) and a large playlist
     * has 40,000 channels. A stamp comparison has no such limit.
     */
    val lastSeenMillis: Long = 0,
    /**
     * [name] and [displayName] as Search matches them ([SearchForm.ofChannel]). Written with them:
     * change either, or [customName], with [withSearchForms].
     */
    @ColumnInfo(defaultValue = "''") val searchName: String = SearchForm.ofChannel(name, displayName),
    /** [customName] as Search matches it, null without one. */
    val searchCustomName: String? = customName?.let(SearchForm::of),
) {
    /** This row with its search forms made from its names as they are now. */
    fun withSearchForms(): Channel =
        copy(searchName = SearchForm.ofChannel(name, displayName), searchCustomName = customName?.let(SearchForm::of))

    /** This row with [key] as its [groupKey], and [nameKey] to match. */
    fun withGroupKey(key: String): Channel = copy(groupKey = key, nameKey = ChannelNameNormalizer.nameKeyOf(key))

    /**
     * The guide ids worth trying for this channel, most trustworthy first. The UI walks
     * them in order and uses the first that actually has programmes — a provider-supplied
     * id pointing at a guide the provider never ships must not shadow a working match.
     */
    val epgCandidates: List<String>
        get() = listOfNotNull(epgOverrideId, epgChannelId, matchedEpgId)
}

/** The part of a [Channel] the guide matcher reads. */
data class ChannelMatchInput(
    val id: Long,
    /** What the matcher looks the guide up by: see [Channel.nameKey]. */
    val nameKey: String,
    val epgChannelId: String?,
    val matchedEpgId: String?,
    val epgOverrideId: String?,
) {
    /** The same ids as [Channel.epgCandidates]. */
    val epgCandidates: List<String>
        get() = listOfNotNull(epgOverrideId, epgChannelId, matchedEpgId)
}

/**
 * What a catalogue refresh carries across from a stored [Channel]. No names or URLs: loading whole rows
 * would hold a second copy of a large catalogue in memory while it merges.
 */
data class ChannelUserState(
    val streamId: String,
    val id: Long,
    val hidden: Boolean,
    val sortIndex: Int,
    val customName: String?,
    val epgOverrideId: String?,
    val matchedEpgId: String?,
)

/** What the viewer set on this row, as a refresh carries it across. */
val Channel.userState: ChannelUserState
    get() = ChannelUserState(streamId, id, hidden, sortIndex, customName, epgOverrideId, matchedEpgId)

/** A guide match to save on the [Channel] with this [id]. */
data class ChannelEpgMatch(val id: Long, val matchedEpgId: String?)

/** What the UI should show for a channel: the user's rename if set, else the cleaned display name. */
val Channel.shownName: String get() = customName?.takeIf { it.isNotBlank() } ?: displayName

/**
 * One guide feed: where XMLTV comes from.
 *
 * Three kinds share the table. Provider feeds are created automatically from each source's
 * panel. Built-in feeds are the curated free sources shipped with the app, off by default.
 * Custom feeds are URLs the user adds. All enabled feeds are downloaded and merged into a
 * single guide, and the matcher runs across the lot.
 */
@Entity(tableName = "epg_feeds")
data class EpgFeed(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Null for provider feeds — their URL is derived from the source's credentials. */
    val url: String? = null,
    /** Set when this feed belongs to a provider source. */
    val providerSourceId: Long? = null,
    /** Shipped with the app (as opposed to user-added). Used only for display. */
    val builtIn: Boolean = false,
    val enabled: Boolean = true,
    val lastSyncMillis: Long = 0,
    /** Human-readable outcome of the last sync attempt, shown in settings. */
    val lastResult: String = "",
)

/**
 * One `<channel>` element from a guide: the raw material for name matching.
 * (epgId, displayName) pairs, kept per feed so a removed feed takes its aliases with it.
 */
@Entity(
    tableName = "epg_channels",
    primaryKeys = ["feedId", "epgId"],
)
data class EpgChannelAlias(
    val feedId: Long,
    val epgId: String,
    val displayName: String,
    /** ChannelNameNormalizer.groupKeyOf(displayName), precomputed for the matcher. */
    val normalizedKey: String,
)

/**
 * An [EpgChannelAlias] as the matcher reads it: with whether its feed is the provider's own guide,
 * which decides whose id wins when two guides name the same channel.
 */
data class GuideAlias(val feedId: Long, val epgId: String, val displayName: String, val fromProvider: Boolean)

/**
 * One programme in the guide.
 *
 * Times are epoch millis in UTC. Rendering converts to the device zone at draw time;
 * we never store local time, which is the classic cause of a guide that is silently
 * an hour or two out.
 */
@Entity(
    tableName = "programmes",
    indices = [
        Index(value = ["feedId", "epgChannelId", "startUtcMillis"], unique = true),
        // End then start, so what's on now is answered from the index: the start is tested there
        // instead of looking up every programme still to end. It also serves what the end alone did.
        Index(value = ["endUtcMillis", "startUtcMillis"]),
        Index(value = ["epgChannelId"]),
    ],
)
data class Programme(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** The [EpgFeed] this came from. */
    val feedId: Long,
    override val epgChannelId: String,
    override val startUtcMillis: Long,
    override val endUtcMillis: Long,
    val title: String,
    val description: String? = null,
    val category: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val iconUrl: String? = null,
) : Airing {
    val durationMillis: Long get() = endUtcMillis - startUtcMillis

    fun progressAt(nowUtcMillis: Long): Float {
        if (durationMillis <= 0L) return 0f
        return ((nowUtcMillis - startUtcMillis).toFloat() / durationMillis).coerceIn(0f, 1f)
    }

    /** As the guide grid lists it, for opening its details from somewhere other than the grid. */
    fun listed() = GuideProgramme(epgChannelId, startUtcMillis, endUtcMillis, title, season, episode)
}

/** A programme's slot in the guide: its channel there and its times, whichever form it's held in. */
interface Airing {
    val epgChannelId: String
    val startUtcMillis: Long
    val endUtcMillis: Long

    fun isLiveAt(nowUtcMillis: Long): Boolean = nowUtcMillis in startUtcMillis until endUtcMillis
}

/** The airing on at [millis] in this list, or null if nothing is. */
fun <T : Airing> List<T>.liveAt(millis: Long): T? = firstOrNull { it.isLiveAt(millis) }

/**
 * The time one channel's programmes in a guide download run over, its earliest start to its latest
 * end, widened as they're read.
 */
class GuideSpan(fromUtcMillis: Long, untilUtcMillis: Long) {
    var fromUtcMillis = fromUtcMillis
        private set
    var untilUtcMillis = untilUtcMillis
        private set

    fun widen(startUtcMillis: Long, endUtcMillis: Long) {
        if (startUtcMillis < fromUtcMillis) fromUtcMillis = startUtcMillis
        if (endUtcMillis > untilUtcMillis) untilUtcMillis = endUtcMillis
    }
}

/**
 * A [Programme] as the guide grid holds it: only what a cell draws and a row is built from. The grid
 * keeps a whole day's programmes for every guide feed in memory, so the description, category and
 * icon stay in the database, read by guide channel and start when one programme is shown in full or
 * booked. Not by row id: a guide refresh replaces every row with a new one, so an id the grid held
 * would miss after each sync, while the same airing is still there in the same slot.
 */
data class GuideProgramme(
    override val epgChannelId: String,
    override val startUtcMillis: Long,
    override val endUtcMillis: Long,
    val title: String,
    val season: Int? = null,
    val episode: Int? = null,
) : Airing {
    /** The full row with only what the guide holds, for an airing the guide has since dropped. */
    fun withoutDetails() = Programme(
        feedId = NO_FEED,
        epgChannelId = epgChannelId,
        startUtcMillis = startUtcMillis,
        endUtcMillis = endUtcMillis,
        title = title,
        season = season,
        episode = episode,
    )

    private companion object {
        /** Never stored, so it names no feed. */
        const val NO_FEED = 0L
    }
}

@Entity(
    tableName = "movies",
    indices = [
        Index(value = ["sourceId", "streamId"], unique = true),
        Index(value = ["sourceId", "categoryId"]),
        // Home's Recently Added walks it backwards, rather than sorting the library on every write.
        Index(value = ["addedMillis"]),
        // Trending, More Like This and add-on titles look titles up by it: scanning the table instead held
        // Room's threads while a page opened by Back waited for one (#815). Not unique: Versions from
        // different sources share a TMDB id.
        Index(value = ["tmdbId"]),
    ],
)
data class Movie(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    val streamId: String,
    val name: String,
    val categoryId: String?,
    val posterUrl: String?,
    val rating: Double?,
    val year: Int?,
    val plot: String?,
    val durationSeconds: Int?,
    val containerExtension: String?,
    val streamUrl: String,
    val addedMillis: Long = 0,
    /**
     * Richer metadata for the Netflix-style detail/home surfaces, pulled from the provider's own
     * Xtream `get_vod_info`. All nullable and best-effort: a panel that omits them just yields a
     * plainer card. Populated opportunistically at sync time and back-filled on first detail open.
     */
    /** Wide 16:9 art for hero/detail headers (Xtream `backdrop_path`, first URL of the array). */
    val backdropUrl: String? = null,
    /** Billed cast, provider-formatted (usually comma-separated). */
    val cast: String? = null,
    /** Genre(s) as the provider labels them; often comma- or pipe-separated (see repo grouping). */
    val genre: String? = null,
    /** TMDB id, stored only — resolved/used by a later agent. Coerced to String (panels vary). */
    val tmdbId: String? = null,
    /**
     * Who directed it, comma-separated. From a provider, only the first name of its field, which lists
     * the whole directing crew (assistant directors and so on) after the director; from TMDB, every
     * director. Movies only.
     */
    val director: String? = null,
    /** Who wrote it, comma-separated. Only TMDB says; providers don't. */
    val writer: String? = null,
    /** The production companies, comma-separated. Only TMDB says. */
    val studio: String? = null,
    /**
     * The day it was released, as UTC epoch millis at midnight, when the provider's list or details
     * (or TMDB, on a detail open) happen to carry it. Nothing shows it since Home dropped its
     * Recently Released row, so nothing goes looking for it either. Null when only a year is known.
     */
    val releaseDate: Long? = null,
    /**
     * Whether the provider has been asked for this film's details (`get_vod_info`), in the background
     * or on opening it. What the background pass works through: not a missing genre, since a film
     * whose list carried one would never get its cast, and a person's page needs that.
     */
    @ColumnInfo(defaultValue = "0")
    val detailsLookedUp: Boolean = false,
    /**
     * When TMDB last answered about this film, a match or not, with the viewer's key (UTC epoch
     * millis); null if it never has. Six months on, the background pass asks again (`tmdbDue`). Once
     * it has answered, its directors, writers and studios are kept over the provider's, a refresh
     * included.
     */
    val tmdbAnsweredAt: Long? = null,
    /**
     * The TMDB ids of the films TMDB recommends for this one, comma-separated in its order, from the
     * same details request (see [recommendedTmdbIds]). Null until TMDB has answered, so More like this
     * falls back to genres; replaced each time TMDB answers again, with an empty list when it recommends
     * nothing now.
     */
    val tmdbRecommendations: String? = null,
    /**
     * Up to three of the film's Title Logos' TMDB paths, in the language in use and TMDB's order, from the
     * same details request (`joinTitleLogos`): empty when TMDB has none, null until TMDB has answered.
     * Cleared when the language in use changes (`TitleLogoLanguage`).
     */
    val titleLogos: String? = null,
    /**
     * Which of [titleLogos] the Hero draws, in the form that loaded (`TitleLogoChoice.Chosen`), chosen the
     * first time a Hero showed the film and kept on this device; `NO_TITLE_LOGO` when none is light, null
     * until a Hero has looked. Cleared with [titleLogos], and whenever TMDB answers with different ones.
     */
    val titleLogo: String? = null,
    /**
     * The catalogue refresh that last listed this film (UTC epoch millis, see `VodLists`). After a
     * complete list, the source's films with an older stamp are the ones the provider dropped, found
     * without binding every listed id, as for [Channel.lastSeenMillis].
     */
    @ColumnInfo(defaultValue = "0")
    val lastSeenMillis: Long = 0,
    /** [name] as Search matches it ([SearchForm]); `MovieDao.upsertAll` writes it from the name. */
    @ColumnInfo(defaultValue = "''") val searchName: String = SearchForm.of(name),
) {
    /** This row with its [searchName] made from its name as it is now. */
    fun withSearchName(): Movie = copy(searchName = SearchForm.of(name))
}

@Entity(
    tableName = "series",
    indices = [
        Index(value = ["sourceId", "seriesId"], unique = true),
        Index(value = ["sourceId", "categoryId"]),
        // See Movie's.
        Index(value = ["addedMillis"]),
        // See Movie's.
        Index(value = ["tmdbId"]),
    ],
)
data class Series(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    val seriesId: String,
    val name: String,
    val categoryId: String?,
    val posterUrl: String?,
    val rating: Double?,
    val year: Int?,
    val plot: String?,
    val addedMillis: Long = 0,
    /**
     * Richer metadata for the Netflix-style detail/home surfaces, from the provider's own Xtream
     * `get_series_info`. Nullable and best-effort. Series carry no `director` (episodes vary), so
     * that field is on [Movie] only. Populated at sync time and back-filled on first detail open.
     */
    /** Wide 16:9 art for hero/detail headers (Xtream `backdrop_path`, first URL of the array). */
    val backdropUrl: String? = null,
    /** Billed cast, provider-formatted (usually comma-separated). */
    val cast: String? = null,
    /** Genre(s) as the provider labels them; often comma- or pipe-separated (see repo grouping). */
    val genre: String? = null,
    /** TMDB id, stored only — resolved/used by a later agent. Coerced to String (panels vary). */
    val tmdbId: String? = null,
    /** When TMDB last answered about this series, as [Movie.tmdbAnsweredAt]. */
    val tmdbAnsweredAt: Long? = null,
    /** The shows TMDB recommends for this one, as [Movie.tmdbRecommendations]. */
    val tmdbRecommendations: String? = null,
    /** The series' candidate Title Logos, as [Movie.titleLogos]. */
    val titleLogos: String? = null,
    /** Which of [titleLogos] the Hero draws, as [Movie.titleLogo]. */
    val titleLogo: String? = null,
    /** The catalogue refresh that last listed this series, as [Movie.lastSeenMillis]. */
    @ColumnInfo(defaultValue = "0")
    val lastSeenMillis: Long = 0,
    /** [name] as Search matches it, as [Movie.searchName]. */
    @ColumnInfo(defaultValue = "''") val searchName: String = SearchForm.of(name),
) {
    /** This row with its [searchName] made from its name as it is now. */
    fun withSearchName(): Series = copy(searchName = SearchForm.of(name))
}

/** The TMDB ids TMDB recommends for this film, in its order; empty when it hasn't said. */
val Movie.recommendedTmdbIds: List<String> get() = splitRecommendations(tmdbRecommendations)

/** The TMDB ids TMDB recommends for this show, in its order; empty when it hasn't said. */
val Series.recommendedTmdbIds: List<String> get() = splitRecommendations(tmdbRecommendations)

/**
 * TMDB's recommended [ids] as a title stores them. Empty, not null, for none: null is "TMDB hasn't said",
 * which a catalogue refresh and a provider's details keep the stored list over.
 */
fun joinRecommendations(ids: List<String>): String = ids.joinToString(",")

private fun splitRecommendations(stored: String?): List<String> =
    stored?.split(',')?.mapNotNull { knownTmdbId(it) }.orEmpty()

/** A series by what identifies it across a catalogue refresh: its source and the provider's id. */
data class SeriesRef(val sourceId: Long, val seriesId: String)

val Series.ref: SeriesRef get() = SeriesRef(sourceId, seriesId)

@Entity(
    tableName = "episodes",
    indices = [
        Index(value = ["sourceId", "episodeId"], unique = true),
        Index(value = ["sourceId", "seriesId"]),
    ],
)
data class Episode(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    val seriesId: String,
    val episodeId: String,
    val season: Int,
    val episodeNumber: Int,
    val title: String,
    val plot: String?,
    val durationSeconds: Int?,
    val stillUrl: String?,
    val streamUrl: String,
    /**
     * When this device first stored the episode (UTC epoch millis). Episode lists carry no time the
     * provider added each one, so this is what tells a New Episode from one that was always there.
     */
    val firstSeenMillis: Long = 0,
)

/**
 * Resume position for a movie or episode, per profile. Live TV is never resumed.
 *
 * Keyed by (profileId, mediaKey) so two people's progress through the same film stay separate —
 * the whole point of profiles. Read and written only through ViewerLibrary, which decides what
 * counts as Watched. A [mark] set by hand outranks the position until the title is next played;
 * it is kept on the row rather than by deleting it so that it wins newest-first in sync too.
 */
@Entity(tableName = "playback_positions", primaryKeys = ["profileId", "mediaKey"])
data class PlaybackPosition(
    val profileId: Long,
    val mediaKey: String,
    val positionMillis: Long,
    val durationMillis: Long,
    val updatedAtMillis: Long,
    val mark: HandMark? = null,
)

/** A Profile marking a movie or episode Watched or Unwatched by hand, whatever it has played of it. */
enum class HandMark { WATCHED, UNWATCHED }

/**
 * A Profile taking a series out of Continue Watching. Kept, not deleted, once the series is back:
 * the card returns when one of its episodes is played or marked after [dismissedAtMillis], or the
 * provider adds one after the series' last episode then ([lastSeason], [lastEpisode]), which the
 * row answers without anything having to remember to delete it.
 */
@Entity(tableName = "series_dismissals", primaryKeys = ["profileId", "sourceId", "seriesId"])
data class SeriesDismissal(
    val profileId: Long,
    val sourceId: Long,
    val seriesId: String,
    val dismissedAtMillis: Long,
    val lastSeason: Int,
    val lastEpisode: Int,
)

/**
 * The live channel one Profile last settled on, on this device, and when: what Home's Live Preview
 * plays. A table of its own rather than a `live:` row among [PlaybackPosition]s, which have nowhere
 * to keep [name] and [logoUrl] for a channel that has since left the catalogue, and which sync sends
 * to other devices while this stays put (ADR 0003). Keyed like a Favourite, by [source] name and
 * the provider's [streamId], so a catalogue refresh can't point it at another channel.
 * [otherPlayedAtMillis] is when this device last played the Profile a movie, episode or recording
 * since: progress rows can't say, as a hand mark or progress synced from another device moves their
 * times too. Read and written only through ViewerLibrary.
 */
@Entity(tableName = "live_playback")
data class LivePlayback(
    @PrimaryKey val profileId: Long,
    val source: String,
    val streamId: String,
    val name: String,
    val logoUrl: String?,
    val playedAtMillis: Long,
    val otherPlayedAtMillis: Long? = null,
)

/**
 * A channel, movie or series one Profile has marked a Favourite (ADR 0001). Keyed by the
 * provider's own id ([itemId]: stream id for channels and movies, series id for series) within
 * the [source] it came from, by name, not by local row id or stream URL: a refresh can give a
 * title a new row, and Xtream stream URLs change with the live format and the account password.
 * Provider ids alone repeat across providers, and a source's name is what another device knows
 * it by when syncing. Read and written only through ViewerLibrary.
 *
 * An unstarred one stays as a row marked [removed], for as long as its Profile exists. Dropping the
 * row by age would let a dead device's NAS file bring the Favourite back (ADR 0005). Zero
 * [changedAtMillis] means no time is known, as from a bundle that had none.
 */
@Entity(tableName = "favourites", primaryKeys = ["profileId", "kind", "source", "itemId"])
data class Favourite(
    val profileId: Long,
    val kind: StreamKind,
    val source: String,
    val itemId: String,
    val changedAtMillis: Long = 0,
    val removed: Boolean = false,
)

/**
 * A search one Profile made and then opened a result from, kept on this device only: it says what
 * a viewer was after on this box, so sync leaves it behind. Read and written only through ViewerLibrary.
 */
@Entity(tableName = "recent_searches", primaryKeys = ["profileId", "text"])
data class RecentSearch(val profileId: Long, val text: String, val searchedAtMillis: Long)

/**
 * One setting a Profile has chosen (ADR 0002): a row per setting rather than a column per setting,
 * so moving another setting to a Profile needs no schema change. [value] is text, read by
 * ProfileSettings into its type; [updatedAtMillis] decides which device wins in sync. A setting
 * with no row follows the device's default. Read and written only through ProfileSettings.
 */
@Entity(tableName = "profile_settings", primaryKeys = ["profileId", "name"])
data class ProfileSetting(val profileId: Long, val name: String, val value: String, val updatedAtMillis: Long)

/**
 * A local viewing profile — just a name. No account, no password; it lives on this device.
 * [namedAtMillis] is when it deliberately took that name, so a rename of an older Profile with the
 * same name can tell this isn't the one it means. Zero for one that only arrived by sync.
 */
@Entity(tableName = "profiles")
data class Profile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAtMillis: Long = 0,
    val namedAtMillis: Long = 0,
)

/**
 * When a viewer last hid or showed a channel, so the newest change wins across devices. A table of
 * its own, by source name and the provider's id (ADR 0004), not columns on `channels`: a Catalogue
 * Refresh deletes a row the provider stopped listing, and with it the time, which would let an old
 * NAS file undo the change when the channel returned. A separator row the parser hid has no row
 * here, so it doesn't travel as a viewer's change.
 */
@Entity(tableName = "channel_hidden_changes", primaryKeys = ["source", "streamId"])
data class ChannelHiddenChange(val source: String, val streamId: String, val hidden: Boolean, val changedAtMillis: Long)

/**
 * What the viewer had set on a channel when a Catalogue Refresh deleted it for being missing from the
 * provider's list, kept by source name and the provider's id, as [ChannelHiddenChange] is, so the
 * channel comes back with them if a later refresh lists it again (#333). Not the deleted row kept and
 * marked gone: every channel query would then need to leave those out.
 */
@Entity(tableName = "channel_edits", primaryKeys = ["source", "streamId"])
data class ChannelEdits(
    val source: String,
    val streamId: String,
    val sortIndex: Int,
    val customName: String?,
    val epgOverrideId: String?,
    val matchedEpgId: String?,
)

/** Where a recording is in its lifecycle. */
enum class RecordingStatus {
    /** Booked from the guide, waiting for its start time. */
    SCHEDULED,

    /** Capturing right now. */
    RECORDING,

    /** Finished and playable. */
    COMPLETED,

    /** Stopped early or hit an error; the file may be partial or missing. */
    FAILED,
}

/**
 * One recording — scheduled, in progress, or finished.
 *
 * The channel name, logo and stream URL are snapshotted at record time so the library still
 * reads correctly even if the provider later drops or renames the channel. The captured file is
 * a raw MPEG-TS (`.ts`) written straight from the live stream; it plays back through the same
 * player as VOD, with full seeking once complete.
 */
@Entity(
    tableName = "recordings",
    indices = [Index(value = ["status"]), Index(value = ["channelId"])],
)
data class Recording(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** The channel row this came from (may since have been re-synced away). */
    val channelId: Long,
    val sourceId: Long,
    /** Channel name at record time — the library shows this, not a live lookup. */
    val channelName: String,
    val logoUrl: String? = null,
    /** Programme title when tied to a guide entry; otherwise the channel name. */
    val title: String,
    val description: String? = null,
    /**
     * Where the captured `.ts` lives: an absolute filesystem path (internal), an `smb://` locator
     * (NAS), or a `content://` document URI (USB via SAF). [RecordingStorage] reads it back.
     */
    val filePath: String,
    /** The stream URL being captured. Blank on a finished recording received from another device. */
    val streamUrl: String,
    /** User-Agent to capture with (some panels only serve a UA they recognise). */
    val userAgent: String = Source.DEFAULT_USER_AGENT,
    /** Planned window, for scheduled recordings (0 when started on the spot). */
    val scheduledStartMillis: Long = 0,
    val scheduledEndMillis: Long = 0,
    val startedAtMillis: Long = 0,
    val endedAtMillis: Long = 0,
    val status: RecordingStatus,
    val sizeBytes: Long = 0,
    /** Set when this recording was booked by a series-link rule (for de-dup). */
    val seriesRuleId: Long? = null,
    /** The viewing profile this recording is for (null = unassigned / everyone). */
    val profileId: Long? = null,
    /**
     * Why it stopped by itself, as [app.opentv.core.ViewerError.stored] wrote it: set on a FAILED one,
     * and on a COMPLETED one that was cut short (#473). A plain line of text on older rows.
     */
    val error: String? = null,
) {
    /** Best available length: actual if finished, else the planned window. */
    val durationMillis: Long
        get() = when {
            endedAtMillis > startedAtMillis -> endedAtMillis - startedAtMillis
            scheduledEndMillis > scheduledStartMillis -> scheduledEndMillis - scheduledStartMillis
            else -> 0
        }
}

/**
 * A series-link rule: record every future airing of a programme on a channel.
 *
 * Xtream/XMLTV rarely give a stable series id, so matching is by normalised title on a specific
 * channel. A periodic scan turns matching upcoming programmes into scheduled recordings.
 */
@Entity(tableName = "series_rules", indices = [Index(value = ["channelId"])])
data class SeriesRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /**
     * The id of the stream the rule was set on, one Quality of its Channel, while the provider lists
     * it. A refresh that leaves the stream out deletes it, and listing it again later gives it a new
     * id, so this is relinked then by [source] and [streamId], which are what the rule is really set on
     * (#333).
     */
    val channelId: Long,
    /** The name of the channel's source, with [streamId] the channel as the provider names it (ADR 0004). */
    @ColumnInfo(defaultValue = "''") val source: String,
    @ColumnInfo(defaultValue = "''") val streamId: String,
    val channelName: String,
    /** Normalised programme title to match upcoming airings against. */
    val titleKey: String,
    /** The title as shown to the user. */
    val title: String,
    val createdAtMillis: Long = 0,
    val enabled: Boolean = true,
)

/**
 * A one-off reminder for a future programme.
 *
 * At the programme's start time an exact alarm fires a notification; tapping it jumps to the
 * channel. With [autoTune] the fired notification is full-screen so a living-room box switches
 * over on its own. A reminder is identified for de-dup by (channelId, startUtcMillis) — the same
 * (channel, slot) can only be reminded once. Everything is snapshotted so the reminder still
 * reads correctly even if the guide later shifts.
 */
@Entity(
    tableName = "reminders",
    indices = [Index(value = ["startUtcMillis"]), Index(value = ["channelId"])],
)
data class Reminder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /**
     * The id of the stream reminded about while it's listed, relinked by [source] and [streamId] as
     * [SeriesRule.channelId] is.
     */
    val channelId: Long,
    @ColumnInfo(defaultValue = "''") val source: String,
    @ColumnInfo(defaultValue = "''") val streamId: String,
    val channelName: String,
    val logoUrl: String? = null,
    /** The programme title being reminded about. */
    val title: String,
    val startUtcMillis: Long,
    val endUtcMillis: Long,
    /** Switch to the channel automatically at start (full-screen notification), not just notify. */
    val autoTune: Boolean = false,
    val createdAtMillis: Long = 0,
    /** Set once the alarm has fired, so a boot re-arm skips it and the list can grey it out. */
    val fired: Boolean = false,
)
