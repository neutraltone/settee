/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.core.AppDispatchers
import app.opentv.data.db.ChannelDao
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.model.Category
import app.opentv.data.model.Channel
import app.opentv.data.model.Source
import app.opentv.data.model.StreamKind
import app.opentv.data.parser.ChannelNameNormalizer
import app.opentv.data.parser.SearchForm
import app.opentv.player.DecoderList
import app.opentv.player.playsQualityRanked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.withContext

/** Which Channels a viewer is looking at. Scope decides which Channels appear, never their Qualities. */
sealed interface LineupScope {
    /** Every Channel, or one provider's. */
    data class All(val sourceId: Long? = null) : LineupScope

    /** The Channels in one [CategoryGroup], by its key, optionally one provider's. */
    data class Group(val key: String, val sourceId: Long? = null) : LineupScope

    /** The active Profile's Favourite Channels, optionally one provider's. */
    data class Favourites(val sourceId: Long? = null) : LineupScope

    /** Channels whose name contains [query]. */
    data class Search(val query: String) : LineupScope

    /**
     * The channel manager's search: hidden rows and the Parental Lock's categories included, so
     * they can be found and managed.
     */
    data class ManageSearch(val query: String) : LineupScope

    /** The channel manager's view of one [CategoryGroup], hidden and locked rows included. */
    data class ManageGroup(val key: String, val sourceId: Long? = null) : LineupScope
}

/**
 * One Channel: every Quality of it, best first, [primary] the one that plays by default: the
 * highest this device can play. It's a [favourite] of the active Profile when any of its Qualities is.
 */
@androidx.compose.runtime.Immutable
data class LineupChannel(
    val primary: Channel,
    val qualities: List<Channel>,
    val favourite: Boolean = false,
    /** Stable while the catalogue is: what a list keys this Channel by. */
    val key: String = primary.groupKey.ifEmpty { "#${primary.id}" },
) {
    /** The best Quality whatever this device can play: what another app is handed, unlimited by its decoders. */
    val best: Channel get() = qualities.first()

    /**
     * The Qualities worth offering as a switch, one per distinct quality: the same stream listed in
     * two categories isn't a choice. Starring, hiding and recording still cover every Quality.
     */
    val switchable: List<Channel> get() = distinctByQuality(qualities)

    /**
     * What [playing] can step down to, best first: every lower Quality once. Not the ones above it,
     * which this device has already been judged not to play, nor the same stream listed elsewhere.
     */
    fun qualitiesBelow(playing: Channel): List<Channel> =
        distinctByQuality(qualities.dropWhile { it.id != playing.id }).drop(1)

    /**
     * The record menu's "record from which provider" options: each provider's best Quality,
     * [firstSourceId]'s first. With two providers a recording can run on one account while the
     * viewer keeps watching on the other, the only real way around a single-connection limit.
     */
    fun bestPerSource(firstSourceId: Long, among: List<Channel> = qualities): List<Channel> =
        among.groupBy { it.sourceId }.values.map { it.first() }.sortedByDescending { it.sourceId == firstSourceId }

    /**
     * Every Quality's guide ids, best Quality's first, each most trustworthy first. Not [primary]'s
     * first: that depends on the scope, and the guide id mustn't.
     */
    val guideCandidates: List<String>
        get() = qualities.flatMap { it.epgCandidates }.distinct()

    /**
     * The guide this Channel uses: the first of its [guideCandidates] that has programmes, by
     * [hasProgrammes]. A provider's id can point at a guide it never ships, and mustn't shadow a
     * sibling Quality's id that works. [ChannelLineup.guideId] asks the stored guide.
     */
    fun guideId(hasProgrammes: (String) -> Boolean): String? = guideCandidates.firstOrNull(hasProgrammes)

    /** Whether row [rowId] is one of this Channel's Qualities. */
    internal fun has(rowId: Long): Boolean = qualities.any { it.id == rowId }

    /** This Channel, a Favourite when any of its Qualities is among [starred] row ids. */
    internal fun starredBy(starred: Set<Long>): LineupChannel = copy(favourite = qualities.any { it.id in starred })
}

/**
 * One rail entry = one *logical* category. Providers split categories by codec ('UK| GENERAL
 * HD/RAW' and 'UK| GENERAL hevc' are the same shelf twice), so they fold by normalised name and
 * filter across every underlying id at once.
 */
data class CategoryGroup(
    val key: String,
    val label: String,
    val ids: List<String>,
    /** The categories' names as the provider sends them, which a lock keeps (see [CategoryLockCarry]). */
    val names: List<String> = emptyList(),
)

/**
 * The key a category is grouped and locked by: categories whose names differ only by decoration
 * or region (`UK| ADULT`, `US| Adult`) share one, so locking one locks them all, the safer mistake
 * for a lock. One with no name to normalise is keyed by its provider's name, from [sources], and its
 * id there ([NamelessCategory]): provider category ids are only unique within a provider, and a
 * lock travels to devices where the provider has another row id (#338).
 */
internal fun categoryGroupKey(category: Category, sources: SourceDirectory): String =
    ChannelNameNormalizer.normalize(category.name).groupKey.ifEmpty {
        sources.name(category.sourceId)?.let { NamelessCategory.key(it, category.id) }
            // A category whose provider has gone is only ever shown until its rows follow it.
            ?: NamelessCategory.legacyKey(category.sourceId, category.id)
    }

/**
 * The key of a category whose name normalises to nothing: its provider's name and its id there.
 * Normalised keys hold only letters and digits, so the mark can't be mistaken for one. The name's
 * length goes first because a provider's name and a category id can hold any character.
 */
internal object NamelessCategory {
    private const val MARK = '@'

    fun key(sourceName: String, categoryId: String): String = "$MARK${sourceName.length}:$sourceName:$categoryId"

    /** What [categoryGroupKey] gave a nameless category before #338: the provider's row id here. */
    fun legacyKey(sourceId: Long, categoryId: String): String = "$sourceId:$categoryId"

    /** A nameless category's provider, by name, and its id there. */
    data class Parts(val sourceName: String, val categoryId: String)

    /** What [key] is made of, or null when it isn't a nameless category's. */
    fun parse(key: String): Parts? {
        val colon = key.indexOf(':')
        val length = if (key.firstOrNull() == MARK && colon > 1) key.substring(1, colon).toIntOrNull() else null
        val end = length?.let { colon + 1 + it }
        return if (end != null && end < key.length && key[end] == ':') {
            Parts(key.substring(colon + 1, end), key.substring(end + 1))
        } else {
            null
        }
    }

    /** [key] with its provider named by [rename], as another device or a rename names it; others as they are. */
    fun relabelled(key: String, rename: (String) -> String): String =
        parse(key)?.let { key(rename(it.sourceName), it.categoryId) } ?: key
}

/** Categories with the providers they belong to, which a nameless one's key is made from. */
internal data class KeyedCategories(val categories: List<Category>, val sources: List<Source>) {
    /** [sources] by id and name, for [categoryGroupKey]. */
    val directory by lazy { SourceDirectory(sources) }

    fun keyOf(category: Category): String = categoryGroupKey(category, directory)
}

private fun List<Source>.namesById() = map { it.id to it.name }

/** Folds [categories] into one [CategoryGroup] per [categoryGroupKey], in their order. */
internal fun foldCategories(categories: List<Category>, sources: SourceDirectory): List<CategoryGroup> {
    val groups = LinkedHashMap<String, GroupBeingFolded>()
    for (category in categories) {
        val group = groups.getOrPut(categoryGroupKey(category, sources)) {
            GroupBeingFolded(ChannelNameNormalizer.normalize(category.name).baseName)
        }
        group.ids += category.id
        if (category.name !in group.names) group.names += category.name
    }
    return groups.map { (key, group) -> CategoryGroup(key, group.label, group.ids, group.names) }
}

/** A [CategoryGroup] as [foldCategories] gathers it: labelled by its first category. */
private class GroupBeingFolded(val label: String) {
    val ids = mutableListOf<String>()
    val names = mutableListOf<String>()
}

/**
 * The Channels a viewer may see in a scope, with the rules about what one Channel is applied once,
 * here, rather than in each screen's flow.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelLineup
@Suppress("LongParameterList") // channelDao is only passed by tests, to count the table scans.
constructor(
    private val db: OpenTvDatabase,
    private val favourites: Favourites,
    private val lockedKeys: StateFlow<Set<String>>,
    private val unlocked: StateFlow<Boolean>,
    internal val decoders: DecoderList,
    private val dispatchers: AppDispatchers = AppDispatchers(),
    private val sharing: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.default),
    private val channelDao: ChannelDao = db.channels(),
) {
    private val categories: Flow<KeyedCategories> =
        combine(
            db.categories().observe(StreamKind.LIVE),
            // Only a name or id changes a key; a refresh rewrites each provider's row with its result.
            db.sources().observeAll().distinctUntilChanged { old, new -> old.namesById() == new.namesById() },
            ::KeyedCategories,
        )

    /**
     * The categories the Parental Lock is hiding right now, as (source, category id): none once
     * the session is unlocked. Category ids are only unique within a provider.
     */
    private val locked: Flow<Set<Pair<Long, String>>> =
        combine(categories, lockedKeys, unlocked) { keyed, keys, unlocked ->
            if (unlocked || keys.isEmpty()) {
                emptySet()
            } else {
                keyed.categories.filter { keyed.keyOf(it) in keys }.mapTo(HashSet()) { it.sourceId to it.id }
            }
        }

    /**
     * Each live category's [categoryGroupKey], shared, and worked out again only when the categories
     * themselves change: Parental lock counts its locked categories against these each time its pane
     * shows, and normalising hundreds of names for every showing was the cost #267 took off that pane.
     */
    private val categoryKeys: Flow<Set<String>> = run {
        var last: Pair<KeyedCategories, Set<String>>? = null
        categories.map { keyed ->
            last?.takeIf { it.first == keyed }?.second
                ?: keyed.categories.mapTo(HashSet(), keyed::keyOf).also { last = keyed to it }
        }
            .flowOn(dispatchers.default)
            .shareIn(sharing, SharingStarted.WhileSubscribed(SHARE_MILLIS), replay = 1)
    }

    /**
     * How many of today's category groups the Parental Lock holds: the switches Locked categories
     * shows on. Stored keys for categories no provider lists now are kept but not counted (#328).
     */
    val lockedCategoryCount: Flow<Int> = combine(categoryKeys, lockedKeys) { keys, locked ->
        locked.count { it in keys }
    }

    /**
     * Every row, hidden and locked ones too, as it changes: one read of the table for every
     * catalogue, so Live and the channel manager open together don't each scan ~40k rows. Stops with
     * the catalogues, which already wait [SHARE_MILLIS]: a wait here too would watch the table twice
     * as long, and a cached list would be replayed, stale, when they start again.
     */
    private val everyRow: Flow<List<Channel>> = channelDao.observeEvery()
        .shareIn(sharing, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), replay = 1)

    /**
     * Every row a viewer may see, folded into Channels. Built over the whole catalogue whatever the
     * scope, because which Channel a row joins depends on rows outside it.
     */
    private val browsable: Flow<Catalogue> =
        combine(everyRow, locked) { rows, locked -> Catalogue(rows, decoders) { it.isShown(locked) } }
            // One fold for every screen open at once, off the main thread.
            .flowOn(dispatchers.default)
            .shareIn(sharing, SharingStarted.WhileSubscribed(SHARE_MILLIS), replay = 1)

    /** Every row, hidden and locked ones too: what the channel manager folds. */
    private val manageable: Flow<Catalogue> = everyRow.map { Catalogue(it, decoders) }
        .flowOn(dispatchers.default)
        .shareIn(sharing, SharingStarted.WhileSubscribed(SHARE_MILLIS), replay = 1)

    /** The scope channel up and down follow: All until a screen says otherwise. */
    private val zapScope = MutableStateFlow<LineupScope>(LineupScope.All())

    /** [zapScope]'s Channels, with the scope they're for; kept while the player watches [zapList]. */
    private val zapped: Flow<Pair<LineupScope, List<LineupChannel>>> =
        zapScope.flatMapLatest { scope -> channels(scope).map { scope to it } }
            .shareIn(sharing, SharingStarted.WhileSubscribed(SHARE_MILLIS), replay = 1)

    /**
     * Every row, hidden and locked ones too, of a Channel the active Profile has starred: what
     * lights the web manager's stars. Folds only the starred Channels' names, not the catalogue.
     */
    suspend fun favouriteRowIds(): Set<Long> {
        val rows = HashSet<Long>()
        for (id in favourites.channelIds().first()) {
            if (id !in rows) rows += channelOf(id, manage = true)?.qualities?.map { it.id } ?: listOf(id)
        }
        return rows
    }

    /** The categories' rail, folded by [categoryGroupKey]; locked ones are left out unless [includeLocked]. */
    fun categoryGroups(sourceId: Long? = null, includeLocked: Boolean = false): Flow<List<CategoryGroup>> =
        combine(categories, lockedKeys, unlocked) { keyed, keys, unlocked ->
            // Provider by provider, as providers are listed: the categories come ordered by each
            // provider's own index, which interleaves two providers' lists row by row.
            val groups = foldCategories(
                keyed.categories.filter { sourceId == null || it.sourceId == sourceId }.sortedBy { it.sourceId },
                keyed.directory,
            )
            if (includeLocked || unlocked) groups else groups.filter { it.key !in keys }
        }
            // Folding normalises every category's name: hundreds on a big provider, so not on the main thread.
            .flowOn(dispatchers.default)

    fun channels(scope: LineupScope): Flow<List<LineupChannel>> {
        if (scope is LineupScope.Favourites) {
            // Folded from just their names' rows: Home shows them on start, and a handful of names
            // is far cheaper than the whole catalogue.
            return combine(favourites.channels(), locked, favourites.channelIds(), ::Triple)
                .mapLatest { (rows, locked, starred) ->
                    val named = channelDao.sameNamed(rows)
                    Catalogue(named, decoders) { it.isShown(locked) }
                        .channelsOf(rows.from(scope.sourceId), scope)
                        .map { it.starredBy(starred) }
                }
        }
        val catalogue = when (scope) {
            is LineupScope.ManageSearch, is LineupScope.ManageGroup -> manageable
            else -> browsable
        }
        // All from the rows the catalogue already holds, not a query of its own: All is the default,
        // and that query read the whole table a second time on every change to it.
        return if (scope is LineupScope.All) {
            combine(catalogue, favourites.channelIds()) { catalogue, starred ->
                catalogue.channelsOf(catalogue.listed(scope.sourceId), scope).map { it.starredBy(starred) }
            }.flowOn(dispatchers.default)
        } else {
            combine(rowsIn(scope, channelDao, categories), catalogue, favourites.channelIds()) {
                    rows,
                    catalogue,
                    starred,
                ->
                catalogue.channelsOf(rows, scope).map { it.starredBy(starred) }
            }
        }
    }

    /**
     * Stars or unstars every Quality of [channel], so the star doesn't depend on which one is
     * playing. Storage stays per provider stream (ADR 0001).
     */
    suspend fun setFavourite(channel: LineupChannel, favourite: Boolean) {
        // All or nothing: leaving the screen part-way would leave the Channel half starred, and it
        // reads as a Favourite while any Quality is.
        withContext(NonCancellable) { channel.qualities.forEach { favourites.set(it, favourite) } }
    }

    /**
     * [LineupChannel.guideId] by what the guide has stored: for Home's now and next, series-rule
     * rescans and catch-up, which don't draw the guide's window.
     */
    suspend fun guideId(channel: LineupChannel): String? = channel.guideId(storedGuides.ids()::contains)

    /** The guide stored on the device, for [nowOn]. */
    internal val programmes = db.programmes()

    /** Which guides have programmes, for [guideId] and [nowOn]: read again only when the guide changes. */
    internal val storedGuides = StoredGuides(db, dispatchers)

    /**
     * Channel up and down follow [scope] from now on: the guide's current scope, or All from
     * screens without one. Kept here rather than as a list handed to the player, so it's never
     * stale and never one screen's list when another started playback.
     */
    fun zapFrom(scope: LineupScope) {
        zapScope.value = scope
    }

    /** The Channels channel up and down step through, in order, as they change: the player's list. */
    val zapList: Flow<List<LineupChannel>> = zapped.map { it.second }

    /**
     * The Channels channel up and down step through. When the one [around] is a Quality of isn't
     * among them (played from a reminder, say, after browsing a category), they're every Channel.
     */
    suspend fun zapChannels(around: Long? = null): List<LineupChannel> {
        val channels = zapped.first { it.first == zapScope.value }.second
        if (around == null || zapScope.value == LineupScope.All() || channels.any { it.has(around) }) return channels
        // Hidden or locked since it was picked: every Channel leaves it out as well, so stay on this list.
        val unlisted = channelOf(around) == null
        if (!unlisted) zapFrom(LineupScope.All())
        return zapped.first { it.first == zapScope.value }.second
    }

    /**
     * The Channel [delta] steps from the one [fromChannelId] is a Quality of, or null past either
     * end. Any Quality zaps from its own Channel, not only the primary. A channel no longer listed,
     * as one hidden while it plays, has no place to step from, so it joins the list at an end.
     */
    suspend fun zap(fromChannelId: Long, delta: Int): LineupChannel? {
        val channels = zapChannels(around = fromChannelId)
        val from = channels.indexOfFirst { it.has(fromChannelId) }
        if (from < 0) return if (delta > 0) channels.firstOrNull() else channels.lastOrNull()
        return channels.getOrNull(from + delta)
    }

    /** [channelOf] as it changes: null while the row is gone, hidden or locked. */
    fun channel(channelId: Long): Flow<LineupChannel?> =
        // Room re-runs this on any change to the channels table, so it emits again even when its answer
        // stays the same: only this row's names are folded.
        combine(channelDao.observeHasVisibleChannels(), locked, favourites.channelIds()) { _, _, _ -> }
            .mapLatest { channelOf(channelId) }
            .distinctUntilChanged()

    /**
     * The Channel [channelId] is a Quality of, or null when it's gone, hidden or locked. With
     * [manage], hidden and locked rows count, as the channel manager shows them.
     */
    suspend fun channelOf(channelId: Long, manage: Boolean = false): LineupChannel? {
        val row = channelDao.byId(channelId) ?: return null
        val locked = if (manage) emptySet() else locked.first()
        // Only rows of the same name can share its Channel, so the fold needn't see the catalogue.
        return Catalogue(channelDao.sameNamed(listOf(row)), decoders) { manage || it.isShown(locked) }
            .channelContaining(row.id)
            ?.starredBy(favourites.channelIds().first())
    }

    /**
     * Rows folded into Channels. Which Channel a row joins is decided over every row, hidden and
     * locked ones too, so the guide and the channel manager agree on it; only [shown] rows are
     * Qualities.
     */
    private class Catalogue(
        private val rows: List<Channel>,
        private val decoders: DecoderList,
        shown: (Channel) -> Boolean = { true },
    ) {
        private val keyOf = channelKeys(rows)
        private val shownIds = rows.filter(shown).mapTo(HashSet()) { it.id }
        private val qualities: Map<String, List<Channel>> = rows.filter { it.id in shownIds }
            .groupBy { keyOf.getValue(it.id) }
            .mapValues { (_, group) -> group.sortedWith(BEST_FIRST) }

        /** Every row that isn't hidden, in the viewer's order and then by name; sorted once, on first use. */
        private val listedRows: List<Channel> by lazy {
            rows.filter { !it.hidden }.sortedWith(compareBy<Channel> { it.sortIndex }.then(BY_NAME).thenBy { it.id })
        }

        /** What All lists, before folding: [listedRows], only [sourceId]'s when one is given. */
        fun listed(sourceId: Long?): List<Channel> = listedRows.from(sourceId)

        fun channelContaining(rowId: Long): LineupChannel? {
            if (rowId !in shownIds) return null
            val key = keyOf.getValue(rowId)
            val qualities = qualities.getValue(key)
            return LineupChannel(qualities.firstOrNull(::playable) ?: qualities.first(), qualities, key = key)
        }

        /** One Channel per [rows]' Channel, in the order they first appear, each played from the first of them. */
        fun channelsOf(rows: List<Channel>, scope: LineupScope): List<LineupChannel> {
            val firstRow = LinkedHashMap<String, Channel>()
            for (row in rows) {
                if (row.id !in shownIds) continue
                val key = keyOf.getValue(row.id)
                val best = firstRow[key]
                if (best == null || scopeOrder.compare(row, best) < 0) firstRow[key] = row
            }
            return firstRow.map { (key, best) ->
                val qualities = qualities.getValue(key)
                // Outside the rows in scope if it must: a Channel's Qualities are the same wherever it's
                // shown, and a category of 4K channels shouldn't play what this device can't when HD exists.
                val fallback = qualities.firstOrNull { playable(it) && scope.mayPlayFromOutside(it) }
                LineupChannel(if (playable(best)) best else fallback ?: best, qualities, key = key)
            }
        }

        private fun playable(row: Channel) = decoders.playsQualityRanked(row.qualityRank)

        private val scopeOrder = compareBy<Channel> { !playable(it) }.then(BEST_FIRST)
    }

    private companion object {
        const val SHARE_MILLIS = 5_000L
        val BEST_FIRST: Comparator<Channel> =
            compareByDescending<Channel> { it.qualityRank }.thenBy { it.sourceId }.thenBy { it.id }
    }
}

/** The rows [scope] shows, in its order, before they're folded into Channels. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun rowsIn(scope: LineupScope, channelDao: ChannelDao, categories: Flow<KeyedCategories>): Flow<List<Channel>> =
    when (scope) {
        is LineupScope.All -> error("All is listed from the catalogue's rows: see ChannelLineup.channels")
        // Folded from their names' rows instead: see ChannelLineup.channels.
        is LineupScope.Favourites -> flowOf(emptyList())
        is LineupScope.Search -> channelDao.search(SearchForm.likePatternOf(scope.query))
        is LineupScope.ManageSearch -> channelDao.searchIncludingHidden(SearchForm.likePatternOf(scope.query))
        is LineupScope.Group -> categories.rowsInGroup(scope.key, scope.sourceId, channelDao::observeInCategories)
        is LineupScope.ManageGroup -> categories.rowsInGroup(scope.key, scope.sourceId) { ids ->
            channelDao.observeInCategoriesIncludingHidden(scope.sourceId, ids)
        }
    }

/**
 * The rows [query] finds in the [CategoryGroup] keyed [key], optionally one provider's. The query
 * matches bare category ids, a handful, well under SQLite's bound-variable cap; but ids are only
 * unique within a provider, so it also finds another provider's category of the same id, which
 * belongs to another group (#350), and what comes back is matched on provider too.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun Flow<KeyedCategories>.rowsInGroup(
    key: String,
    sourceId: Long?,
    query: (categoryIds: List<String>) -> Flow<List<Channel>>,
): Flow<List<Channel>> = map { keyed ->
    keyed.categories.filter { (sourceId == null || it.sourceId == sourceId) && keyed.keyOf(it) == key }
        .groupBy(Category::sourceId, Category::id)
        .mapValues { (_, ids) -> ids.toSet() }
}.flatMapLatest { group ->
    if (group.isEmpty()) {
        flowOf(emptyList())
    } else {
        query(group.values.flatten().distinct()).map { rows ->
            rows.filter { row -> row.categoryId?.let { group[row.sourceId]?.contains(it) } == true }
        }
    }
}

/**
 * Every row, hidden ones too, that could share a Channel with any of [rows]: every name in one
 * query, rather than one per row or per name, since Favourites is every starred Channel at once. A
 * row with no group key only finds itself.
 */
private suspend fun ChannelDao.sameNamed(rows: List<Channel>): List<Channel> {
    val (keyless, keyed) = rows.partition { it.groupKey.isEmpty() }
    val named = keyed.map { it.nameKey }.distinct().chunked(NAMES_PER_QUERY).flatMap { sameName(it) }
    return (keyless + named).distinctBy { it.id }
}

/** Names bound in one lookup, well inside SQLite's 999 bound variables on older Android. */
private const val NAMES_PER_QUERY = 500

/**
 * Whether a Channel shown in this scope may default to [row] when it isn't among the scope's own rows.
 * A provider filter holds, since it's choosing whose account to use, and the channel manager lists the
 * rows themselves, for managing rather than playing.
 */
private fun LineupScope.mayPlayFromOutside(row: Channel): Boolean = when (this) {
    is LineupScope.All -> sourceId == null || row.sourceId == sourceId
    is LineupScope.Group -> sourceId == null || row.sourceId == sourceId
    is LineupScope.Favourites -> sourceId == null || row.sourceId == sourceId
    is LineupScope.Search -> true
    is LineupScope.ManageSearch, is LineupScope.ManageGroup -> false
}

private fun List<Channel>.from(sourceId: Long?): List<Channel> =
    if (sourceId == null) this else filter { it.sourceId == sourceId }

/** Whether a viewer may see this row: not hidden, and not in a [locked] category. */
private fun Channel.isShown(locked: Set<Pair<Long, String>>): Boolean =
    !hidden && (categoryId == null || (sourceId to categoryId) !in locked)

/**
 * Which Channel each row belongs to, by row id. Rows share a Channel when they share a name and
 * region. A row with no region joins the one regional Channel of its name when there is exactly
 * one (`BBC One` joins `UK| BBC One`): with several there's no telling which it is, so it stays on
 * its own. That depends on the other rows, which is why it isn't stored in [Channel.groupKey].
 */
internal fun channelKeys(rows: List<Channel>): Map<Long, String> {
    val regionalByName = HashMap<String, MutableSet<String>>()
    for (row in rows) {
        if (':' in row.groupKey) {
            regionalByName.getOrPut(row.nameKey) { HashSet() } += row.groupKey
        }
    }
    return rows.associate { row ->
        val key = when {
            row.groupKey.isEmpty() -> "#${row.id}"
            ':' in row.groupKey -> row.groupKey
            else -> regionalByName[row.groupKey]?.singleOrNull() ?: row.groupKey
        }
        row.id to key
    }
}

/**
 * By display name as SQLite's `ORDER BY` compares it, byte by byte in UTF-8, which is code point
 * order. Not [String.compareTo] alone, whose UTF-16 units put emoji before fullwidth letters; it only
 * decides where neither name has a surrogate, which is nearly every name, as walking code points
 * through a 40k-row sort is slow on a stick.
 */
private val BY_NAME: Comparator<Channel> = Comparator { first, second ->
    val a = first.displayName
    val b = second.displayName
    val shorter = minOf(a.length, b.length)
    var k = 0
    while (k < shorter && a[k] == b[k]) k++
    when {
        k == shorter -> a.length.compareTo(b.length)
        !a[k].isSurrogate() && !b[k].isSurrogate() -> a[k].compareTo(b[k])
        else -> {
            // Inside a pair whose first halves match: compare the whole characters.
            val at = if (k > 0 && a[k - 1].isHighSurrogate()) k - 1 else k
            a.codePointAt(at).compareTo(b.codePointAt(at))
        }
    }
}
