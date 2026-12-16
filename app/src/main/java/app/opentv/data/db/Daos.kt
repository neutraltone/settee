/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import app.opentv.data.model.Category
import app.opentv.data.model.Channel
import app.opentv.data.model.ChannelEdits
import app.opentv.data.model.ChannelEpgMatch
import app.opentv.data.model.ChannelHiddenChange
import app.opentv.data.model.ChannelMatchInput
import app.opentv.data.model.ChannelUserState
import app.opentv.data.model.CoverRow
import app.opentv.data.model.CreditedTitle
import app.opentv.data.model.EpgChannelAlias
import app.opentv.data.model.EpgFeed
import app.opentv.data.model.Episode
import app.opentv.data.model.EpisodeTimings
import app.opentv.data.model.Favourite
import app.opentv.data.model.GuideAlias
import app.opentv.data.model.GuideFingerprint
import app.opentv.data.model.GuideProgramme
import app.opentv.data.model.GuideSpan
import app.opentv.data.model.HandMark
import app.opentv.data.model.LivePlayback
import app.opentv.data.model.LiveStreamFormat
import app.opentv.data.model.Movie
import app.opentv.data.model.MovieCredit
import app.opentv.data.model.OnNowRow
import app.opentv.data.model.PlaybackPosition
import app.opentv.data.model.Profile
import app.opentv.data.model.ProfileSetting
import app.opentv.data.model.Programme
import app.opentv.data.model.RecentSearch
import app.opentv.data.model.Recording
import app.opentv.data.model.RecordingStatus
import app.opentv.data.model.Reminder
import app.opentv.data.model.Series
import app.opentv.data.model.SeriesCredit
import app.opentv.data.model.SeriesDismissal
import app.opentv.data.model.SeriesRef
import app.opentv.data.model.SeriesRule
import app.opentv.data.model.Source
import app.opentv.data.model.SourceCategoryName
import app.opentv.data.model.SourceKind
import app.opentv.data.model.StreamKind
import app.opentv.data.model.VersionRow
import app.opentv.data.model.movieCredits
import app.opentv.data.model.seriesCredits
import app.opentv.data.model.userState
import app.opentv.data.parser.ChannelNameNormalizer
import app.opentv.data.parser.SearchForm
import app.opentv.sync.SyncHiddenChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.yield

/** Rows per upsert statement. Keeps a 40,000-channel playlist from building one huge query. */
private const val WRITE_CHUNK = 500

/** How many ended programmes the guide's prune deletes in each transaction (#844). Not a setting. */
private const val PRUNE_BATCH = 2_000

/** The films' table, named once for grouping's read and for watching that table change, by `TitleIndex`. */
const val MOVIES_TABLE = "movies"

/** The shows' table, as [MOVIES_TABLE]. */
const val SERIES_TABLE = "series"

@Dao
// A query per column a refresh writes on its own (sync time, zone, failure), so an edit saved meanwhile
// isn't put back: that's what grows the count, not the interface doing more than one thing.
@Suppress("TooManyFunctions")
interface SourceDao {
    // The Providers. The built-in Add-ons source is left out of these three: it has no address and no
    // Catalogue Refresh, and isn't listed with the Providers (ADR 0011). Sync's names read everySource.

    @Query("SELECT * FROM sources WHERE kind != 'ADDONS' ORDER BY id")
    fun observeAll(): Flow<List<Source>>

    @Query("SELECT * FROM sources WHERE enabled = 1 AND kind != 'ADDONS' ORDER BY id")
    suspend fun enabled(): List<Source>

    @Query("SELECT * FROM sources WHERE kind != 'ADDONS' ORDER BY id")
    suspend fun all(): List<Source>

    /** The Providers and the Add-ons source, if there is one: everything titles can be kept under. */
    @Query("SELECT * FROM sources ORDER BY id")
    suspend fun everySource(): List<Source>

    /** The built-in Add-ons source, or null before a title from an add-on is first kept. */
    @Query("SELECT * FROM sources WHERE kind = 'ADDONS' ORDER BY id LIMIT 1")
    suspend fun addons(): Source?

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun byId(id: Long): Source?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(source: Source): Long

    @Update
    suspend fun update(source: Source)

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE sources SET lastCatalogSyncMillis = :millis WHERE id = :id")
    suspend fun markCatalogSynced(id: Long, millis: Long)

    /** When any provider's channels were last saved, 0 if never. */
    @Query("SELECT IFNULL(MAX(lastCatalogSyncMillis), 0) FROM sources")
    suspend fun latestCatalogSync(): Long

    /**
     * Saves what the viewer edited. The panel's time zone is the panel's to give when a refresh signs
     * in, never the edit screen's: a draft read before a refresh heard it would put back an older one,
     * or none. So the stored one stays, read in the same transaction so a refresh can't land between,
     * unless the edit moved the provider to another address or kind, whose zone isn't known yet.
     */
    @Transaction
    suspend fun updateEdit(source: Source) {
        val stored = byId(source.id)
        val samePanel = stored != null && stored.url == source.url && stored.kind == source.kind
        update(source.copy(serverTimeZone = stored?.serverTimeZone?.takeIf { samePanel }))
        if (stored != null && stored.name != source.name) carryName(stored.name, source.name)
    }

    /** Renames a source as a rename from another device does, taking what's kept by its name along. */
    @Transaction
    suspend fun rename(id: Long, name: String) {
        val stored = byId(id) ?: return
        setName(id, name)
        carryName(stored.name, name)
    }

    @Query("UPDATE sources SET name = :name WHERE id = :id")
    suspend fun setName(id: Long, name: String)

    /**
     * Moves the device's own rows kept by a source's name (ADR 0004) from [from] to [to], so a rename
     * keeps its hides, channel edits, Live Preview, series rules and reminders. Where a hide is
     * already kept under [to], as sync can leave one, the newer change stays. Favourites are
     * `Favourites.sourceRenamed`'s to move. Call in a transaction.
     */
    suspend fun carryName(from: String, to: String) {
        dropOlderHiddenChanges(from, to)
        moveHiddenChanges(from, to)
        moveChannelEdits(from, to)
        moveLivePlayback(from, to)
        moveSeriesRules(from, to)
        moveReminders(from, to)
    }

    @Query(
        """
        DELETE FROM channel_hidden_changes WHERE source = :from AND EXISTS (
            SELECT 1 FROM channel_hidden_changes kept WHERE kept.source = :to
                AND kept.streamId = channel_hidden_changes.streamId
                AND kept.changedAtMillis >= channel_hidden_changes.changedAtMillis
        )
        """,
    )
    suspend fun dropOlderHiddenChanges(from: String, to: String)

    @Query("UPDATE OR REPLACE channel_hidden_changes SET source = :to WHERE source = :from")
    suspend fun moveHiddenChanges(from: String, to: String)

    @Query("UPDATE OR REPLACE channel_edits SET source = :to WHERE source = :from")
    suspend fun moveChannelEdits(from: String, to: String)

    @Query("UPDATE live_playback SET source = :to WHERE source = :from")
    suspend fun moveLivePlayback(from: String, to: String)

    @Query("UPDATE series_rules SET source = :to WHERE source = :from")
    suspend fun moveSeriesRules(from: String, to: String)

    @Query("UPDATE reminders SET source = :to WHERE source = :from")
    suspend fun moveReminders(from: String, to: String)

    /** Only the failure, so a refresh doesn't put back what an edit changed meanwhile. */
    @Query("UPDATE sources SET lastRefreshFailure = :stored WHERE id = :id")
    suspend fun setRefreshFailure(id: Long, stored: String?)

    /** Only the zone, so a sync doesn't put back what an edit changed meanwhile. */
    @Query("UPDATE sources SET serverTimeZone = :zone WHERE id = :id")
    suspend fun setServerTimeZone(id: Long, zone: String?)
}

@Dao
interface ChannelDao {
    @Query(
        """
        SELECT * FROM channels
        WHERE hidden = 0
          AND (:sourceId IS NULL OR sourceId = :sourceId)
          AND (:categoryId IS NULL OR categoryId = :categoryId)
        ORDER BY sortIndex, displayName
        """,
    )
    fun observe(sourceId: Long?, categoryId: String?): Flow<List<Channel>>

    /**
     * Channels across a SET of provider categories. Needed because one logical category
     * ("General") is often shipped as several codec-split ones ("UK| GENERAL HD/RAW",
     * "UK| GENERAL hevc") — the UI merges them into a single rail entry. The list is a
     * handful of ids, nowhere near SQLite's bound-variable cap.
     */
    @Query(CHANNELS_IN_CATEGORIES)
    fun observeInCategories(categoryIds: List<String>): Flow<List<Channel>>

    /**
     * Channels across a set of categories INCLUDING hidden ones, optionally scoped to one source
     * — the channel manager's browse query.
     *
     * The guide's [observe]/[observeInCategories] filter `hidden = 0`; the manager can't, because
     * its whole job is finding a hidden channel and switching it back on. Still scoped to a
     * category set (never the whole table) so the list stays a size a remote can actually scroll.
     */
    @Query(CHANNELS_IN_CATEGORIES_INCLUDING_HIDDEN)
    fun observeInCategoriesIncludingHidden(sourceId: Long?, categoryIds: List<String>): Flow<List<Channel>>

    /**
     * One-shot (non-Flow) read of ONE category's channels INCLUDING hidden, optionally scoped to a
     * single source — the web channel manager's per-category fetch. That server handles one HTTP
     * request at a time on a socket thread and wants a plain list, not a subscription, so this is
     * the suspend `List` sibling of [observeInCategoriesIncludingHidden], narrowed to one category.
     */
    @Query(CHANNELS_IN_CATEGORY_INCLUDING_HIDDEN)
    suspend fun channelsInCategoryIncludingHidden(sourceId: Long?, categoryId: String): List<Channel>

    /**
     * Channel count per (source, category), hidden rows included — the web manager's category list
     * shows how many channels each holds. Grouped by (sourceId, categoryId) because a category id
     * is only unique within a source.
     */
    @Query(CHANNEL_COUNTS_BY_CATEGORY)
    suspend fun channelCountsByCategory(): List<CategoryChannelCount>

    @Query(
        """
        SELECT * FROM channels
        WHERE hidden = 0
          AND (searchName LIKE '%' || :pattern || '%' ESCAPE '\' OR searchCustomName LIKE '%' || :pattern || '%' ESCAPE '\')
        ORDER BY sortIndex, displayName
        LIMIT :limit
        """,
    )
    fun search(pattern: String, limit: Int = 200): Flow<List<Channel>>

    /** Like [search] but keeps hidden channels in — the channel manager needs them to unhide. */
    @Query(
        """
        SELECT * FROM channels
        WHERE (searchName LIKE '%' || :pattern || '%' ESCAPE '\' OR searchCustomName LIKE '%' || :pattern || '%' ESCAPE '\')
        ORDER BY hidden, sortIndex, displayName
        LIMIT :limit
        """,
    )
    fun searchIncludingHidden(pattern: String, limit: Int = 200): Flow<List<Channel>>

    @Query("SELECT * FROM channels WHERE id = :id")
    suspend fun byId(id: Long): Channel?

    /**
     * Every row called any of [nameKeys] in any region, hidden ones too. What
     * [app.opentv.data.repo.ChannelLineup] folds to find rows' Channels. [nameKeys] are bound
     * variables, so keep them under older Android's 999.
     */
    @Query(CHANNELS_NAMED)
    suspend fun sameName(nameKeys: List<String>): List<Channel>

    @Query(CHANNEL_COUNT_OF_SOURCE)
    suspend fun countForSource(sourceId: Long): Int

    /**
     * Whether any channel the guide can show is on disk (hidden rows excluded), again on every write to
     * channels. Lets the home screen tell "the guide is still building from channels on disk" apart
     * from "nothing loaded", so a failed or empty sync surfaces an error instead of spinning forever.
     */
    @Query(ANY_VISIBLE_CHANNEL)
    fun observeHasVisibleChannels(): Flow<Boolean>

    @Query("UPDATE channels SET hidden = :hidden WHERE id = :id")
    suspend fun setHidden(id: Long, hidden: Boolean)

    /** A viewer hid or showed a channel: its state and when, together. */
    @Transaction
    suspend fun changeHidden(id: Long, hidden: Boolean, changedAtMillis: Long) {
        setHidden(id, hidden)
        recordHiddenChange(id, hidden, changedAtMillis)
    }

    @Query(
        """
        INSERT OR REPLACE INTO channel_hidden_changes (source, streamId, hidden, changedAtMillis)
        SELECT sources.name, channels.streamId, :hidden, :changedAtMillis
        FROM channels JOIN sources ON sources.id = channels.sourceId WHERE channels.id = :id
        """,
    )
    suspend fun recordHiddenChange(id: Long, hidden: Boolean, changedAtMillis: Long)

    /** Renames channel [id], or clears its rename with null; Search finds the new name at once. */
    suspend fun setCustomName(id: Long, name: String?) = setCustomName(id, name, name?.let(SearchForm::of))

    @Query("UPDATE channels SET customName = :name, searchCustomName = :searchName WHERE id = :id")
    suspend fun setCustomName(id: Long, name: String?, searchName: String?)

    @Query("UPDATE channels SET sortIndex = :sortIndex WHERE id = :id")
    suspend fun setSortIndex(id: Long, sortIndex: Int)

    /** Moves one channel to [sortIndex] unless it's already there; the number of rows written. */
    @Query("UPDATE channels SET sortIndex = :sortIndex WHERE id = :id AND sortIndex != :sortIndex")
    suspend fun moveTo(id: Long, sortIndex: Int): Int

    /**
     * Gives each of [ids] its position as its sortIndex, in one transaction, writing only the rows
     * whose place changed: the web manager sends a category's whole order after every move, and
     * rewriting every row each time kept the database busy for nothing. An id with no row (the
     * page sends none, but ≤ 0 has always been allowed) matches nothing. Returns the rows written.
     */
    @Transaction
    suspend fun setOrder(ids: List<Long>): Int {
        var written = 0
        ids.forEachIndexed { index, id -> written += moveTo(id, index) }
        return written
    }

    /** Every channel for a source. The channels table is live-only, so these are its live channels. */
    @Query(CHANNELS_OF_SOURCE)
    suspend fun forSource(sourceId: Long): List<Channel>

    /** Rewrites one channel's resolved playback URL. */
    @Query("UPDATE channels SET streamUrl = :url WHERE id = :id")
    suspend fun updateStreamUrl(id: Long, url: String)

    /** Each of a source's channels by its provider id, without the rest of the row. */
    @Query("SELECT id, streamId FROM channels WHERE sourceId = :sourceId")
    suspend fun streamIdsFor(sourceId: Long): List<ChannelStreamId>

    @Query("UPDATE channels SET streamUrl = :url WHERE id = :id AND streamUrl != :url")
    suspend fun changeStreamUrl(id: Long, url: String)

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun sourceFor(id: Long): Source?

    // Only the one column: writing back a whole Source read earlier would undo an edit saved since.
    @Query("UPDATE sources SET liveFormat = :format WHERE id = :id")
    suspend fun setSourceLiveFormat(id: Long, format: LiveStreamFormat)

    /**
     * Switches an Xtream source to [format] and gives each of its channels the URL [urlFor] builds
     * for the switched source and the channel's stream id, all in one transaction. A format switch
     * changes every URL, and a commit per row took tens of seconds on a big provider; anything that
     * stopped it partway left the source saying one format while some channels played the other.
     * The source is read inside the transaction too, so the URLs carry its current login.
     */
    @Transaction
    suspend fun switchLiveFormat(
        sourceId: Long,
        format: LiveStreamFormat,
        urlFor: (source: Source, streamId: String) -> String,
    ) {
        val source = sourceFor(sourceId) ?: return
        if (source.kind != SourceKind.XTREAM || source.liveFormat == format) return
        setSourceLiveFormat(sourceId, format)
        val switched = source.copy(liveFormat = format)
        for (channel in streamIdsFor(sourceId)) changeStreamUrl(channel.id, urlFor(switched, channel.streamId))
    }

    // --- Sync: identify hidden channels by source name and stream id (ADR 0004) ---
    @Query(
        """
        SELECT source, streamId AS id, hidden, changedAtMillis FROM channel_hidden_changes
        """,
    )
    suspend fun hiddenForSync(): List<SyncHiddenChannel>

    @Query("SELECT * FROM channel_hidden_changes WHERE source = :source AND streamId = :streamId")
    suspend fun hiddenChange(source: String, streamId: String): ChannelHiddenChange?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHiddenChange(change: ChannelHiddenChange)

    @Query("SELECT hidden FROM channels WHERE sourceId = :sourceId AND streamId = :streamId")
    suspend fun isHidden(sourceId: Long, streamId: String): Boolean?

    @Query("UPDATE channels SET hidden = :hidden WHERE sourceId = :sourceId AND streamId = :streamId")
    suspend fun setHidden(sourceId: Long, streamId: String, hidden: Boolean)

    /**
     * Saves many guide matches in one transaction, so what observes `channels`, including the whole
     * lineup, re-reads it once rather than after every match or every batch. Each row is its own
     * small statement, so this has no bound-variable limit to split around.
     */
    @Update(entity = Channel::class)
    suspend fun setMatchedEpgIds(matches: List<ChannelEpgMatch>)

    @Query("UPDATE channels SET epgOverrideId = :epgId WHERE id = :id")
    suspend fun setEpgOverride(id: Long, epgId: String?)

    /** Every channel, hidden ones too, as it changes. */
    @Query("SELECT * FROM channels")
    fun observeEvery(): Flow<List<Channel>>

    /** Every row, whole, once. */
    @Query("SELECT * FROM channels")
    suspend fun everyRow(): List<Channel>

    /** The matcher's working set: no URLs or names, which a large catalogue would allocate on every launch. */
    @Query("SELECT id, nameKey, epgChannelId, matchedEpgId, epgOverrideId FROM channels")
    suspend fun matcherInputs(): List<ChannelMatchInput>

    /** Every channel's name as the provider wrote it, which is where a region prefix is. */
    @Query("SELECT name FROM channels")
    suspend fun providerNames(): List<String>

    /** Saves [channels], each with its search forms made from its names: a copied row can carry stale ones. */
    suspend fun upsertAll(channels: List<Channel>) = upsertRows(channels.map { it.withSearchForms() })

    /** Saves these rows as they are, search forms and all. Use [upsertAll], which makes them from the names. */
    @Upsert
    suspend fun upsertRows(channels: List<Channel>)

    /**
     * Writes what the normaliser makes of each row, and only that, for the re-normalise pass. Not the
     * whole row: the pass reads every row first and writes later, and a refresh or a synced hidden
     * channel in between would be undone, a deleted row put back. An update by id leaves a deleted
     * row deleted. Hiding a separator row is [setHidden]'s, as it only ever hides.
     */
    @Update(entity = Channel::class)
    suspend fun setCleaned(rows: List<ChannelCleaned>)

    /** Adds [channels], each with its search forms made from its names, as [upsertAll]. */
    suspend fun insertAll(channels: List<Channel>): List<Long> = insertRows(channels.map { it.withSearchForms() })

    /** Adds these rows as they are. Use [insertAll], which makes their search forms from the names. */
    @Insert
    suspend fun insertRows(channels: List<Channel>): List<Long>

    /** Saves stored [channels], each with its search forms made from its names, as [upsertAll]. */
    suspend fun updateAll(channels: List<Channel>) = updateRows(channels.map { it.withSearchForms() })

    /** Saves these stored rows as they are. Use [updateAll], which makes their search forms from the names. */
    @Update
    suspend fun updateRows(channels: List<Channel>)

    /**
     * Saves a refresh's merged rows by [updateOrInsert], not [upsertAll]. Stored are the rows the
     * merge matched to [stored], by stream id, read in this same transaction; not any row with an id,
     * since a new one may carry its own. A stored row the refresh left as it was is only stamped as
     * seen at [syncStamp]: rewriting every column through the table's four indexes, for every channel
     * of a refresh that changed a handful, was most of a refresh's database time (#751). At most 500
     * rows, so the one stamp stays under SQLite's 999 variables.
     */
    suspend fun saveMerged(merged: List<Channel>, stored: Map<String, Channel>, syncStamp: Long) {
        val (unchanged, changed) = partitionUnchanged(merged, stored, Channel::streamId) {
            copy(lastSeenMillis = it.lastSeenMillis)
        }
        if (unchanged.isNotEmpty()) stampSeen(unchanged.map { it.id }, syncStamp)
        updateOrInsert(
            changed,
            Channel::id,
            isStored = { it.streamId in stored },
            update = { updateAll(it) },
            insert = { insertAll(it) },
        )
    }

    /** Marks [ids] as seen by the refresh stamped [syncStamp]; keep it under SQLite's 999 variables. */
    @Query("UPDATE `channels` SET lastSeenMillis = :syncStamp WHERE id IN (:ids)")
    suspend fun stampSeen(ids: List<Long>, syncStamp: Long)

    /**
     * Deletes channels the provider no longer lists.
     *
     * Compares a sync stamp rather than using `streamId NOT IN (:allCurrentIds)`. The latter
     * is the obvious implementation and it breaks on exactly the providers where it matters:
     * SQLite caps bound variables (999 on older Android, 32766 on newer) and a large playlist
     * has 40,000 channels, so the query throws and the catalogue never converges.
     *
     * Note also the deliberate absence of any "delete everything then insert" method. Wiping
     * first means a sync that fails halfway leaves the user with an empty app — which is how
     * a player ends up telling people to reinstall to get their channels back.
     */
    @Query(DELETE_STALE_CHANNELS)
    suspend fun deleteStale(sourceId: Long, syncStamp: Long)

    /**
     * [deleteStale], keeping first what the viewer set on each channel it deletes as [ChannelEdits],
     * for when the provider lists it again. Called inside a refresh's transaction.
     */
    suspend fun deleteStaleKeepingEdits(sourceId: Long, syncStamp: Long) {
        forgetEditsOfStale(sourceId, syncStamp)
        keepEditsOfStale(sourceId, syncStamp)
        deleteStale(sourceId, syncStamp)
        relinkSeriesRules(sourceId)
        relinkReminders(sourceId)
    }

    /**
     * Points each of this source's series links at its channel's row, which is a new one when the
     * channel is back after a refresh left it out. One that's still missing keeps the row id it had
     * and books nothing until it's back. Both tables are small, so this binds no list of ids.
     */
    @Query(
        """
        UPDATE series_rules SET channelId = (
            SELECT c.id FROM channels c
            WHERE c.sourceId = :sourceId AND c.streamId = series_rules.streamId
        )
        WHERE source = (SELECT name FROM sources WHERE id = :sourceId)
        AND EXISTS (SELECT 1 FROM channels c WHERE c.sourceId = :sourceId AND c.streamId = series_rules.streamId)
        """,
    )
    suspend fun relinkSeriesRules(sourceId: Long)

    /**
     * [relinkSeriesRules] for reminders, so one still switches to its channel when it fires. The same
     * statement written out again: Room can't bind a table's name.
     */
    @Query(
        """
        UPDATE reminders SET channelId = (
            SELECT c.id FROM channels c
            WHERE c.sourceId = :sourceId AND c.streamId = reminders.streamId
        )
        WHERE source = (SELECT name FROM sources WHERE id = :sourceId)
        AND EXISTS (SELECT 1 FROM channels c WHERE c.sourceId = :sourceId AND c.streamId = reminders.streamId)
        """,
    )
    suspend fun relinkReminders(sourceId: Long)

    /**
     * Clears what was kept from an earlier time each stale channel went missing, so a name the viewer
     * has cleared since doesn't come back with it: [keepEditsOfStale] writes only channels with edits.
     */
    @Query(FORGET_EDITS_OF_STALE)
    suspend fun forgetEditsOfStale(sourceId: Long, syncStamp: Long)

    @Query(KEEP_EDITS_OF_STALE)
    suspend fun keepEditsOfStale(sourceId: Long, syncStamp: Long)

    /**
     * What was kept of each of one refresh batch's [streamIds] when a refresh last deleted it; keep it
     * under SQLite's 999 variables.
     */
    @Query(
        """
        SELECT * FROM channel_edits
        WHERE source = (SELECT name FROM sources WHERE id = :sourceId) AND streamId IN (:streamIds)
        """,
    )
    suspend fun editsFor(sourceId: Long, streamIds: List<String>): List<ChannelEdits>

    /**
     * Deletes the source's channels and what's kept of them by its name: series links, reminders and
     * [ChannelEdits]. Those find their channel by name, so left behind they'd come back to life on a
     * source added later under the same name. Run before the source's own row goes, which the name is
     * read from.
     */
    @Transaction
    suspend fun deleteForSource(sourceId: Long) {
        deleteEditsOfSource(sourceId)
        deleteSeriesRulesOfSource(sourceId)
        deleteRemindersOfSource(sourceId)
        deleteRowsOfSource(sourceId)
    }

    @Query("DELETE FROM channel_edits WHERE source = (SELECT name FROM sources WHERE id = :sourceId)")
    suspend fun deleteEditsOfSource(sourceId: Long)

    @Query("DELETE FROM series_rules WHERE source = (SELECT name FROM sources WHERE id = :sourceId)")
    suspend fun deleteSeriesRulesOfSource(sourceId: Long)

    @Query("DELETE FROM reminders WHERE source = (SELECT name FROM sources WHERE id = :sourceId)")
    suspend fun deleteRemindersOfSource(sourceId: Long)

    @Query(DELETE_CHANNELS_OF_SOURCE)
    suspend fun deleteRowsOfSource(sourceId: Long)

    /**
     * Preserves device state (hidden, manual order, custom names, EPG overrides) across a
     * catalogue refresh, for a list held whole, as Stalker and M3U have theirs. Saving the parsed
     * rows as they are would overwrite them with the defaults. A stream id listed twice is saved as
     * its last listing.
     */
    @Transaction
    suspend fun replaceCatalogue(sourceId: Long, incoming: List<Channel>, syncStamp: Long) {
        if (incoming.isEmpty()) return

        // Its last listing of each stream id over the whole list first, so no chunk meets a row an
        // earlier chunk of this refresh wrote. Chunked so a 40,000-channel playlist does not build one
        // enormous statement, nor hold every stored row beside the list.
        lastOfEach(incoming) { it.streamId }.chunked(WRITE_CHUNK).forEach { mergeChunk(sourceId, it, syncStamp) }
        deleteStaleKeepingEdits(sourceId, syncStamp)
    }

    /**
     * [replaceCatalogue] for a list too big to hold whole, as Xtream's is, returning how many
     * channels there were. Staged, already decoded, so the transaction holds SQLite's writer only for
     * the writes, not while a 60,000-channel reply is decoded and cleaned (#328). Each batch is merged
     * over the stored rows in turn, and stale channels go only once the last is saved: all in one
     * transaction, so a list with no channels deletes none.
     */
    suspend fun replaceCatalogue(sourceId: Long, syncStamp: Long, staged: StagedBatches<Channel>): Int {
        if (staged.count == 0) return 0
        inTransaction {
            staged.forEachBatch { batch ->
                // Looked up a chunk at a time rather than every stored row at once, which would cost
                // as much memory as the list. Chunked whatever the batch size, since both lookups
                // bind every stream id in it and SQLite allows 999 variables.
                // Its last listing of a stream id, as [replaceCatalogue] for a whole list: two new rows
                // of one id would otherwise both be inserted, and the second break the unique index.
                lastOfEach(batch) { it.streamId }.chunked(WRITE_CHUNK).forEach { mergeChunk(sourceId, it, syncStamp) }
            }
            deleteStaleKeepingEdits(sourceId, syncStamp)
        }
        return staged.count
    }

    /**
     * Merges [chunk], at most 500 channels with no stream id twice, over the stored rows they replace and
     * saves it ([saveMerged]). Called inside a refresh's transaction.
     */
    suspend fun mergeChunk(sourceId: Long, chunk: List<Channel>, syncStamp: Long) {
        val streamIds = chunk.map { it.streamId }
        // Whole rows, not only what the viewer set: [saveMerged] compares them to the merge's.
        val stored = byStreamIds(sourceId, streamIds).associateBy { it.streamId }
        val merged = mergedOver(
            chunk,
            stored.mapValues { it.value.userState },
            hiddenChangesFor(sourceId, streamIds).associateBy { it.streamId },
            editsFor(sourceId, streamIds).associateBy { it.streamId },
            syncStamp,
        )
        saveMerged(merged, stored, syncStamp)
    }

    /** Runs [block] as one transaction; see [replaceCatalogue]. */
    @Transaction
    suspend fun inTransaction(block: suspend () -> Unit) = block()

    /** The stored rows for one refresh batch of [streamIds]; keep it under SQLite's 999 variables. */
    @Query("SELECT * FROM channels WHERE sourceId = :sourceId AND streamId IN (:streamIds)")
    suspend fun byStreamIds(sourceId: Long, streamIds: List<String>): List<Channel>

    /**
     * The last hide or show a viewer made of each of one refresh batch's [streamIds], listed or not
     * right now; keep it under SQLite's 999 variables.
     */
    @Query(
        """
        SELECT * FROM channel_hidden_changes
        WHERE source = (SELECT name FROM sources WHERE id = :sourceId) AND streamId IN (:streamIds)
        """,
    )
    suspend fun hiddenChangesFor(sourceId: Long, streamIds: List<String>): List<ChannelHiddenChange>
}

/**
 * Saves [rows] with an UPDATE for each [isStored] and an INSERT for the rest, returning each row with
 * its id: an inserted row's from its INSERT. Not Room's `@Upsert`, which tries an INSERT first and
 * catches the unique-index failure: a catalogue refresh hands over nearly every row stored already,
 * and on a big catalogue that was a second or two of exceptions on a Fire TV Stick.
 */
private suspend fun <T> updateOrInsert(
    rows: List<T>,
    id: (T) -> Long,
    isStored: (T) -> Boolean,
    update: suspend (List<T>) -> Unit,
    insert: suspend (List<T>) -> List<Long>,
): List<Pair<Long, T>> {
    val (stored, fresh) = rows.partition(isStored)
    if (stored.isNotEmpty()) update(stored)
    val newIds = if (fresh.isEmpty()) emptyList() else insert(fresh)
    return stored.map { id(it) to it } + fresh.mapIndexed { i, row -> newIds[i] to row }
}

/**
 * [rows] keeping only the last of those that share a [key], in the order of the ones kept: a provider
 * that lists one id twice means the later one, and saving both as new rows would break the unique index.
 */
internal fun <T, K> lastOfEach(rows: List<T>, key: (T) -> K): List<T> = rows.asReversed().distinctBy(key).asReversed()

/**
 * A refresh's [merged] rows split in two: those [stored] (by [key]) holds as they are, bar when they
 * were last seen, which need only a stamp, and the rest, changed or new, which need saving whole.
 * [seenLike] is a stored row given the merged row's last-seen time, so that alone doesn't count.
 */
internal fun <T, K> partitionUnchanged(
    merged: List<T>,
    stored: Map<K, T>,
    key: (T) -> K,
    seenLike: T.(T) -> T,
): Pair<List<T>, List<T>> = merged.partition { row -> stored[key(row)]?.seenLike(row) == row }

/**
 * [incoming] over the rows they replace ([existing], by stream id), carrying what the viewer set
 * across a catalogue refresh, each stamped as seen at [syncStamp].
 */
private fun mergedOver(
    incoming: List<Channel>,
    existing: Map<String, ChannelUserState>,
    hiddenChanges: Map<String, ChannelHiddenChange>,
    edits: Map<String, ChannelEdits>,
    syncStamp: Long,
): List<Channel> = incoming.map { channel ->
    mergedOver(channel, existing, hiddenChanges, edits, syncStamp).withSearchForms()
}

// Search forms made after, from the names the merge settled on, so a row the refresh left as it was
// compares equal to the stored one and isn't rewritten (#751).
private fun mergedOver(
    channel: Channel,
    existing: Map<String, ChannelUserState>,
    hiddenChanges: Map<String, ChannelHiddenChange>,
    edits: Map<String, ChannelEdits>,
    syncStamp: Long,
): Channel {
    val previous = existing[channel.streamId]
    return if (previous == null) {
        // New, or back after a refresh that left it out and deleted its row: a new row id, with the
        // viewer's last hide or show and what they had set on it when it went ([deleteStaleKeepingEdits]).
        val kept = edits[channel.streamId]
        channel.copy(
            hidden = hiddenChanges[channel.streamId]?.hidden ?: channel.hidden,
            sortIndex = kept?.sortIndex ?: channel.sortIndex,
            customName = kept?.customName ?: channel.customName,
            epgOverrideId = kept?.epgOverrideId ?: channel.epgOverrideId,
            matchedEpgId = kept?.matchedEpgId ?: channel.matchedEpgId,
            lastSeenMillis = syncStamp,
        )
    } else {
        channel.copy(
            id = previous.id,
            // OR, not overwrite: the importer hides separator rows ('### UK ###')
            // at parse time, and that decision must stick even for rows that
            // predate the rule. User hides are preserved the same way.
            hidden = previous.hidden || channel.hidden,
            sortIndex = previous.sortIndex,
            // A user's rename must outlive the provider's fresh name on every refresh.
            customName = previous.customName,
            epgOverrideId = previous.epgOverrideId,
            matchedEpgId = previous.matchedEpgId,
            lastSeenMillis = syncStamp,
        )
    }
}

@Dao
interface CategoryDao {
    /** How many categories every provider lists, of every kind: a cheap sign the catalogue changed. */
    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Query("SELECT * FROM categories WHERE kind = :kind ORDER BY sortIndex, name")
    fun observe(kind: StreamKind): Flow<List<Category>>

    /** One-shot list of every category of a kind, ordered like [observe] — the web manager reads
     * the live categories once per request rather than subscribing to a Flow. */
    @Query("SELECT * FROM categories WHERE kind = :kind ORDER BY sortIndex, name")
    suspend fun allByKind(kind: StreamKind): List<Category>

    /** One category's name, for what a Version's category says of it (`VersionTraits`). */
    @Query("SELECT name FROM categories WHERE sourceId = :sourceId AND id = :id AND kind = :kind")
    suspend fun nameOf(sourceId: Long, id: String, kind: StreamKind): String?

    /** Every category of [kind] by name, for what each says of its Versions. */
    @Query("SELECT sourceId, id, name FROM categories WHERE kind = :kind")
    fun observeNames(kind: StreamKind): Flow<List<SourceCategoryName>>

    /**
     * One source's live category names, for the re-normalise pass. By source, not by the ids its
     * channels use: two providers can number their categories alike, and a list of every id a
     * playlist's group-titles produce goes past the Stick's 999 bound variables.
     */
    @Query("SELECT id, name FROM categories WHERE sourceId = :sourceId AND kind = 'LIVE'")
    suspend fun liveNamesOf(sourceId: Long): List<CategoryName>

    @Upsert
    suspend fun upsertAll(categories: List<Category>)

    @Query("DELETE FROM categories WHERE sourceId = :sourceId")
    suspend fun deleteForSource(sourceId: Long)

    /**
     * Drops [sourceId]'s live categories that no channel row is in, hidden rows included. A
     * subquery rather than a list of ids, which a playlist's group-titles could take past SQLite's
     * bound-variable limit.
     */
    @Query(DELETE_EMPTY_LIVE_CATEGORIES)
    suspend fun deleteEmptyLive(sourceId: Long)
}

/** Projection for [CategoryDao.liveNamesOf]. */
data class CategoryName(val id: String, val name: String)

/** A channel's row id and provider id: all a live format switch needs to rebuild its URL. */
data class ChannelStreamId(val id: Long, val streamId: String)

/** What the normaliser sets on a channel row: see [ChannelDao.setCleaned]. */
data class ChannelCleaned(
    val id: Long,
    val displayName: String,
    val groupKey: String,
    val qualityLabel: String,
    val qualityRank: Int,
    /** The row's [Channel.searchName] with the new [displayName]. */
    val searchName: String,
    /** [groupKey]'s name part, which the lineup looks Channels up by (see [Channel.nameKey]). */
    val nameKey: String = ChannelNameNormalizer.nameKeyOf(groupKey),
)

/** What More like this ranks a film or show by, without the rest of its row. */
data class TitlePick(
    val id: Long,
    val sourceId: Long,
    val genre: String?,
    val rating: Double?,
    val addedMillis: Long,
    val tmdbId: String?,
)

/**
 * How many rows a paged read of the catalogue returns at most: For you's and More like this's
 * [TitlePick]s, about 0.5 MB even with long genre strings, well inside one 2 MB cursor window, and
 * grouping into titles' [VersionRow]s, under 1 MB even with 100-character names. A big provider's Drama
 * is tens of thousands of films, which read in one go overflowed the window many times over on a
 * Fire TV Stick, and garbage collection followed.
 */
const val CATALOGUE_PAGE_SIZE = 4_000

/**
 * What More like this reads from one kind's table, which [MovieDao] and [SeriesDao] each answer from
 * their own: one interface rather than three function references per kind, as the queries match.
 */
interface LikeThisPicks {
    /** A page of the titles listing [genre], but [excludeId], after id [after]. */
    suspend fun picksSharingGenre(genre: String, excludeId: Long, after: Long, pageSize: Int): List<TitlePick>

    /** A page of [sourceId]'s titles in [categoryId] (all of them, with none), as [picksSharingGenre]. */
    suspend fun picksInCategory(
        sourceId: Long,
        categoryId: String?,
        excludeId: Long,
        after: Long,
        pageSize: Int,
    ): List<TitlePick>

    /** The titles with any of these TMDB ids. */
    suspend fun picksWithTmdbIds(tmdbIds: List<String>): List<TitlePick>
}

/**
 * What For you ranks a show by, without the rest of its row: [TitlePick]'s columns but the TMDB id,
 * and the provider's id, which a Profile's history names its shows by.
 */
data class SeriesPick(
    val id: Long,
    val sourceId: Long,
    val seriesId: String,
    val genre: String?,
    val rating: Double?,
    val addedMillis: Long,
)

/** Projection for [ChannelDao.channelCountsByCategory]. */
data class CategoryChannelCount(val sourceId: Long, val categoryId: String, val count: Int)

@Dao
interface EpgFeedDao {
    @Query("SELECT * FROM epg_feeds ORDER BY builtIn DESC, id")
    fun observeAll(): Flow<List<EpgFeed>>

    @Query("SELECT * FROM epg_feeds")
    suspend fun all(): List<EpgFeed>

    @Query("SELECT * FROM epg_feeds WHERE enabled = 1")
    suspend fun enabled(): List<EpgFeed>

    @Query("SELECT * FROM epg_feeds WHERE providerSourceId = :sourceId")
    suspend fun forProvider(sourceId: Long): EpgFeed?

    @Query("SELECT * FROM epg_feeds WHERE url = :url")
    suspend fun byUrl(url: String): EpgFeed?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(feed: EpgFeed): Long

    @Update
    suspend fun update(feed: EpgFeed)

    @Query("UPDATE epg_feeds SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE epg_feeds SET lastSyncMillis = :millis, lastResult = :result WHERE id = :id")
    suspend fun markSynced(id: Long, millis: Long, result: String)

    @Query("DELETE FROM epg_feeds WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface EpgChannelAliasDao {
    /** Every guide's aliases, switched off or not; matching reads [ofEnabledFeeds]. */
    @Query("SELECT * FROM epg_channels")
    suspend fun all(): List<EpgChannelAlias>

    /**
     * The aliases the matcher uses: switched-off guides keep theirs, so switching one back on
     * needs no download, but take no part.
     */
    @Query(
        "SELECT a.feedId, a.epgId, a.displayName, f.providerSourceId IS NOT NULL AS fromProvider " +
            "FROM epg_channels a JOIN epg_feeds f ON f.id = a.feedId WHERE f.enabled = 1",
    )
    suspend fun ofEnabledFeeds(): List<GuideAlias>

    /**
     * Guide channel ids that switched-on guides have programmes for: [ProgrammeDao.channelIdsWithProgrammes]
     * without the switched-off ones, so the matcher's count goes back to what it was when a guide is
     * switched off. The `feedId` lead of the programmes' unique index answers it.
     */
    @Query(
        "SELECT DISTINCT epgChannelId FROM programmes " +
            "WHERE feedId IN (SELECT id FROM epg_feeds WHERE enabled = 1)",
    )
    suspend fun populatedOfEnabledFeeds(): List<String>

    @Query("SELECT COUNT(*) FROM epg_channels")
    suspend fun count(): Int

    @Upsert
    suspend fun upsertAll(aliases: List<EpgChannelAlias>)

    @Query("DELETE FROM epg_channels WHERE feedId = :feedId")
    suspend fun deleteForFeed(feedId: Long)
}

@Dao
interface ProgrammeDao {
    /**
     * The guide grid: everything overlapping the visible window, without the details the grid
     * doesn't draw (see [GuideProgramme]).
     *
     * Filtered by time only, never by a list of channel ids. `epgChannelId IN (:ids)` is the
     * natural way to write this and it breaks on any provider large enough to matter — SQLite
     * caps bound variables at 999 on older Android, and a real catalogue has thousands of
     * channels. Callers group the result by channel in memory instead.
     */
    @Query(
        """
        SELECT epgChannelId, startUtcMillis, endUtcMillis, title, season, episode FROM programmes
        WHERE endUtcMillis > :fromUtcMillis
          AND startUtcMillis < :toUtcMillis
        ORDER BY epgChannelId, startUtcMillis
        """,
    )
    suspend fun guideWindow(fromUtcMillis: Long, toUtcMillis: Long): List<GuideProgramme>

    /**
     * Something each time the programmes table changes, and once at the start, reading no rows: what
     * [guideWindow]'s readers throttle, rather than a flow of the window itself (#328).
     */
    @Query("SELECT 1 FROM programmes LIMIT 0")
    fun changes(): Flow<List<Int>>

    /** What's on at [nowUtcMillis] of the programmes ending by [endsByUtcMillis]; see [ON_NOW_QUERY]. */
    @Query(ON_NOW_QUERY)
    suspend fun onNow(nowUtcMillis: Long, endsByUtcMillis: Long): List<OnNowRow>

    @Query(
        """
        SELECT * FROM programmes
        WHERE epgChannelId = :channelId AND endUtcMillis > :nowUtcMillis
        ORDER BY startUtcMillis LIMIT :limit
        """,
    )
    suspend fun upcoming(channelId: String, nowUtcMillis: Long, limit: Int): List<Programme>

    /**
     * The programme starting at [startUtcMillis] on [channelId]: for playing it back from the archive,
     * and for the details of one the guide grid lists. When two feeds both carry it, the one with a
     * description wins, so the synopsis doesn't depend on which feed SQLite happens to return first.
     */
    @Query(
        """
        SELECT * FROM programmes WHERE epgChannelId = :channelId AND startUtcMillis = :startUtcMillis
        ORDER BY description IS NULL LIMIT 1
        """,
    )
    suspend fun startingAt(channelId: String, startUtcMillis: Long): Programme?

    /** See [GuideFingerprint] and [GUIDE_FINGERPRINT_QUERY]. */
    @Query(GUIDE_FINGERPRINT_QUERY)
    suspend fun guideFingerprint(): GuideFingerprint

    /** Distinct guide channels that actually have programmes — the match report's baseline. */
    @Query("SELECT DISTINCT epgChannelId FROM programmes")
    suspend fun channelIdsWithProgrammes(): List<String>

    /**
     * Writes a feed's programmes, each replacing the stored one in its slot (same feed, channel and start).
     *
     * Not `@Upsert`: parsed rows come with `id = 0`, so Room's upsert hit the slot's unique index on
     * insert, fell back to `UPDATE … WHERE id = 0`, matched nothing, and kept the first download's
     * details, throwing an exception per stored row on the way. REPLACE lets SQLite resolve the
     * conflict on that index itself. `ON CONFLICT … DO UPDATE` would keep the row's id, but the oldest
     * devices' SQLite doesn't have it. A replaced row gets a new id, which is fine: nothing refers to
     * programme ids (reminders and recordings key on channel and start time).
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrReplace(programmes: List<Programme>)

    @Query("DELETE FROM programmes WHERE feedId = :feedId")
    suspend fun deleteForFeed(feedId: Long)
}

/**
 * What a guide refresh does to stored programmes besides writing the new ones: dropping what a feed's
 * download replaced (#352) and what has aged out (#844). Apart from [ProgrammeDao] so neither grows
 * past what one interface should hold.
 */
@Dao
interface GuideRefreshDao {
    /**
     * Housekeeping: drops everything that finished before [beforeUtcMillis], [PRUNE_BATCH] rows at a
     * time, each batch its own transaction, so other writers get in between (#844). One `DELETE` held
     * SQLite's write lock for a minute on the Fire TV Stick: a day's ended programmes are spread over
     * almost every page of the table, since guides are written channel by channel.
     */
    suspend fun deleteEndedBefore(beforeUtcMillis: Long) {
        while (deleteEndedBatch(beforeUtcMillis, PRUNE_BATCH) == PRUNE_BATCH) yield()
    }

    /**
     * Up to [limit] of the programmes that finished before [beforeUtcMillis], lowest ids first: in the
     * order they were written, so each batch rewrites pages near the last. Picked by end time instead,
     * every batch revisited the same scattered pages: 514 MB of WAL on a model guide, against 54 MB.
     */
    @Query(
        """
        DELETE FROM programmes WHERE id IN
          (SELECT id FROM programmes WHERE endUtcMillis < :beforeUtcMillis ORDER BY id LIMIT :limit)
        """,
    )
    suspend fun deleteEndedBatch(beforeUtcMillis: Long, limit: Int): Int

    /**
     * The highest programme id so far, 0 when there are none: a guide sync's watermark. Ids are
     * `AUTOINCREMENT`, so every row written after this has a higher one, each slot
     * [ProgrammeDao.insertOrReplace] replaced included.
     */
    @Query("SELECT IFNULL(MAX(id), 0) FROM programmes")
    suspend fun highestId(): Long

    /**
     * Drops what [feedId]'s earlier downloads stored, at or below [writtenUpToId], that overlaps the
     * span each channel in [spans] now covers: a programme whose start moved isn't in the slot its
     * replacement took, so nothing else would remove it (#352). One delete per channel rather than
     * `NOT IN (:everyNewId)`, which would pass SQLite's bound-variable limit on any real guide.
     */
    @Transaction
    suspend fun deleteSuperseded(feedId: Long, writtenUpToId: Long, spans: Map<String, GuideSpan>) {
        for ((channelId, span) in spans) {
            deleteSupersededOn(feedId, channelId, writtenUpToId, span.fromUtcMillis, span.untilUtcMillis)
        }
    }

    @Query(
        """
        DELETE FROM programmes
        WHERE feedId = :feedId AND epgChannelId = :channelId AND id <= :writtenUpToId
          AND startUtcMillis < :untilUtcMillis AND endUtcMillis > :fromUtcMillis
        """,
    )
    suspend fun deleteSupersededOn(
        feedId: Long,
        channelId: String,
        writtenUpToId: Long,
        fromUtcMillis: Long,
        untilUtcMillis: Long,
    )
}

@Dao
interface MovieDao : LikeThisPicks {
    @Query("SELECT COUNT(*) FROM movies WHERE sourceId = :sourceId")
    suspend fun countForSource(sourceId: Long): Int

    @Query(MOVIES_IN_CATEGORY)
    fun observe(categoryId: String?): Flow<List<Movie>>

    /**
     * A provider's category's covers for its grid: only what the cards show, in [observe]'s order.
     * By provider too, since another provider can use the same category id.
     */
    @Query(
        "SELECT id, name, posterUrl, year FROM movies WHERE sourceId = :sourceId AND categoryId = :categoryId " +
            "ORDER BY addedMillis DESC, name",
    )
    fun observeCovers(sourceId: Long, categoryId: String): Flow<List<CoverRow>>

    /** Films whose [Movie.searchName] holds [pattern], a [SearchForm.likePatternOf]. */
    @Query("SELECT * FROM movies WHERE searchName LIKE '%' || :pattern || '%' ESCAPE '\\' ORDER BY name LIMIT :limit")
    fun search(pattern: String, limit: Int = 200): Flow<List<Movie>>

    /** Whether any movie is stored, from any provider. */
    @Query("SELECT EXISTS(SELECT 1 FROM movies)")
    fun observeAny(): Flow<Boolean>

    /** Newest-first, for the "Recently Added" home row. Reactive so it fills in as VOD sync lands. */
    @Query(RECENT_MOVIES)
    fun observeRecentlyAdded(limit: Int): Flow<List<Movie>>

    /**
     * A page of every film, those with ids after [after], as just what For you ranks by: a big
     * provider's whole library, even this narrow, overflowed a cursor window on a Fire TV Stick many
     * times over. See [picksSharingGenre] for why by id.
     */
    @Query(MOVIE_PICKS_PAGE)
    suspend fun picksPage(after: Long, pageSize: Int): List<TitlePick>

    /** These films as just what For you ranks by: a Profile's history, at most 500 at a time. */
    @Query("SELECT id, sourceId, genre, rating, addedMillis, tmdbId FROM movies WHERE id IN (:ids)")
    suspend fun picksByIds(ids: List<Long>): List<TitlePick>

    /** See [RANKED_FINGERPRINT]. */
    @Query("$RANKED_FINGERPRINT FROM movies")
    suspend fun fingerprint(): String

    @Query("SELECT * FROM movies WHERE sourceId = :sourceId")
    suspend fun forSource(sourceId: Long): List<Movie>

    /**
     * The [limit] movies a source most recently added that the provider hasn't been asked about, or,
     * [withTmdb], that TMDB hasn't answered about since [tmdbStaleBefore], for [MovieGenres].
     */
    @Query(NEWEST_MOVIES_NOT_LOOKED_UP)
    suspend fun newestNotLookedUp(sourceId: Long, withTmdb: Boolean, tmdbStaleBefore: Long, limit: Int): List<Movie>

    /**
     * Fills whichever of a movie's details are still empty from what [MovieGenres] looked up, and marks
     * what it asked, so a film nobody has opened has its people for a person's page. Never overwrites,
     * since opening the movie may have found better ones meanwhile, except a blank genre (the provider
     * had none) with one found since, and the director, writers and studios, which TMDB's replace.
     * Every field `Movie.filledFrom` and `Movie.withTmdb` fill, since a film this fills counts as
     * enriched and answered, so neither opening it nor the next pass asks again (#349: the poster was
     * left out, so TMDB's was lost for six months). A stored TMDB id of 0 counts as none, as
     * `knownTmdbId` has it, so the id found for a title the panel calls 0 lands.
     */
    @Query(
        """
        UPDATE movies SET
            genre = COALESCE(NULLIF(genre, ''), NULLIF(:genre, ''), genre, :genre),
            `cast` = COALESCE(`cast`, :cast),
            director = COALESCE(:director, director),
            writer = COALESCE(:writer, writer),
            studio = COALESCE(:studio, studio),
            plot = COALESCE(plot, :plot),
            posterUrl = COALESCE(posterUrl, :posterUrl),
            backdropUrl = COALESCE(backdropUrl, :backdropUrl),
            tmdbId = CASE WHEN TRIM(COALESCE(tmdbId, '')) IN ('', '0') THEN COALESCE(:tmdbId, tmdbId) ELSE tmdbId END,
            rating = COALESCE(rating, :rating),
            year = COALESCE(year, :year),
            durationSeconds = COALESCE(durationSeconds, :durationSeconds),
            releaseDate = COALESCE(releaseDate, :releaseDate),
            detailsLookedUp = MAX(detailsLookedUp, :detailsLookedUp),
            tmdbAnsweredAt = COALESCE(MAX(tmdbAnsweredAt, :tmdbAnsweredAt), tmdbAnsweredAt, :tmdbAnsweredAt),
            tmdbRecommendations = COALESCE(:tmdbRecommendations, tmdbRecommendations),
            titleLogo = CASE WHEN :titleLogos IS NULL OR :titleLogos IS titleLogos THEN titleLogo END,
            titleLogos = COALESCE(:titleLogos, titleLogos)
        WHERE id = :id
        """,
    )
    @Suppress("LongParameterList") // One per column; Room binds no objects.
    suspend fun fillDetails(
        id: Long,
        genre: String?,
        cast: String?,
        director: String?,
        writer: String?,
        studio: String?,
        plot: String?,
        posterUrl: String?,
        backdropUrl: String?,
        tmdbId: String?,
        rating: Double?,
        year: Int?,
        durationSeconds: Int?,
        releaseDate: Long?,
        detailsLookedUp: Boolean,
        tmdbAnsweredAt: Long?,
        tmdbRecommendations: String?,
        titleLogos: String?,
    )

    /**
     * [fillDetails] for each of these in one go, so everything observing movies reloads once. Each is
     * a movie carrying what was looked up for it, which only lands where the stored row has nothing.
     */
    @Transaction
    suspend fun fillDetails(found: List<Movie>) {
        val before = credited(found.map { it.id })
        found.forEach {
            fillDetails(
                id = it.id,
                genre = it.genre,
                cast = it.cast,
                director = it.director,
                writer = it.writer,
                studio = it.studio,
                plot = it.plot,
                posterUrl = it.posterUrl,
                backdropUrl = it.backdropUrl,
                tmdbId = it.tmdbId,
                rating = it.rating,
                year = it.year,
                durationSeconds = it.durationSeconds,
                releaseDate = it.releaseDate,
                detailsLookedUp = it.detailsLookedUp,
                tmdbAnsweredAt = it.tmdbAnsweredAt,
                tmdbRecommendations = it.tmdbRecommendations,
                titleLogos = it.titleLogos,
            )
        }
        recreditChanged(before.associateBy { it.id }, credited(found.map { it.id }))
    }

    /**
     * Movies that act or direct credit the person filed under [nameKey] (see `personKey`), best-rated
     * first: a person's page. An index lookup on [MovieCredit.nameKey], whatever the catalogue's size.
     */
    @Query(MOVIES_WITH_PERSON)
    suspend fun moviesWithPerson(nameKey: String, limit: Int): List<Movie>

    @Query("SELECT * FROM movies WHERE id = :id")
    suspend fun byId(id: Long): Movie?

    /** Every copy of one film: providers list each Quality as its own row, in its own category. */
    @Query("SELECT * FROM movies WHERE tmdbId = :tmdbId ORDER BY id")
    suspend fun byTmdbId(tmdbId: String): List<Movie>

    /** A page of the films as grouping into titles reads them; see [MOVIE_VERSION_ROWS_PAGE]. */
    @Query(MOVIE_VERSION_ROWS_PAGE)
    suspend fun versionRows(after: Long, pageSize: Int): List<VersionRow>

    @Query("SELECT * FROM movies WHERE sourceId = :sourceId AND streamId = :streamId")
    suspend fun byProviderId(sourceId: Long, streamId: String): Movie?

    /** Runs [block] as one transaction, so a whole list's batches land, and reload screens, together. */
    @Transaction
    suspend fun inTransaction(block: suspend () -> Unit) = block()

    /** The stored rows for one sync batch (at most 500) of [streamIds]. */
    @Query("SELECT * FROM movies WHERE sourceId = :sourceId AND streamId IN (:streamIds)")
    suspend fun byProviderIds(sourceId: Long, streamIds: List<String>): List<Movie>

    /** Stamps films [ids] (one sync batch, at most 500) as listed by the refresh [stamp], changing nothing else. */
    @Query("UPDATE movies SET lastSeenMillis = :stamp WHERE id IN (:ids)")
    suspend fun stampSeen(ids: List<Long>, stamp: Long)

    /**
     * A page of the candidates for a film's More like this whose genre string contains [genre], those
     * with ids after [after], as just what the ranking reads: a big provider's Drama is tens of
     * thousands of films, which even this narrow overflow a cursor window on a Fire TV Stick. By id
     * rather than OFFSET, which would step over every earlier page again to find the next. A
     * substring match, so [CatalogRepository.moreLikeThis] checks the genre is whole.
     */
    @Query(
        """
        SELECT id, sourceId, genre, rating, addedMillis, tmdbId FROM movies
        WHERE id > :after AND id != :excludeId AND genre LIKE '%' || :genre || '%' ESCAPE '\'
        ORDER BY id LIMIT :pageSize
        """,
    )
    override suspend fun picksSharingGenre(genre: String, excludeId: Long, after: Long, pageSize: Int): List<TitlePick>

    /**
     * A page of More like this's candidates for a film with no genre: others from its provider and
     * category, by id as [picksSharingGenre]. With no category, that's the provider's every film.
     */
    @Query(
        """
        SELECT id, sourceId, genre, rating, addedMillis, tmdbId FROM movies
        WHERE id > :after AND sourceId = :sourceId AND id != :excludeId
            AND (:categoryId IS NULL OR categoryId = :categoryId)
        ORDER BY id LIMIT :pageSize
        """,
    )
    override suspend fun picksInCategory(
        sourceId: Long,
        categoryId: String?,
        excludeId: Long,
        after: Long,
        pageSize: Int,
    ): List<TitlePick>

    /**
     * The films with any of these TMDB ids: TMDB's recommendations for one film, a page of 20, so well
     * inside the bound-variable limit.
     */
    @Query(MOVIES_WITH_TMDB_IDS)
    override suspend fun picksWithTmdbIds(tmdbIds: List<String>): List<TitlePick>

    /** At most 500 films, such as For you's rows' winners, in no particular order. */
    @Query("SELECT * FROM movies WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<Movie>

    /** Adds these rows as they are, returning their new ids. Use [upsertAll], which keeps credits in step. */
    @Insert
    suspend fun insertRows(movies: List<Movie>): List<Long>

    /** Saves these stored rows as they are. Use [upsertAll], which keeps their credits in step. */
    @Update
    suspend fun updateRows(movies: List<Movie>)

    /**
     * Saves these movies, rewriting the [MovieCredit]s of those whose people changed. At
     * most a catalogue batch (500) at a time: their ids are bound in one query.
     *
     * Each stored row is updated and the rest inserted ([updateOrInsert]), one carrying an id that
     * isn't stored under it. A provider id listed twice is saved as its last listing.
     */
    @Transaction
    suspend fun upsertAll(movies: List<Movie>) {
        val rows = lastOfEach(movies) { it.sourceId to it.streamId }.map { it.withSearchName() }
        val before = credited(rows.map { it.id }.filter { it > 0 }).associateBy { it.id }
        val saved = updateOrInsert(
            rows,
            Movie::id,
            isStored = { it.id in before },
            update = { updateRows(it) },
            insert = { insertRows(it) },
        )
        recreditChanged(before, saved.map { (id, movie) -> movie.creditsUnder(id) })
    }

    /** Rewrites the credits of each of [after] whose people aren't what [before] had. */
    suspend fun recreditChanged(before: Map<Long, CreditedTitle>, after: List<CreditedTitle>) {
        for (now in after) {
            if (before[now.id] == now || (before[now.id] == null && now.isEmpty)) continue
            deleteCredits(now.id)
            insertCredits(movieCredits(now))
        }
    }

    @Query("SELECT id, `cast`, director, writer, studio FROM movies WHERE id IN (:ids)")
    suspend fun credited(ids: List<Long>): List<CreditedTitle>

    @Query("DELETE FROM movie_credits WHERE movieId = :movieId")
    suspend fun deleteCredits(movieId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCredits(credits: List<MovieCredit>)

    @Query("DELETE FROM movies WHERE sourceId = :sourceId")
    suspend fun deleteForSource(sourceId: Long)

    /** The newest refresh stamp on [sourceId]'s films, or null when it has none. */
    @Query("SELECT MAX(lastSeenMillis) FROM movies WHERE sourceId = :sourceId")
    suspend fun lastSeenOf(sourceId: Long): Long?

    /**
     * Saves what a look-up found for film [id] onto the row as it's stored now, [lookedUp] applied to
     * that, and returns the saved row; null, saving nothing, if the film has gone. The look-up's own
     * copy was read before its network calls, and a refresh in between may have renamed, restamped
     * or deleted the film: saving that copy would undo the refresh, or [upsertAll] bring it back.
     */
    @Transaction
    suspend fun saveLookedUp(id: Long, lookedUp: (Movie) -> Movie): Movie? =
        saveOnto(byId(id), lookedUp) { upsertAll(it) }

    /** Saves [choice] as the Title Logo film [id]'s Hero draws, unless its logos are no longer [logos]. */
    @Query("UPDATE movies SET titleLogo = :choice WHERE id = :id AND titleLogos = :logos")
    suspend fun saveTitleLogoChoice(id: Long, logos: String, choice: String)

    /**
     * The Title Logos stored for these films, and again whenever the table changes: at most the few hundred
     * titles chosen ahead (`TitleLogosAhead`), never the catalogue.
     */
    @Query("SELECT id, titleLogos, titleLogo FROM movies WHERE id IN (:ids)")
    fun observeTitleLogos(ids: List<Long>): Flow<List<TitleLogoRow>>

    /** Film [id]'s stored Title Logos. */
    @Query("SELECT id, titleLogos, titleLogo FROM movies WHERE id = :id")
    suspend fun titleLogosOf(id: Long): TitleLogoRow?

    /** See [FORGET_LOGOS_SET]. */
    @Query(FORGET_MOVIE_LOGOS)
    suspend fun forgetTitleLogos()
}

/**
 * What `RetiredTitles` reads and deletes when a provider stops listing films, series and episodes,
 * kept apart from the catalogue's own DAOs since only that one place may delete titles and move
 * resume points (#351).
 */
@Dao
interface RetiredTitlesDao {
    /**
     * [sourceId]'s films last listed before [stamp] that someone has a resume point on. Reads every
     * resume point, then finds each one's film by its primary key and keeps the stale ones of
     * [sourceId]. See [STALE_WATCHED_MOVIES] for why it's written to go that way round.
     */
    @Query(STALE_WATCHED_MOVIES)
    suspend fun staleWatchedMovies(sourceId: Long, stamp: Long): List<Movie>

    /** Deletes [sourceId]'s films last listed before [stamp]: the ones the provider dropped. */
    @Query("DELETE FROM movies WHERE sourceId = :sourceId AND lastSeenMillis < :stamp")
    suspend fun deleteStaleMovies(sourceId: Long, stamp: Long)

    /** Deletes [sourceId]'s series last listed before [stamp]: the ones the provider dropped. */
    @Query("DELETE FROM series WHERE sourceId = :sourceId AND lastSeenMillis < :stamp")
    suspend fun deleteStaleSeries(sourceId: Long, stamp: Long)

    /**
     * The episodes someone has a resume point on, of [sourceId]'s series last listed before [stamp].
     * Reads every resume point, then finds each one's episode by its primary key and that episode's
     * series by (source, series id), as [staleWatchedMovies] does.
     */
    @Query(WATCHED_EPISODES_OF_STALE_SERIES)
    suspend fun watchedEpisodesOfStaleSeries(sourceId: Long, stamp: Long): List<Episode>

    /** Deletes the episodes of [sourceId]'s series last listed before [stamp], before those series go. */
    @Query(
        """
        DELETE FROM episodes WHERE sourceId = :sourceId AND seriesId IN
            (SELECT seriesId FROM series WHERE sourceId = :sourceId AND lastSeenMillis < :stamp)
        """,
    )
    suspend fun deleteEpisodesOfStaleSeries(sourceId: Long, stamp: Long)

    /** Deletes these episodes (at most a batch of 500). */
    @Query("DELETE FROM episodes WHERE id IN (:ids)")
    suspend fun deleteEpisodes(ids: List<Long>)

    /** Every Profile's position on [key], for moving them off a title that's going. */
    @Query("SELECT * FROM playback_positions WHERE mediaKey = :key")
    suspend fun positionsOn(key: String): List<PlaybackPosition>

    /** Deletes every Profile's position on [key]. */
    @Query("DELETE FROM playback_positions WHERE mediaKey = :key")
    suspend fun deletePositionsOn(key: String)

    /** [sourceId]'s films as grouping into titles reads them, once. */
    @Query("SELECT id, sourceId, name, tmdbId, year, categoryId FROM movies WHERE sourceId = :sourceId")
    suspend fun movieVersionRows(sourceId: Long): List<VersionRow>

    /** [sourceId]'s series as grouping into titles reads them, once. */
    @Query("SELECT id, sourceId, name, tmdbId, year, categoryId FROM series WHERE sourceId = :sourceId")
    suspend fun seriesVersionRows(sourceId: Long): List<VersionRow>
}

/** [stored] with [lookedUp] applied, saved by [upsert] if that changed it; null, saving nothing, without [stored]. */
private suspend fun <T> saveOnto(stored: T?, lookedUp: (T) -> T, upsert: suspend (List<T>) -> Unit): T? {
    stored ?: return null
    val filled = lookedUp(stored)
    if (filled != stored) upsert(listOf(filled))
    return filled
}

/** Who [this] movie credits, saved under [id]. */
private fun Movie.creditsUnder(id: Long) = CreditedTitle(id, cast, director, writer, studio)

@Dao
interface SeriesDao : LikeThisPicks {
    @Query("SELECT COUNT(*) FROM series WHERE sourceId = :sourceId")
    suspend fun countForSource(sourceId: Long): Int

    @Query(SERIES_IN_CATEGORY)
    fun observe(categoryId: String?): Flow<List<Series>>

    /**
     * A provider's category's covers for its grid: only what the cards show, in [observe]'s order.
     * By provider too, since another provider can use the same category id.
     */
    @Query(
        "SELECT id, name, posterUrl, year FROM series WHERE sourceId = :sourceId AND categoryId = :categoryId " +
            "ORDER BY addedMillis DESC, name",
    )
    fun observeCovers(sourceId: Long, categoryId: String): Flow<List<CoverRow>>

    /** Series whose [Series.searchName] holds [pattern], a [SearchForm.likePatternOf]. */
    @Query("SELECT * FROM series WHERE searchName LIKE '%' || :pattern || '%' ESCAPE '\\' ORDER BY name LIMIT :limit")
    fun search(pattern: String, limit: Int = 200): Flow<List<Series>>

    /** Whether any show is stored, from any provider. */
    @Query("SELECT EXISTS(SELECT 1 FROM series)")
    fun observeAny(): Flow<Boolean>

    /** Newest-first, for the "Recently Added" home row. Reactive so it fills in as VOD sync lands. */
    @Query(RECENT_SERIES)
    fun observeRecentlyAdded(limit: Int): Flow<List<Series>>

    /** A page of every show, as just what For you ranks by; see [MovieDao.picksPage]. */
    @Query(SERIES_PICKS_PAGE)
    suspend fun picksPage(after: Long, pageSize: Int): List<SeriesPick>

    /** These shows as just what For you ranks by; see [MovieDao.picksByIds]. */
    @Query("SELECT id, sourceId, seriesId, genre, rating, addedMillis FROM series WHERE id IN (:ids)")
    suspend fun picksByIds(ids: List<Long>): List<SeriesPick>

    /** The ids of these shows of one source: a Profile's history, at most 500 at a time. */
    @Query("SELECT id FROM series WHERE sourceId = :sourceId AND seriesId IN (:seriesIds)")
    suspend fun idsByProviderIds(sourceId: Long, seriesIds: List<String>): List<Long>

    /** See [RANKED_FINGERPRINT]. */
    @Query("$RANKED_FINGERPRINT FROM series")
    suspend fun fingerprint(): String

    @Query("SELECT * FROM series WHERE sourceId = :sourceId")
    suspend fun forSource(sourceId: Long): List<Series>

    @Query("SELECT * FROM series WHERE sourceId = :sourceId AND seriesId = :seriesId")
    suspend fun bySeriesId(sourceId: Long, seriesId: String): Series?

    /** Every copy of one show: providers list each Quality as its own row, in its own category. */
    @Query("SELECT * FROM series WHERE tmdbId = :tmdbId ORDER BY id")
    suspend fun byTmdbId(tmdbId: String): List<Series>

    /** At most 500 shows, such as a title's Versions or For you's rows' winners, in no particular order. */
    @Query("SELECT * FROM series WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<Series>

    /** A page of a show's More like this candidates sharing [genre]; see [MovieDao.picksSharingGenre]. */
    @Query(
        """
        SELECT id, sourceId, genre, rating, addedMillis, tmdbId FROM series
        WHERE id > :after AND id != :excludeId AND genre LIKE '%' || :genre || '%' ESCAPE '\'
        ORDER BY id LIMIT :pageSize
        """,
    )
    override suspend fun picksSharingGenre(genre: String, excludeId: Long, after: Long, pageSize: Int): List<TitlePick>

    /** A page of More like this's candidates for a show with no genre; see [MovieDao.picksInCategory]. */
    @Query(
        """
        SELECT id, sourceId, genre, rating, addedMillis, tmdbId FROM series
        WHERE id > :after AND sourceId = :sourceId AND id != :excludeId
            AND (:categoryId IS NULL OR categoryId = :categoryId)
        ORDER BY id LIMIT :pageSize
        """,
    )
    override suspend fun picksInCategory(
        sourceId: Long,
        categoryId: String?,
        excludeId: Long,
        after: Long,
        pageSize: Int,
    ): List<TitlePick>

    /** The shows with any of these TMDB ids; see [MovieDao.picksWithTmdbIds]. */
    @Query(SERIES_WITH_TMDB_IDS)
    override suspend fun picksWithTmdbIds(tmdbIds: List<String>): List<TitlePick>

    /** A page of the shows as grouping into titles reads them; see [MOVIE_VERSION_ROWS_PAGE]. */
    @Query(SERIES_VERSION_ROWS_PAGE)
    suspend fun versionRows(after: Long, pageSize: Int): List<VersionRow>

    /**
     * Series whose cast credits the person filed under [nameKey], best-rated first. See
     * [MovieDao.moviesWithPerson].
     */
    @Query(SERIES_WITH_PERSON)
    suspend fun seriesWithPerson(nameKey: String, limit: Int): List<Series>

    @Query("SELECT * FROM series WHERE id = :id")
    suspend fun byId(id: Long): Series?

    @Query("SELECT * FROM series WHERE sourceId = :sourceId AND seriesId = :seriesId LIMIT 1")
    suspend fun byProviderId(sourceId: Long, seriesId: String): Series?

    /** Runs [block] as one transaction; see [MovieDao.inTransaction]. */
    @Transaction
    suspend fun inTransaction(block: suspend () -> Unit) = block()

    /** The stored rows for one sync batch (at most 500) of [seriesIds]. */
    @Query("SELECT * FROM series WHERE sourceId = :sourceId AND seriesId IN (:seriesIds)")
    suspend fun byProviderIds(sourceId: Long, seriesIds: List<String>): List<Series>

    /** Stamps series [ids] as [MovieDao.stampSeen] stamps films. */
    @Query("UPDATE series SET lastSeenMillis = :stamp WHERE id IN (:ids)")
    suspend fun stampSeen(ids: List<Long>, stamp: Long)

    /** Adds these rows as they are, returning their new ids. Use [upsertAll], which keeps credits in step. */
    @Insert
    suspend fun insertRows(items: List<Series>): List<Long>

    /** Saves these stored rows as they are. Use [upsertAll], which keeps their credits in step. */
    @Update
    suspend fun updateRows(items: List<Series>)

    /** Saves these series, rewriting the [SeriesCredit]s of those whose cast changed. See [MovieDao.upsertAll]. */
    @Transaction
    suspend fun upsertAll(items: List<Series>) {
        val rows = lastOfEach(items) { it.sourceId to it.seriesId }.map { it.withSearchName() }
        val before = credited(rows.map { it.id }.filter { it > 0 }).associateBy { it.id }
        val saved = updateOrInsert(
            rows,
            Series::id,
            isStored = { it.id in before },
            update = { updateRows(it) },
            insert = { insertRows(it) },
        )
        recreditChanged(before, saved.map { (id, series) -> CreditedTitle(id, series.cast) })
    }

    /** Rewrites the credits of each of [after] whose cast isn't what [before] had. */
    suspend fun recreditChanged(before: Map<Long, CreditedTitle>, after: List<CreditedTitle>) {
        for (now in after) {
            if (before[now.id]?.cast == now.cast) continue
            deleteCredits(now.id)
            insertCredits(seriesCredits(now.id, now.cast))
        }
    }

    /**
     * The [limit] series a source most recently added that TMDB hasn't answered about since
     * [staleBefore], for `SeriesTmdbPass`.
     */
    @Query(NEWEST_SERIES_TMDB_DUE)
    suspend fun newestTmdbDue(sourceId: Long, staleBefore: Long, limit: Int): List<Series>

    @Query("SELECT id, `cast`, NULL AS director, NULL AS writer, NULL AS studio FROM series WHERE id IN (:ids)")
    suspend fun credited(ids: List<Long>): List<CreditedTitle>

    @Query("DELETE FROM series_credits WHERE seriesId = :seriesId")
    suspend fun deleteCredits(seriesId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCredits(credits: List<SeriesCredit>)

    @Query("DELETE FROM series WHERE sourceId = :sourceId")
    suspend fun deleteForSource(sourceId: Long)

    /** The newest refresh stamp on [sourceId]'s series, or null when it has none. */
    @Query("SELECT MAX(lastSeenMillis) FROM series WHERE sourceId = :sourceId")
    suspend fun lastSeenOf(sourceId: Long): Long?

    /** Saves what a look-up found for series [id] onto the row as it's stored now, as [MovieDao.saveLookedUp]. */
    @Transaction
    suspend fun saveLookedUp(id: Long, lookedUp: (Series) -> Series): Series? =
        saveOnto(byId(id), lookedUp) { upsertAll(it) }

    /** As [MovieDao.saveTitleLogoChoice]. */
    @Query("UPDATE series SET titleLogo = :choice WHERE id = :id AND titleLogos = :logos")
    suspend fun saveTitleLogoChoice(id: Long, logos: String, choice: String)

    /** As [MovieDao.observeTitleLogos]. */
    @Query("SELECT id, titleLogos, titleLogo FROM series WHERE id IN (:ids)")
    fun observeTitleLogos(ids: List<Long>): Flow<List<TitleLogoRow>>

    /** As [MovieDao.titleLogosOf]. */
    @Query("SELECT id, titleLogos, titleLogo FROM series WHERE id = :id")
    suspend fun titleLogosOf(id: Long): TitleLogoRow?

    /** The local id of the show the provider lists as [seriesId]. */
    @Query("SELECT id FROM series WHERE sourceId = :sourceId AND seriesId = :seriesId LIMIT 1")
    suspend fun idOf(sourceId: Long, seriesId: String): Long?

    /** As [MovieDao.forgetTitleLogos]. */
    @Query(FORGET_SERIES_LOGOS)
    suspend fun forgetTitleLogos()
}

@Dao
interface EpisodeDao {
    @Query("SELECT * FROM episodes WHERE sourceId = :sourceId AND seriesId = :seriesId ORDER BY season, episodeNumber")
    fun observeForSeries(sourceId: Long, seriesId: String): Flow<List<Episode>>

    @Query("SELECT * FROM episodes WHERE id = :id")
    suspend fun byId(id: Long): Episode?

    /**
     * Every episode [profileId] has any progress on. A join rather than `IN (:ids)`: a long watch
     * history would run past SQLite's bound-variable limit. See [EPISODE_OF_POSITION] for the join.
     */
    @Query(PLAYED_EPISODES)
    fun observePlayed(profileId: Long): Flow<List<Episode>>

    /**
     * The series [profileId] has progress on an episode of, not counting episodes marked [except], by
     * a join for the same reason, the one with an episode played most recently first. Only the ids: a
     * home feed reads this each time a tab opens, and a long watch history's plots and stream URLs
     * would be felt on a Fire TV Stick.
     */
    @Query(STARTED_SERIES)
    suspend fun startedSeries(profileId: Long, except: HandMark): List<SeriesRef>

    /** Every episode of each series [profileId] has played any of, by a join for the same reason. */
    @Query(EPISODES_OF_PLAYED_SERIES)
    suspend fun ofPlayedSeries(profileId: Long): List<Episode>

    @Query("SELECT * FROM episodes WHERE sourceId = :sourceId AND seriesId = :seriesId")
    suspend fun forSeries(sourceId: Long, seriesId: String): List<Episode>

    /** A series' last episode in season then episode order. */
    @Query(
        """
        SELECT * FROM episodes WHERE sourceId = :sourceId AND seriesId = :seriesId
        ORDER BY season DESC, episodeNumber DESC LIMIT 1
        """,
    )
    suspend fun lastOfSeries(sourceId: Long, seriesId: String): Episode?

    @Query("SELECT * FROM episodes WHERE sourceId = :sourceId AND episodeId = :episodeId")
    suspend fun byProviderId(sourceId: Long, episodeId: String): Episode?

    @Upsert
    suspend fun upsertAll(episodes: List<Episode>)

    @Query("DELETE FROM episodes WHERE sourceId = :sourceId")
    suspend fun deleteForSource(sourceId: Long)
}

@Dao
// Each reader of a Profile's positions asks its own question (one title, a kind, any at all), which
// is what grows the count, not the interface doing more than one thing.
@Suppress("TooManyFunctions")
interface PlaybackPositionDao {
    @Query("SELECT * FROM playback_positions WHERE profileId = :profileId AND mediaKey = :key")
    suspend fun get(profileId: Long, key: String): PlaybackPosition?

    // No LIMIT: the caller drops Watched titles first, and a LIMIT applied before that lets a run of
    // newer Watched episodes push every In Progress title off the end.
    @Query("SELECT * FROM playback_positions WHERE profileId = :profileId ORDER BY updatedAtMillis DESC")
    fun observeNewestFirst(profileId: Long): Flow<List<PlaybackPosition>>

    @Query("SELECT * FROM playback_positions")
    suspend fun all(): List<PlaybackPosition>

    /**
     * Whether a profile has a film In Progress: no hand mark, and not past [watched] of the way
     * through, as Watched is worked out. The quick check for a film's Continue Watching card.
     */
    @Query(
        """
        SELECT EXISTS(
          SELECT 1 FROM playback_positions WHERE profileId = :profileId AND mediaKey LIKE 'movie:%'
            AND mark IS NULL AND NOT (durationMillis > 0 AND positionMillis > durationMillis * :watched)
        )
        """,
    )
    fun observeFilmInProgress(profileId: Long, watched: Double): Flow<Boolean>

    /**
     * Whether a profile has an episode not marked Unwatched: In Progress, or Watched with perhaps an
     * Up Next after it. The quick check for a show's Continue Watching card.
     */
    @Query(
        """
        SELECT EXISTS(
          SELECT 1 FROM playback_positions WHERE profileId = :profileId AND mediaKey LIKE 'ep:%'
            AND (mark IS NULL OR mark = 'WATCHED')
        )
        """,
    )
    fun observeEpisodeToContinue(profileId: Long): Flow<Boolean>

    /** One profile's positions of one kind ("ep:", "movie:") — a series page needs every episode's. */
    @Query("SELECT * FROM playback_positions WHERE profileId = :profileId AND mediaKey LIKE :prefix || '%'")
    fun observeKind(profileId: Long, prefix: String): Flow<List<PlaybackPosition>>

    /** The same as a one-off read, for a hand mark deciding what it would change. */
    @Query("SELECT * FROM playback_positions WHERE profileId = :profileId AND mediaKey LIKE :prefix || '%'")
    suspend fun ofKind(profileId: Long, prefix: String): List<PlaybackPosition>

    /** One profile's whole watch history — the input to genre-affinity recommendations. */
    @Query("SELECT * FROM playback_positions WHERE profileId = :profileId")
    suspend fun forProfile(profileId: Long): List<PlaybackPosition>

    @Upsert
    suspend fun upsert(position: PlaybackPosition)

    /** One write however long the list, so Continue Watching's queries re-run once for a bulk mark. */
    @Upsert
    suspend fun upsertAll(positions: List<PlaybackPosition>)

    @Query("DELETE FROM playback_positions WHERE profileId = :profileId AND mediaKey = :key")
    suspend fun delete(profileId: Long, key: String)

    @Query("DELETE FROM playback_positions WHERE profileId = :profileId")
    suspend fun deleteFor(profileId: Long)

    /**
     * Deletes every Profile's positions on [sourceId]'s films and episodes, for removing that source
     * (#337). Run before its titles go, since afterwards nothing says which keys were its. A subquery
     * rather than a list of ids, which a big catalogue would push past SQLite's bound-variable limit.
     */
    @Query(
        """
        DELETE FROM playback_positions WHERE
          (substr(mediaKey, 1, 6) = 'movie:'
            AND CAST(substr(mediaKey, 7) AS INTEGER) IN (SELECT id FROM movies WHERE sourceId = :sourceId))
          OR (substr(mediaKey, 1, 3) = 'ep:'
            AND CAST(substr(mediaKey, 4) AS INTEGER) IN (SELECT id FROM episodes WHERE sourceId = :sourceId))
        """,
    )
    suspend fun deleteForSource(sourceId: Long)
}

@Dao
interface LivePlaybackDao {
    // Copied from the channel's row in SQL, its source's name and all, so callers never handle names.
    // The name is the one the viewer sees: their rename if they gave one.
    @Query(
        """
        INSERT OR REPLACE INTO live_playback (profileId, source, streamId, name, logoUrl, playedAtMillis)
        SELECT :profileId, src.name, c.streamId, COALESCE(NULLIF(TRIM(c.customName), ''), c.displayName),
            c.logoUrl, :playedAtMillis
        FROM channels c JOIN sources src ON src.id = c.sourceId WHERE c.id = :channelId
        """,
    )
    suspend fun record(profileId: Long, channelId: Long, playedAtMillis: Long)

    @Query("SELECT * FROM live_playback WHERE profileId = :profileId")
    suspend fun get(profileId: Long): LivePlayback?

    @Upsert
    suspend fun upsert(playback: LivePlayback)

    @Query("UPDATE live_playback SET otherPlayedAtMillis = :playedAtMillis WHERE profileId = :profileId")
    suspend fun playedOther(profileId: Long, playedAtMillis: Long)

    @Query("SELECT * FROM live_playback WHERE profileId = :profileId")
    fun observe(profileId: Long): Flow<LivePlayback?>

    @Query(CHANNEL_BY_SOURCE_NAME)
    fun observeChannel(source: String, streamId: String): Flow<Channel?>

    @Query("DELETE FROM live_playback WHERE profileId = :profileId")
    suspend fun deleteFor(profileId: Long)
}

@Dao
interface SeriesDismissalDao {
    @Query("SELECT * FROM series_dismissals WHERE profileId = :profileId")
    fun observe(profileId: Long): Flow<List<SeriesDismissal>>

    @Query("SELECT * FROM series_dismissals WHERE profileId = :profileId")
    suspend fun forProfile(profileId: Long): List<SeriesDismissal>

    @Query(
        """
        SELECT * FROM series_dismissals
        WHERE profileId = :profileId AND sourceId = :sourceId AND seriesId = :seriesId
        """,
    )
    suspend fun get(profileId: Long, sourceId: Long, seriesId: String): SeriesDismissal?

    @Query("SELECT * FROM series_dismissals")
    suspend fun all(): List<SeriesDismissal>

    @Upsert
    suspend fun upsert(dismissal: SeriesDismissal)

    @Query("DELETE FROM series_dismissals WHERE profileId = :profileId")
    suspend fun deleteFor(profileId: Long)
}

/**
 * Two subqueries, not one SELECT of both: SQLite answers a lone MIN or MAX from an index, but two
 * aggregates in one SELECT walk the whole table.
 */
const val GUIDE_FINGERPRINT_QUERY =
    "SELECT (SELECT MAX(id) FROM programmes) AS lastId, (SELECT MIN(endUtcMillis) FROM programmes) AS firstEnd"

/**
 * What's on now, for many channels at once. Ranged over the programmes ending soon after now, not
 * every one still to end: with the index on (end, start) that's a short stretch of the index, and
 * the start is tested there before any row is read. Only what's on is read, not whole programmes.
 */
const val ON_NOW_QUERY =
    "SELECT epgChannelId, startUtcMillis, title FROM programmes " +
        "WHERE endUtcMillis > :nowUtcMillis AND endUtcMillis <= :endsByUtcMillis AND startUtcMillis <= :nowUtcMillis"

/**
 * Changes when a catalogue's titles or anything the home feeds rank them by does, for telling "same as
 * last time" without loading every row. Not a count: a refresh can swap titles at the same size, and
 * ratings and genres are filled in later. Ids only ever grow, so a swapped-in title moves the MAX.
 */
private const val RANKED_FINGERPRINT =
    "SELECT COUNT(*) || ':' || COALESCE(MAX(id), 0) || ':' || TOTAL(rating) || ':' || TOTAL(LENGTH(genre)) " +
        "|| ':' || COALESCE(MAX(addedMillis), 0)"

// By rowid, which only ever grows for a new row, not by time: a TV box's clock can go back (one that
// hasn't synced since booting), and the newest search would sort last and be the one the cap removes.
private const val RECENT_SEARCHES_NEWEST_FIRST =
    "SELECT text FROM recent_searches WHERE profileId = :profileId ORDER BY rowid DESC"

@Dao
interface RecentSearchDao {
    @Query(RECENT_SEARCHES_NEWEST_FIRST)
    fun observe(profileId: Long): Flow<List<String>>

    @Query(RECENT_SEARCHES_NEWEST_FIRST)
    suspend fun forProfile(profileId: Long): List<String>

    @Query("SELECT * FROM recent_searches WHERE profileId = :profileId")
    suspend fun rowsFor(profileId: Long): List<RecentSearch>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(search: RecentSearch)

    @Query("DELETE FROM recent_searches WHERE profileId = :profileId AND text = :text")
    suspend fun delete(profileId: Long, text: String)

    @Query("DELETE FROM recent_searches WHERE profileId = :profileId")
    suspend fun deleteFor(profileId: Long)
}

@Dao
interface FavouriteDao {
    /** Moves Favourites to another source name, replacing any already kept under it. */
    @Query("UPDATE OR REPLACE favourites SET source = :to WHERE source = :from")
    suspend fun moveSource(from: String, to: String)

    /** Whether a profile has a Favourite of [kind]: Home's quick check for a Favourites row. */
    @Query("SELECT EXISTS(SELECT 1 FROM favourites WHERE profileId = :profileId AND kind = :kind AND removed = 0)")
    fun observeAny(profileId: Long, kind: StreamKind): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(favourite: Favourite)

    @Query(
        """
        SELECT * FROM favourites
        WHERE profileId = :profileId AND kind = :kind AND source = :source AND itemId = :itemId
        """,
    )
    suspend fun find(profileId: Long, kind: StreamKind, source: String, itemId: String): Favourite?

    /** Every row, those marked removed included: what sync sends. Viewers see the queries below. */
    @Query("SELECT * FROM favourites")
    suspend fun all(): List<Favourite>

    @Query("DELETE FROM favourites WHERE profileId = :profileId")
    suspend fun deleteFor(profileId: Long)

    @Query(STARRED_MOVIES)
    fun observeStarredMovies(profileId: Long): Flow<List<StarredMovie>>

    @Query(STARRED_SERIES)
    fun observeStarredSeries(profileId: Long): Flow<List<StarredSeries>>

    @Query(FAVOURITE_CHANNELS)
    fun observeChannels(profileId: Long): Flow<List<Channel>>

    @Query(FAVOURITE_CHANNEL_IDS)
    fun observeChannelIds(profileId: Long): Flow<List<Long>>
}

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY id")
    fun observeAll(): Flow<List<Profile>>

    @Query("SELECT * FROM profiles ORDER BY id")
    suspend fun all(): List<Profile>

    @Insert
    suspend fun insert(profile: Profile): Long

    @Query("UPDATE profiles SET name = :name, namedAtMillis = :namedAtMillis WHERE id = :id")
    suspend fun rename(id: Long, name: String, namedAtMillis: Long)

    @Query("DELETE FROM profiles WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM profiles WHERE id = :id)")
    suspend fun exists(id: Long): Boolean
}

@Dao
interface ProfileSettingDao {
    @Query("SELECT * FROM profile_settings WHERE profileId = :profileId")
    fun observeFor(profileId: Long): Flow<List<ProfileSetting>>

    @Query("SELECT * FROM profile_settings")
    suspend fun all(): List<ProfileSetting>

    @Query("SELECT * FROM profile_settings WHERE profileId = :profileId AND name = :name")
    suspend fun find(profileId: Long, name: String): ProfileSetting?

    @Upsert
    suspend fun upsert(setting: ProfileSetting)

    @Query("DELETE FROM profile_settings WHERE profileId = :profileId")
    suspend fun deleteFor(profileId: Long)
}

@Dao
interface RecordingDao {
    /** The library, newest first — scheduled and in-progress float to the top by recency. */
    @Query("SELECT * FROM recordings ORDER BY COALESCE(NULLIF(startedAtMillis, 0), scheduledStartMillis) DESC, id DESC")
    fun observeAll(): Flow<List<Recording>>

    /** Just the ones capturing right now — the player watches this to light its Record button. */
    @Query("SELECT * FROM recordings WHERE status = 'RECORDING'")
    fun observeActive(): Flow<List<Recording>>

    @Query("SELECT * FROM recordings WHERE status = 'RECORDING'")
    suspend fun active(): List<Recording>

    @Query("SELECT * FROM recordings WHERE status = 'SCHEDULED' ORDER BY scheduledStartMillis")
    suspend fun scheduled(): List<Recording>

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun byId(id: Long): Recording?

    /** Snapshot of every recording — the NAS sync reads this to gather the smb:// ones to share. */
    @Query("SELECT * FROM recordings")
    suspend fun all(): List<Recording>

    /** The Profile is being removed: its recordings stay, for everyone. */
    @Query("UPDATE recordings SET profileId = NULL WHERE profileId = :profileId")
    suspend fun clearProfile(profileId: Long)

    @Query("UPDATE recordings SET profileId = :into WHERE profileId = :from")
    suspend fun moveProfile(from: Long, into: Long)

    /** De-dup for NAS sync: a recording's smb:// locator is its stable cross-device identity. */
    @Query("SELECT * FROM recordings WHERE filePath = :filePath LIMIT 1")
    suspend fun byFilePath(filePath: String): Recording?

    /** For series-link de-dup: has this rule already booked this programme window on this channel? */
    @Query(
        """
        SELECT COUNT(*) FROM recordings
        WHERE seriesRuleId = :ruleId AND channelId = :channelId AND scheduledStartMillis = :startMillis
        """,
    )
    suspend fun countForRuleAt(ruleId: Long, channelId: Long, startMillis: Long): Int

    /** Any live/scheduled booking for this exact airing (same channel + start) — for manual de-dup. */
    @Query(
        """
        SELECT * FROM recordings
        WHERE channelId = :channelId AND scheduledStartMillis = :startMillis
          AND status IN ('SCHEDULED', 'RECORDING') LIMIT 1
        """,
    )
    suspend fun bookingAt(channelId: Long, startMillis: Long): Recording?

    /** What [channelId] is capturing right now, if anything: a second capture would be a second connection. */
    @Query("SELECT * FROM recordings WHERE channelId = :channelId AND status = 'RECORDING' LIMIT 1")
    suspend fun recordingOn(channelId: Long): Recording?

    @Insert
    suspend fun insert(recording: Recording): Long

    @Update
    suspend fun update(recording: Recording)

    @Query("UPDATE recordings SET status = :status, error = :error WHERE id = :id")
    suspend fun setStatus(id: Long, status: RecordingStatus, error: String? = null)

    @Query("UPDATE recordings SET sizeBytes = :bytes WHERE id = :id")
    suspend fun setSize(id: Long, bytes: Long)

    /** Repoint a row at its real locator — used when a USB (SAF) capture learns its content:// URI. */
    @Query("UPDATE recordings SET filePath = :filePath WHERE id = :id")
    suspend fun setFilePath(id: Long, filePath: String)

    @Query(
        "UPDATE recordings SET status = :status, startedAtMillis = :startedAt WHERE id = :id",
    )
    suspend fun markStarted(id: Long, status: RecordingStatus, startedAt: Long)

    @Query(
        "UPDATE recordings SET status = :status, endedAtMillis = :endedAt, sizeBytes = :bytes, error = :error WHERE id = :id",
    )
    suspend fun markFinished(id: Long, status: RecordingStatus, endedAt: Long, bytes: Long, error: String?)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM recordings WHERE filePath = :filePath AND id != :exceptId")
    suspend fun countWithFilePath(filePath: String, exceptId: Long): Int

    /**
     * On a cold start, any row still marked RECORDING is a leftover from a process that was
     * killed mid-capture — reconcile it to FAILED, with [error] as why, so the UI never shows a
     * phantom "recording".
     */
    @Query("UPDATE recordings SET status = 'FAILED', error = :error WHERE status = 'RECORDING'")
    suspend fun failInterrupted(error: String)
}

@Dao
interface SeriesRuleDao {
    @Query("SELECT * FROM series_rules ORDER BY createdAtMillis DESC")
    fun observeAll(): Flow<List<SeriesRule>>

    @Query("SELECT * FROM series_rules WHERE enabled = 1")
    suspend fun enabled(): List<SeriesRule>

    @Query("SELECT * FROM series_rules WHERE channelId = :channelId AND titleKey = :titleKey LIMIT 1")
    suspend fun forChannelTitle(channelId: Long, titleKey: String): SeriesRule?

    @Insert
    suspend fun insert(rule: SeriesRule): Long

    @Query("DELETE FROM series_rules WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface ReminderDao {
    /** All reminders, soonest first — the reminders list and boot re-arm both read this. */
    @Query("SELECT * FROM reminders ORDER BY startUtcMillis")
    fun observeAll(): Flow<List<Reminder>>

    /** Still-future, not-yet-fired reminders — the set to re-arm after a reboot. */
    @Query("SELECT * FROM reminders WHERE fired = 0 AND startUtcMillis > :nowMillis ORDER BY startUtcMillis")
    suspend fun upcoming(nowMillis: Long): List<Reminder>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun byId(id: Long): Reminder?

    /** De-dup: is there already a reminder for this (channel, slot)? */
    @Query("SELECT * FROM reminders WHERE channelId = :channelId AND startUtcMillis = :startMillis LIMIT 1")
    suspend fun forProgramme(channelId: Long, startMillis: Long): Reminder?

    /** The guide grid asks: which upcoming slots already have a bell? Keyed by start time. */
    @Query("SELECT startUtcMillis FROM reminders WHERE channelId = :channelId AND fired = 0")
    fun observeStartsForChannel(channelId: Long): Flow<List<Long>>

    @Insert
    suspend fun insert(reminder: Reminder): Long

    @Query("UPDATE reminders SET fired = 1 WHERE id = :id")
    suspend fun markFired(id: Long)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun delete(id: Long)

    /** Housekeeping: drop reminders whose programme has already ended. */
    @Query("DELETE FROM reminders WHERE endUtcMillis < :beforeMillis")
    suspend fun deleteEndedBefore(beforeMillis: Long)
}

/** A film's or show's stored Title Logos ([Movie.titleLogos], [Movie.titleLogo]) and nothing else. */
data class TitleLogoRow(val id: Long, val titleLogos: String?, val titleLogo: String?)

/** A Favourite movie and when the Profile last starred it. */
data class StarredMovie(@Embedded val movie: Movie, val starredAtMillis: Long)

/** A Favourite series and when the Profile last starred it. */
data class StarredSeries(@Embedded val series: Series, val starredAtMillis: Long)

/**
 * Home's Recently Added films, by walking the `addedMillis` index backwards to the limit. Room re-runs it
 * on every write to `movies`, which the background title lookups make every few seconds, so sorting the
 * whole library each time would cost Home its smoothness. A const so the query-plan test reads it.
 * Providers stamp a whole import alike, so `id` settles which of a tie make the limit, the last saved
 * first, rather than leaving it to the plan; the index holds the rowid, so it still needs no sort.
 */
internal const val RECENT_MOVIES = "SELECT * FROM movies ORDER BY addedMillis DESC, id DESC LIMIT :limit"

/** Home's Recently Added shows. See [RECENT_MOVIES]. */
internal const val RECENT_SERIES = "SELECT * FROM series ORDER BY addedMillis DESC, id DESC LIMIT :limit"

/**
 * A page of For you's films, by id: the rowid's own order, so each page starts where the last ended
 * rather than stepping over every earlier one as OFFSET would, and needs no sort. Consts like these
 * are read by the query-plan tests.
 */
internal const val MOVIE_PICKS_PAGE = """
    SELECT id, sourceId, genre, rating, addedMillis, tmdbId FROM movies
    WHERE id > :after ORDER BY id LIMIT :pageSize
"""

/** The films with any of these TMDB ids, read through `tmdbId`'s index (see [Movie]'s). */
internal const val MOVIES_WITH_TMDB_IDS =
    "SELECT id, sourceId, genre, rating, addedMillis, tmdbId FROM movies WHERE tmdbId IN (:tmdbIds)"

/** The shows with any of these TMDB ids. See [MOVIES_WITH_TMDB_IDS]. */
internal const val SERIES_WITH_TMDB_IDS =
    "SELECT id, sourceId, genre, rating, addedMillis, tmdbId FROM series WHERE tmdbId IN (:tmdbIds)"

/** A page of For you's shows. See [MOVIE_PICKS_PAGE]. */
internal const val SERIES_PICKS_PAGE = """
    SELECT id, sourceId, seriesId, genre, rating, addedMillis FROM series
    WHERE id > :after ORDER BY id LIMIT :pageSize
"""

/**
 * A page of the films grouping into titles reads, by id as [MOVIE_PICKS_PAGE] is. Read whole, 30,000
 * films' names and ids filled the 2 MB cursor window about twice over (#693).
 */
internal const val MOVIE_VERSION_ROWS_PAGE = """
    SELECT id, sourceId, name, tmdbId, year, categoryId FROM movies
    WHERE id > :after ORDER BY id LIMIT :pageSize
"""

/** A page of the shows grouping into titles reads. See [MOVIE_VERSION_ROWS_PAGE]. */
internal const val SERIES_VERSION_ROWS_PAGE = """
    SELECT id, sourceId, name, tmdbId, year, categoryId FROM series
    WHERE id > :after ORDER BY id LIMIT :pageSize
"""

/**
 * A category's films, or every film, newest first, read straight through the table and sorted, as
 * before `addedMillis` was indexed. Left alone, SQLite walks that index instead and fetches each row
 * out of order by id, which reads the same rows less sequentially. NOT INDEXED keeps the index to
 * Recently Added, which stops at its limit.
 */
internal const val MOVIES_IN_CATEGORY = """
    SELECT * FROM movies NOT INDEXED
    WHERE (:categoryId IS NULL OR categoryId = :categoryId)
    ORDER BY addedMillis DESC, name
"""

/** A category's series, or every series, newest first. See [MOVIES_IN_CATEGORY]. */
internal const val SERIES_IN_CATEGORY = """
    SELECT * FROM series NOT INDEXED
    WHERE (:categoryId IS NULL OR categoryId = :categoryId)
    ORDER BY addedMillis DESC, name
"""

/** A source's newest films due a lookup: found through `sourceId`, not by walking every source's titles. */
internal const val NEWEST_MOVIES_NOT_LOOKED_UP =
    "SELECT * FROM movies WHERE sourceId = :sourceId " +
        "AND (detailsLookedUp = 0 OR " +
        "(:withTmdb AND (tmdbAnsweredAt IS NULL OR tmdbAnsweredAt < :tmdbStaleBefore))) " +
        "ORDER BY addedMillis DESC, id DESC LIMIT :limit"

/** A source's newest series due a TMDB lookup. See [NEWEST_MOVIES_NOT_LOOKED_UP]. */
internal const val NEWEST_SERIES_TMDB_DUE =
    "SELECT * FROM series WHERE sourceId = :sourceId " +
        "AND (tmdbAnsweredAt IS NULL OR tmdbAnsweredAt < :staleBefore) " +
        "ORDER BY addedMillis DESC, id DESC LIMIT :limit"

/** A person's films, by an index lookup on their credits. A const so the query-plan test reads it. */
internal const val MOVIES_WITH_PERSON = """
    SELECT * FROM movies
    WHERE id IN (SELECT movieId FROM movie_credits WHERE nameKey = :nameKey)
    ORDER BY rating DESC, addedMillis DESC
    LIMIT :limit
"""

/** A person's shows. See [MOVIES_WITH_PERSON]. */
internal const val SERIES_WITH_PERSON = """
    SELECT * FROM series
    WHERE id IN (SELECT seriesId FROM series_credits WHERE nameKey = :nameKey)
    ORDER BY rating DESC, addedMillis DESC
    LIMIT :limit
"""

/**
 * A position's episode, joined by the id read out of its key rather than by building `'ep:' || id`
 * from each episode: a key built per episode no index can serve, so every stored episode was read
 * whenever a position, episode or dismissal changed (#582). This way SQLite reads the Profile's
 * positions and finds each episode by its primary key. `ep:` is
 * [app.opentv.data.repo.MediaKey.Episode]'s stored form.
 */
private const val EPISODE_OF_POSITION =
    "substr(playback_positions.mediaKey, 1, 3) = 'ep:' " +
        "AND episodes.id = CAST(substr(playback_positions.mediaKey, 4) AS INTEGER)"

/**
 * The Live tab's and channel manager's category queries, found through the channels index on
 * (categoryId, sourceId): a filter by category alone, which the index on (sourceId, categoryId) it
 * replaced couldn't serve, so each read every channel (#819). Consts so the query-plan test reads them.
 */
internal const val CHANNELS_IN_CATEGORIES = """
    SELECT * FROM channels
    WHERE hidden = 0 AND categoryId IN (:categoryIds)
    ORDER BY sortIndex, displayName
"""

/** See [CHANNELS_IN_CATEGORIES]. */
internal const val CHANNELS_IN_CATEGORIES_INCLUDING_HIDDEN = """
    SELECT * FROM channels
    WHERE (:sourceId IS NULL OR sourceId = :sourceId)
      AND categoryId IN (:categoryIds)
    ORDER BY sortIndex, displayName
"""

/** See [CHANNELS_IN_CATEGORIES]. */
internal const val CHANNELS_IN_CATEGORY_INCLUDING_HIDDEN = """
    SELECT * FROM channels
    WHERE (:sourceId IS NULL OR sourceId = :sourceId)
      AND categoryId = :categoryId
    ORDER BY sortIndex, displayName
"""

/**
 * Channel queries that filter or group by source, each through an index since the (sourceId, categoryId)
 * one became (categoryId, sourceId) (#819). Consts so the query-plan test reads them.
 */
internal const val CHANNEL_COUNT_OF_SOURCE =
    "SELECT COUNT(*) FROM channels WHERE sourceId = :sourceId"

/** See [CHANNEL_COUNT_OF_SOURCE]. */
internal const val CHANNEL_COUNTS_BY_CATEGORY = """
    SELECT sourceId, categoryId, COUNT(*) AS count
    FROM channels
    WHERE categoryId IS NOT NULL
    GROUP BY sourceId, categoryId
"""

/** See [CHANNEL_COUNT_OF_SOURCE]. */
internal const val FORGET_EDITS_OF_STALE = """
    DELETE FROM channel_edits
    WHERE source = (SELECT name FROM sources WHERE id = :sourceId)
    AND streamId IN (SELECT streamId FROM channels WHERE sourceId = :sourceId AND lastSeenMillis < :syncStamp)
"""

/** See [CHANNEL_COUNT_OF_SOURCE]. */
internal const val KEEP_EDITS_OF_STALE = """
    INSERT OR REPLACE INTO channel_edits (source, streamId, sortIndex, customName, epgOverrideId, matchedEpgId)
    SELECT s.name, c.streamId, c.sortIndex, c.customName, c.epgOverrideId, c.matchedEpgId
    FROM channels c JOIN sources s ON s.id = c.sourceId
    WHERE c.sourceId = :sourceId AND c.lastSeenMillis < :syncStamp
    AND (c.sortIndex != 0 OR c.customName IS NOT NULL OR c.epgOverrideId IS NOT NULL OR c.matchedEpgId IS NOT NULL)
"""

/** See [CHANNEL_COUNT_OF_SOURCE]. */
internal const val CHANNELS_OF_SOURCE =
    "SELECT * FROM channels WHERE sourceId = :sourceId"

/** See [CHANNEL_COUNT_OF_SOURCE]. */
internal const val DELETE_STALE_CHANNELS =
    "DELETE FROM channels WHERE sourceId = :sourceId AND lastSeenMillis < :syncStamp"

/** See [CHANNEL_COUNT_OF_SOURCE]. */
internal const val DELETE_CHANNELS_OF_SOURCE =
    "DELETE FROM channels WHERE sourceId = :sourceId"

/** See [CHANNEL_COUNT_OF_SOURCE]. */
internal const val DELETE_EMPTY_LIVE_CATEGORIES =
    "DELETE FROM categories WHERE sourceId = :sourceId AND kind = 'LIVE' AND id NOT IN " +
        "(SELECT categoryId FROM channels WHERE sourceId = :sourceId AND categoryId IS NOT NULL)"

/**
 * A source's stale films with a resume point: read from the positions, each film then found by its
 * primary key. A source pointed at another panel leaves every film stale, and checking each against
 * the positions took about a second on a Mac, twice a refresh. A plain JOIN let SQLite start from the
 * films instead; CROSS JOIN keeps the positions first, as SQLite never reorders one (#819).
 */
internal const val STALE_WATCHED_MOVIES = """
    SELECT DISTINCT movies.* FROM playback_positions
    CROSS JOIN movies ON movies.id = CAST(substr(playback_positions.mediaKey, 7) AS INTEGER)
    WHERE substr(playback_positions.mediaKey, 1, 6) = 'movie:'
      AND movies.sourceId = :sourceId AND movies.lastSeenMillis < :stamp
"""

/**
 * A source's stale series' episodes with a resume point: from the positions, each episode by its
 * primary key and then its series by (source, series id). See [STALE_WATCHED_MOVIES].
 */
internal const val WATCHED_EPISODES_OF_STALE_SERIES = """
    SELECT DISTINCT episodes.* FROM playback_positions
    CROSS JOIN episodes ON episodes.id = CAST(substr(playback_positions.mediaKey, 4) AS INTEGER)
    CROSS JOIN series ON series.sourceId = episodes.sourceId AND series.seriesId = episodes.seriesId
    WHERE substr(playback_positions.mediaKey, 1, 3) = 'ep:'
      AND series.sourceId = :sourceId AND series.lastSeenMillis < :stamp
"""

/**
 * Whether any visible channel is stored: stops at the first, where a COUNT read all 50,000 on every
 * write to channels, for callers that only ask "any?" (#819). A const so the query-plan test reads it.
 */
internal const val ANY_VISIBLE_CHANNEL = "SELECT EXISTS(SELECT 1 FROM channels WHERE hidden = 0)"

/** Every channel called any of a list of name keys, in any region. See [ChannelDao.sameName]. */
internal const val CHANNELS_NAMED = "SELECT * FROM channels WHERE nameKey IN (:nameKeys)"

/** Every episode a Profile has any progress on. See [EpisodeDao.observePlayed]. */
internal const val PLAYED_EPISODES =
    "SELECT episodes.* FROM episodes JOIN playback_positions " +
        "ON " + EPISODE_OF_POSITION + " WHERE playback_positions.profileId = :profileId"

/** The series a Profile has started, played most recently first. See [EpisodeDao.startedSeries]. */
internal const val STARTED_SERIES =
    "SELECT episodes.sourceId, episodes.seriesId FROM episodes JOIN playback_positions " +
        "ON " + EPISODE_OF_POSITION + " WHERE playback_positions.profileId = :profileId " +
        "AND (playback_positions.mark IS NULL OR playback_positions.mark != :except) " +
        "GROUP BY episodes.sourceId, episodes.seriesId ORDER BY MAX(playback_positions.updatedAtMillis) DESC"

/**
 * Every episode of each series a Profile has played any of. See [EpisodeDao.ofPlayedSeries].
 *
 * Joined from the played series rather than asking `EXISTS` of each episode: SQLite 3.22 on Fire OS 7
 * runs a correlated subquery once per stored episode, and Home re-runs this whenever it comes back.
 */
internal const val EPISODES_OF_PLAYED_SERIES =
    "SELECT every.* FROM episodes AS every JOIN (SELECT DISTINCT episodes.sourceId, episodes.seriesId " +
        "FROM playback_positions JOIN episodes ON " + EPISODE_OF_POSITION + " " +
        "WHERE playback_positions.profileId = :profileId) AS played_series " +
        "ON every.sourceId = played_series.sourceId AND every.seriesId = played_series.seriesId"

/**
 * A Profile's starred films. Each Favourite finds its source by name through `sources`' index, then its
 * film by (source, stream id), so no query here reads the whole catalogue (#819).
 */
internal const val STARRED_MOVIES = """
    SELECT m.*, f.changedAtMillis AS starredAtMillis FROM favourites f
    JOIN sources src ON src.name = f.source
    JOIN movies m ON m.sourceId = src.id AND m.streamId = f.itemId
    WHERE f.profileId = :profileId AND f.removed = 0 AND f.kind = 'MOVIE'
"""

/** A Profile's starred shows. See [STARRED_MOVIES]. */
internal const val STARRED_SERIES = """
    SELECT s.*, f.changedAtMillis AS starredAtMillis FROM favourites f
    JOIN sources src ON src.name = f.source
    JOIN series s ON s.sourceId = src.id AND s.seriesId = f.itemId
    WHERE f.profileId = :profileId AND f.removed = 0 AND f.kind = 'SERIES'
"""

/** A Profile's Favourite channels the guide shows. See [STARRED_MOVIES]. */
internal const val FAVOURITE_CHANNELS = """
    SELECT c.* FROM favourites f
    JOIN sources src ON src.name = f.source
    JOIN channels c ON c.sourceId = src.id AND c.streamId = f.itemId
    WHERE f.profileId = :profileId AND f.removed = 0 AND f.kind = 'LIVE' AND c.hidden = 0
    ORDER BY c.sortIndex, c.displayName
"""

/** The row ids of a Profile's Favourite channels, hidden ones too. See [STARRED_MOVIES]. */
internal const val FAVOURITE_CHANNEL_IDS = """
    SELECT c.id FROM favourites f
    JOIN sources src ON src.name = f.source
    JOIN channels c ON c.sourceId = src.id AND c.streamId = f.itemId
    WHERE f.profileId = :profileId AND f.removed = 0 AND f.kind = 'LIVE'
"""

/** A channel by its source's name and stream id: Home's Live Preview. See [STARRED_MOVIES]. */
internal const val CHANNEL_BY_SOURCE_NAME = """
    SELECT c.* FROM channels c JOIN sources src ON src.id = c.sourceId
    WHERE src.name = :source AND c.streamId = :streamId
"""

/** The intro, recap and credits timings looked up for episodes (#517); a cache, so never synced. */
@Dao
interface EpisodeTimingsDao {
    @Query("SELECT * FROM episode_timings WHERE show = :show AND season = :season AND episode = :episode")
    suspend fun get(show: String, season: Int, episode: Int): EpisodeTimings?

    /** Every episode of [show] looked up so far, for its usual credits length. */
    @Query("SELECT * FROM episode_timings WHERE show = :show")
    suspend fun forShow(show: String): List<EpisodeTimings>

    @Upsert
    suspend fun upsert(timings: EpisodeTimings)
}

/**
 * Clears every title's Title Logos and the Hero's choice of them, for a new language in use, and dates
 * those TMDB matched (they have recommendations) the epoch, so the pass asks again and fetches logos in the
 * new language. The epoch rather than null keeps them marked answered, as the 16 → 17 migration explains.
 */
private const val FORGET_LOGOS_SET = "SET titleLogos = NULL, titleLogo = NULL, " +
    "tmdbAnsweredAt = CASE WHEN tmdbRecommendations IS NOT NULL THEN 0 ELSE tmdbAnsweredAt END"
private const val FORGET_MOVIE_LOGOS = "UPDATE movies $FORGET_LOGOS_SET"
private const val FORGET_SERIES_LOGOS = "UPDATE series $FORGET_LOGOS_SET"
