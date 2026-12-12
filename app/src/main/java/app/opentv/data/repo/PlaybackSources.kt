/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.VisibleForTesting
import app.opentv.R
import app.opentv.core.ErrorWording
import app.opentv.core.ReportedSource
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.model.Channel
import app.opentv.data.model.Episode
import app.opentv.data.model.Recording
import app.opentv.data.model.RecordingStatus
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.shownName
import app.opentv.data.parser.displayTitle
import app.opentv.data.remote.StalkerApi
import app.opentv.data.remote.XtreamApi
import app.opentv.data.repo.Playable.Failure
import app.opentv.player.torrent.TorrentRequest
import app.opentv.player.torrent.isTorrentUri
import app.opentv.player.torrent.torrentRequestOf
import app.opentv.recording.RecordingStorage
import app.opentv.recording.SmbClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * What a player or the recorder is asked to play: one title, by its local id. [stored] is the form
 * kept in playback_positions, carried by sync and matched in SQL (`Daos.kt`), so it never changes;
 * this is the one place it is built and read.
 */
sealed interface MediaKey {
    val stored: String

    /** A live channel. Never resumed, so never stored; [stored] exists only to name it. */
    data class Live(val channelId: Long) : MediaKey {
        override val stored get() = "live:$channelId"
    }

    /** A film or an episode: what an add-on can be asked for streams of. */
    sealed interface Title : MediaKey

    data class Movie(val movieId: Long) : Title {
        override val stored get() = "$MOVIE:$movieId"
    }

    /**
     * A stream a Stremio add-on offered for [title], a film or an episode. Its [url] and the request
     * [headers] the add-on asks for aren't in the catalogue, so the key carries them; progress is kept on
     * the title, the same as playing it from the panel, so [stored] is the title's. [addonName] and
     * [bingeGroup] say which add-on sent it and the kind of stream it is, so the Next Episode can carry on
     * with that add-on's stream of the same kind (ADR 0011).
     */
    data class AddonStream(
        val title: Title,
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val addonName: String? = null,
        val bingeGroup: String? = null,
    ) : MediaKey {
        override val stored get() = title.stored
    }

    data class Episode(val episodeId: Long) : Title {
        override val stored get() = "$EPISODE:$episodeId"
    }

    /** A finished programme on [channelId], played back from the provider's archive. */
    data class Catchup(val channelId: Long, val startUtcMillis: Long) : MediaKey {
        override val stored get() = "$CATCHUP:$channelId:$startUtcMillis"
    }

    data class Recording(val recordingId: Long) : MediaKey {
        override val stored get() = "$RECORDING:$recordingId"
    }

    companion object {
        const val MOVIE = "movie"
        const val EPISODE = "ep"
        const val CATCHUP = "catchup"
        const val RECORDING = "rec"

        /** Told of every [parse], so a test can see how often a hot path reads keys. Null in the app. */
        @VisibleForTesting
        internal var onParse: (() -> Unit)? = null

        /** The key [stored] names, or null when it names none. */
        fun parse(stored: String): MediaKey? {
            onParse?.invoke()
            val kind = stored.substringBefore(':')
            val rest = stored.substringAfter(':', missingDelimiterValue = "")
            return when (kind) {
                MOVIE -> rest.toLongOrNull()?.let(::Movie)
                EPISODE -> rest.toLongOrNull()?.let(::Episode)
                RECORDING -> rest.toLongOrNull()?.let(::Recording)
                CATCHUP -> {
                    val channelId = rest.substringBefore(':').toLongOrNull() ?: return null
                    rest.substringAfter(':', missingDelimiterValue = "").toLongOrNull()?.let { Catchup(channelId, it) }
                }
                else -> null
            }
        }
    }
}

/** What [PlaybackSources] makes of a [MediaKey]: something to play, or why there isn't. */
sealed interface Playable {
    /**
     * [recordedOn] is where a finished recording is kept, so a failure to read it can say so; null for
     * anything else, a recording still being written included.
     */
    data class Ready(
        val key: MediaKey,
        val url: String,
        val userAgent: String,
        val title: String,
        val isLive: Boolean,
        val recordedOn: RecordedOn? = null,
        /**
         * The kind of Source it plays from, for a Slow Journey's or an Error Report's: Stremio for an
         * add-on's stream, and null for a recording, kept on the device or the viewer's NAS.
         */
        val source: ReportedSource? = null,
        /** Sent with every request for it besides [userAgent]: what an add-on asks its stream be fetched with. */
        val requestHeaders: Map<String, String> = emptyMap(),
        /**
         * The torrent [url] links to, for an add-on's torrent: the player starts the torrent engine on it
         * and reads [url] through the engine. Null for anything fetched as it is.
         */
        val torrent: TorrentRequest? = null,
    ) : Playable

    /**
     * [app.opentv.player.PlaybackErrors] says what went wrong and what to try. [title] is what
     * [key] is called, when it got far enough to know; empty otherwise. [cause] is the network
     * failure behind [Failure.UNREACHABLE], which decides its sentence; null for anything else.
     */
    data class Failed(val key: MediaKey, val failure: Failure, val title: String = "", val cause: Throwable? = null) :
        Playable

    enum class Failure {
        /** The Stalker portal answered create_link with nothing, or turned the MAC down. */
        LINK_REFUSED,

        /** The Stalker portal couldn't be reached, or stopped responding, when asked for a link (#468). */
        UNREACHABLE,

        /** Only Xtream panels have an archive; playlists and portals don't. */
        NO_CATCHUP,

        /** The title, or the channel it comes from, is no longer in the catalogue. */
        GONE,

        /** The provider's address isn't one, so no catch-up URL can be built from it. */
        BAD_ADDRESS,

        /** An add-on's torrent, with the Torrents switch off in Settings › Add-ons. */
        TORRENTS_OFF,
    }
}

/** Where a finished recording is kept. */
enum class RecordedOn { DEVICE, NAS, USB }

/**
 * The one place a title becomes something playable: its URL (minted now for a Stalker channel),
 * its source's user agent and its title.
 */
@Suppress("LongParameterList") // Its sources, the words for titles, and what tests set.
class PlaybackSources(
    private val db: OpenTvDatabase,
    private val xtreamApi: XtreamApi,
    private val stalkerApi: StalkerApi,
    private val lineup: ChannelLineup,
    /** Words the title line with the app's language. */
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The Torrents switch, `AppSettings.torrentsEnabled`: off, an add-on's torrent doesn't play. */
    private val torrentsOn: () -> Boolean = { false },
) {

    suspend fun forWatching(key: MediaKey): Playable = resolving(key) {
        when (key) {
            is MediaKey.Live -> live(key)
            is MediaKey.Movie -> movie(key)
            is MediaKey.AddonStream -> addonStream(key)
            is MediaKey.Episode -> episode(key)
            is MediaKey.Catchup -> catchup(key)
            is MediaKey.Recording -> recording(key)
        }
    }

    /**
     * Whether [key] is a recording still being written, which the player follows as it grows and
     * so has to be built for.
     */
    suspend fun isGrowing(key: MediaKey): Boolean =
        key is MediaKey.Recording && db.recordings().byId(key.recordingId)?.let { isGrowing(it, clock()) } == true

    /**
     * What the recorder pulls for [key]: its channel's stream, resolved anew each time it is asked, so
     * a Stalker link that has expired by a reconnect, or by a booking's start, is minted again.
     */
    suspend fun forRecording(key: MediaKey.Recording): Playable = resolving(key) {
        val recording = db.recordings().byId(key.recordingId).or(Failure.GONE)
        val channel = lineup.capturedFor(recording, db)
        if (channel == null) {
            lastKnown(key, recording)
        } else {
            live(MediaKey.Live(channel.id)).let {
                it.copy(key = key, url = recordUrlFor(it.url), title = recording.title)
            }
        }
    }

    /**
     * The link and user agent [recording] last captured with, for a channel the provider has since
     * dropped. A Stalker row only ever held the marker, so there is nothing to fall back on.
     */
    private suspend fun lastKnown(key: MediaKey.Recording, recording: Recording): Playable.Ready {
        if (db.sources().byId(recording.sourceId)?.kind == SourceKind.STALKER) throw Unplayable(Failure.GONE)
        return Playable.Ready(
            key,
            recordUrlFor(recording.streamUrl),
            recording.userAgent,
            recording.title,
            isLive = true,
        )
    }

    private suspend fun live(key: MediaKey.Live): Playable.Ready {
        val channel = db.channels().byId(key.channelId).or(Failure.GONE)
        val source = db.sources().byId(channel.sourceId)
        // The marker a Stalker channel stores is never playable, so a refused mint is a failure:
        // handing the marker on would show a player error that says nothing about the portal.
        val url = if (source?.kind == SourceKind.STALKER) {
            stalkerApi.mint(source, channel)
        } else {
            channel.streamUrl
        }
        return Playable.Ready(
            key,
            url,
            userAgentOf(source),
            channel.shownName,
            isLive = true,
            source = ReportedSource.of(source?.kind),
        )
    }

    private suspend fun movie(key: MediaKey.Movie): Playable.Ready {
        val movie = db.movies().byId(key.movieId).or(Failure.GONE)
        val source = db.sources().byId(movie.sourceId)
        return Playable.Ready(
            key,
            movie.streamUrl,
            userAgentOf(source),
            movie.displayTitle,
            isLive = false,
            source = ReportedSource.of(source?.kind),
        )
    }

    /**
     * An add-on's stream isn't the panel's, so the panel's user agent has no business on it: it goes
     * with the headers the add-on asked for, its own user agent among them when it names one. A torrent
     * is read through the torrent engine, and only while the Torrents switch is on: the key may have been
     * kept from before it was turned off, in a route the app comes back to.
     */
    private suspend fun addonStream(key: MediaKey.AddonStream): Playable.Ready {
        val title = when (val of = key.title) {
            is MediaKey.Movie -> db.movies().byId(of.movieId).or(Failure.GONE).displayTitle
            is MediaKey.Episode -> db.episodes().byId(of.episodeId).or(Failure.GONE).playerTitle(context)
        }
        if (isTorrentUri(key.url)) {
            if (!torrentsOn()) throw Unplayable(Failure.TORRENTS_OFF, title)
            return Playable.Ready(
                key,
                key.url,
                Source.DEFAULT_USER_AGENT,
                title,
                isLive = false,
                source = ReportedSource.STREMIO,
                torrent = torrentRequestOf(key.url).or(Failure.GONE),
            )
        }
        val agent = key.headers.entries.firstOrNull { it.key.equals(USER_AGENT, ignoreCase = true) }
        return Playable.Ready(
            key,
            key.url,
            agent?.value ?: Source.DEFAULT_USER_AGENT,
            title,
            isLive = false,
            source = ReportedSource.STREMIO,
            requestHeaders = key.headers - agent?.key.orEmpty(),
        )
    }

    private suspend fun episode(key: MediaKey.Episode): Playable.Ready {
        val episode = db.episodes().byId(key.episodeId).or(Failure.GONE)
        val source = db.sources().byId(episode.sourceId)
        return Playable.Ready(
            key,
            episode.streamUrl,
            userAgentOf(source),
            episode.playerTitle(context),
            isLive = false,
            source = ReportedSource.of(source?.kind),
        )
    }

    private suspend fun catchup(key: MediaKey.Catchup): Playable.Ready {
        val channel = db.channels().byId(key.channelId).or(Failure.GONE)
        val source = db.sources().byId(channel.sourceId).or(Failure.GONE)
        if (source.kind != SourceKind.XTREAM) throw Unplayable(Failure.NO_CATCHUP)
        // The archive wants the programme's length, which only the guide knows: the Channel's own
        // guide, the one the programme was picked from.
        val programme = (lineup.channelOf(channel.id) ?: LineupChannel(channel, listOf(channel)))
            .let { lineup.guideId(it) }
            ?.let { epgId -> db.programmes().startingAt(epgId, key.startUtcMillis) }
            .or(Failure.GONE)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(programme.durationMillis).toInt()
        // Unlike a stored stream URL, this one is built now, from an address the viewer may have
        // edited since the last sync.
        val url = try {
            xtreamApi.catchupUrl(source, channel.streamId, key.startUtcMillis, minutes)
        } catch (e: XtreamApi.XtreamException) {
            throw Unplayable(Failure.BAD_ADDRESS).apply { initCause(e) }
        }
        return Playable.Ready(
            key,
            url,
            userAgentOf(source),
            context.getString(R.string.player_title_catchup, channel.shownName, programme.title),
            isLive = false,
            source = ReportedSource.of(source.kind),
        )
    }

    private suspend fun recording(key: MediaKey.Recording): Playable.Ready {
        val recording = db.recordings().byId(key.recordingId).or(Failure.GONE)
        val path = recording.filePath
        // One still being written is followed through the tail-reading optvrec:// source, so it can be
        // watched as it records with no second connection to the provider.
        val (url, recordedOn) = when {
            isGrowing(recording, clock()) -> "optvrec://${recording.id}" to null
            SmbClient.isSmb(path) -> path to RecordedOn.NAS
            RecordingStorage.isContent(path) -> path to RecordedOn.USB
            else -> Uri.fromFile(File(path)).toString() to RecordedOn.DEVICE
        }
        return Playable.Ready(key, url, recording.userAgent, recording.title, isLive = false, recordedOn)
    }
}

/**
 * The channel [recording] pulls from. It keeps the channel the viewer picked, but a clash with
 * another booking can move the capture to the same Channel on another provider: the row's source
 * says which.
 */
private suspend fun ChannelLineup.capturedFor(recording: Recording, db: OpenTvDatabase): Channel? {
    val picked = db.channels().byId(recording.channelId)
    if (picked == null || picked.sourceId == recording.sourceId) return picked
    return channelOf(picked.id)?.let { recordable(it) }
        ?.filter { it.sourceId == recording.sourceId }
        ?.maxByOrNull { it.qualityRank }
        // That copy has gone since: the channel the viewer picked is still worth recording.
        ?: picked
}

/**
 * [channel]'s link, minted now. A portal that won't take the MAC throws rather than answering; to the
 * viewer that's the same refusal. One that couldn't be reached refused nothing, so it isn't worded as one.
 */
private suspend fun StalkerApi.mint(source: Source, channel: Channel): String {
    val link = try {
        createLink(source, channel.cmd.orEmpty())
    } catch (e: StalkerApi.StalkerException) {
        // The exception's kind only: an UnknownHostException's message is the portal's host.
        Log.w(TAG, "No link from the portal: ${ErrorWording.codeOf(e.cause ?: e)}")
        val network = e.cause?.takeIf(ErrorWording::isNetworkFailure)
        if (network != null) throw Unplayable(Failure.UNREACHABLE, channel.shownName, network)
        null
    }
    return link ?: throw Unplayable(Failure.LINK_REFUSED, channel.shownName)
}

/**
 * Being written now, or due to be: the auto-switch opens a booking the moment it's due, before
 * the recorder has marked it started, and the growing source waits for its file to appear. A
 * USB document can't be followed, so it plays only what is there when it opens.
 */
private fun isGrowing(recording: Recording, now: Long): Boolean {
    val path = recording.filePath
    if (RecordingStorage.isContent(path) || RecordingStorage.isUsbPlaceholder(path)) return false
    val due = recording.status == RecordingStatus.SCHEDULED &&
        recording.scheduledStartMillis <= now &&
        (recording.scheduledEndMillis == 0L || now < recording.scheduledEndMillis)
    return recording.status == RecordingStatus.RECORDING || due
}

/** Why a title can't be played, thrown from deep in a lookup and turned into [Playable.Failed]. */
private class Unplayable(val failure: Failure, val title: String = "", val reason: Throwable? = null) : Exception()

private fun <T : Any> T?.or(failure: Failure): T = this ?: throw Unplayable(failure)

private inline fun resolving(key: MediaKey, resolve: () -> Playable.Ready): Playable = try {
    resolve()
} catch (e: Unplayable) {
    Playable.Failed(key, e.failure, e.title, e.reason)
}

/**
 * Live Xtream URLs are stored as `.m3u8` (HLS) for playback, but the raw `.ts` MPEG-TS variant
 * is a single continuous body that captures to a directly-playable file with no segment
 * stitching. Other URL shapes are recorded verbatim.
 */
private fun recordUrlFor(streamUrl: String): String =
    if (streamUrl.endsWith(".m3u8")) streamUrl.removeSuffix(".m3u8") + ".ts" else streamUrl

private fun userAgentOf(source: Source?) = source?.userAgent ?: Source.DEFAULT_USER_AGENT

/** What the player calls an episode, wherever it was started from. */
fun Episode.playerTitle(context: Context): String = context.getString(
    R.string.player_title_episode,
    context.getString(R.string.common_season_episode, season, episodeNumber),
    shownTitle(context),
)

/** The episode's title, or "Episode" in the app's language when the provider gave it none. */
fun Episode.shownTitle(context: Context): String = title.ifBlank { context.getString(R.string.episode_untitled) }

private const val TAG = "PlaybackSources"
private const val USER_AGENT = "User-Agent"
