/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.opentv.core.ErrorWording
import app.opentv.data.db.ChannelDao
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.model.Channel
import app.opentv.data.model.ChannelEpgMatch
import app.opentv.data.model.EpgChannelAlias
import app.opentv.data.model.EpgFeed
import app.opentv.data.model.Programme
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.parser.ChannelNameNormalizer
import app.opentv.data.remote.XtreamApi
import app.opentv.data.repo.EpgRepository
import com.google.common.truth.Truth.assertThat
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class EpgMatcherWritesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val db = Room.inMemoryDatabaseBuilder(context, OpenTvDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    private val channels = CountingChannels(db.channels())

    private val http = OkHttpClient()
    private val guide = EpgRepository(
        programmeDao = db.programmes(),
        refreshDao = db.guideRefresh(),
        feedDao = db.epgFeeds(),
        aliasDao = db.epgAliases(),
        channelDao = channels,
        sourceDao = db.sources(),
        api = XtreamApi(http),
        http = http,
        wording = ErrorWording(ApplicationProvider.getApplicationContext(), onTelevision = false),
        selfEnabledGuide = EpgRepository.SelfEnabledGuide.InMemory(),
    )

    @After
    fun close() = db.close()

    /** Spelt in k-t, which can't make a quality tag like `HD` that the normaliser would strip, colliding two names. */
    private fun name(n: Int) = "Station " + n.toString().map { 'k' + (it - '0') }.joinToString("")

    private fun epgId(n: Int) = "station$n.guide"

    private fun channel(
        n: Int,
        matchedEpgId: String? = null,
        epgChannelId: String? = null,
        epgOverrideId: String? = null,
    ) = Channel(
        id = n + 1L,
        sourceId = 1,
        streamId = "$n",
        name = name(n),
        groupKey = ChannelNameNormalizer.normalize(name(n)).groupKey,
        streamUrl = "https://example.com/$n.ts",
        categoryId = null,
        logoUrl = null,
        epgChannelId = epgChannelId,
        matchedEpgId = matchedEpgId,
        epgOverrideId = epgOverrideId,
        number = null,
    )

    /** A guide that lists a channel for each of [numbers] and has programmes for those in [populated]. */
    private suspend fun guideFor(
        numbers: Iterable<Int>,
        populated: Iterable<Int> = numbers,
        epgIdOf: (Int) -> String = ::epgId,
        feed: EpgFeed = EpgFeed(name = "Guide", url = "https://example.com/guide.xml"),
    ): Long {
        val feedId = db.epgFeeds().insert(feed)
        db.epgAliases().upsertAll(
            numbers.map {
                EpgChannelAlias(
                    feedId = feedId,
                    epgId = epgIdOf(it),
                    displayName = name(it),
                    normalizedKey = ChannelNameNormalizer.normalize(name(it)).groupKey,
                )
            },
        )
        db.programmes().insertOrReplace(
            populated.map {
                Programme(
                    feedId = feedId,
                    epgChannelId = epgIdOf(it),
                    startUtcMillis = 0,
                    endUtcMillis = 1,
                    title = "Programme",
                )
            },
        )
        return feedId
    }

    @Test
    fun `every match reaches the database in a single write`() = testing {
        val numbers = 0..1_000
        db.channels().upsertAll(numbers.map { channel(it) })
        guideFor(numbers)

        guide.runMatcher()

        assertThat(channels.writes).containsExactly(numbers.count())
        val written = db.channels().matcherInputs().associate { it.id to it.matchedEpgId }
        assertThat(written).isEqualTo(numbers.associate { it + 1L to epgId(it) })
    }

    @Test
    fun `matches that fail partway are saved as none, because they're one transaction`() = testing {
        db.channels().upsertAll((0..1).map { channel(it) })
        val failsOnTheSecond = object : AbstractList<ChannelEpgMatch>() {
            override val size = 2

            override fun get(index: Int) = if (index == 0) ChannelEpgMatch(1, epgId(0)) else error("interrupted")
        }

        runCatching { db.channels().setMatchedEpgIds(failsOnTheSecond) }

        assertThat(db.channels().matcherInputs().map { it.matchedEpgId }).containsExactly(null, null)
    }

    @Test
    fun `a matcher run that changes nothing writes nothing`() = testing {
        db.channels().upsertAll((0..9).map { channel(it, matchedEpgId = epgId(it)) })
        guideFor(0..9)

        guide.runMatcher()

        assertThat(channels.writes).isEmpty()
    }

    @Test
    fun `a guide pass that downloads nothing after no catalogue refresh leaves the matches, and counts them`() =
        testing {
            // The launch's guide pass: matching again would read and clean every channel's name (#582).
            db.channels().upsertAll(listOf(channel(0, matchedEpgId = epgId(0))) + (1..2).map { channel(it) })
            db.epgFeeds().markSynced(guideFor(0..2), NOW, "")

            val summary = guide.syncAll(NOW)

            assertThat(channels.writes).isEmpty()
            assertThat(summary.channelsMatched to summary.channelsTotal).isEqualTo(1 to 3)
        }

    @Test
    fun `a guide pass matches again when a built-in guide has moved, though it downloads nothing`() = testing {
        // A moved guide's channel list is dropped, as the new file names its channels differently.
        db.channels().upsertAll(listOf(channel(0, matchedEpgId = epgId(0))))
        val builtIn = EpgRepository.BUILT_IN_FEEDS.first().first
        val moved = guideFor(
            listOf(0),
            feed = EpgFeed(name = builtIn, url = "https://example.com/old.xml", builtIn = true),
        )
        db.epgFeeds().markSynced(moved, NOW, "")

        guide.syncAll(NOW)

        assertThat(db.channels().matcherInputs().single().matchedEpgId).isNull()
    }

    @Test
    fun `channels a refresh saved are matched by the next guide pass, even when it downloads nothing`() = testing {
        // Also when the refresh's own guide pass never ran, the process gone before it got there.
        db.sources().insert(
            Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"),
        )
        db.channels().upsertAll((0..2).map { channel(it) })
        db.sources().markCatalogSynced(1, NOW)
        db.epgFeeds().markSynced(guideFor(0..2), NOW, "")

        val summary = guide.syncAll(NOW)
        guide.syncAll(NOW)

        assertThat(channels.writes).containsExactly(3)
        assertThat(summary.channelsMatched to summary.channelsTotal).isEqualTo(3 to 3)
    }

    @Test
    fun `a guide pass writes the guide first and matches only when asked, so a refresh can time each`() = testing {
        db.sources().insert(
            Source(id = 1, name = "Provider", kind = SourceKind.XTREAM, url = "http://example.com"),
        )
        db.channels().upsertAll((0..2).map { channel(it) })
        db.sources().markCatalogSynced(1, NOW)
        db.epgFeeds().markSynced(guideFor(0..2), NOW, "")

        val written = guide.writeGuides(NOW)

        assertThat(channels.writes).isEmpty()
        val summary = written.match()
        assertThat(channels.writes).containsExactly(3)
        assertThat(summary.channelsMatched to summary.channelsTotal).isEqualTo(3 to 3)
    }

    @Test
    fun `a channel the guide no longer lists loses its match, and others keep theirs`() = testing {
        db.channels().upsertAll((0..2).map { channel(it, matchedEpgId = "old.guide") })
        guideFor(listOf(0, 1))

        guide.runMatcher()

        val written = db.channels().matcherInputs().associate { it.id to it.matchedEpgId }
        assertThat(written).containsExactly(1L, epgId(0), 2L, epgId(1), 3L, null)
    }

    @Test
    fun `the matcher counts channels whose match has programmes, against every channel`() = testing {
        db.channels().upsertAll((0..9).map { channel(it) })
        guideFor(0..5, populated = 0..2)

        assertThat(guide.runMatcher()).isEqualTo(3 to 10)
    }

    @Test
    fun `a guide switched off takes no part in matching, and switching it on brings it back`() = testing {
        db.channels().upsertAll((0..1).map { channel(it) })
        guideFor(listOf(0))
        val second = guideFor(listOf(1), feed = EpgFeed(name = "Guide", url = "https://example.com/second.xml"))
        guide.runMatcher()
        suspend fun matches() = db.channels().matcherInputs().associate { it.id to it.matchedEpgId }

        guide.setFeedEnabled(db.epgFeeds().all().single { it.id == second }, enabled = false)
        assertThat(matches()).containsExactly(1L, epgId(0), 2L, null)

        guide.setFeedEnabled(db.epgFeeds().all().single { it.id == second }, enabled = true)
        assertThat(matches()).containsExactly(1L, epgId(0), 2L, epgId(1))
    }

    @Test
    fun `the provider's own guide wins a channel two guides name, whatever its feed id`() = testing {
        db.channels().upsertAll(listOf(channel(0)))
        guideFor(listOf(0), epgIdOf = { "free$it.guide" })
        guideFor(
            listOf(0),
            feed = EpgFeed(name = "Guide", url = "https://example.com/provider.xml", providerSourceId = 1),
        )

        guide.runMatcher()

        assertThat(db.channels().matcherInputs().single().matchedEpgId).isEqualTo(epgId(0))
    }

    @Test
    fun `a switched-off guide's programmes don't count towards the working guide total`() = testing {
        db.channels().upsertAll(listOf(channel(0)))
        val only = guideFor(listOf(0))
        assertThat(guide.runMatcher()).isEqualTo(1 to 1)

        db.epgFeeds().setEnabled(only, false)

        assertThat(guide.runMatcher()).isEqualTo(0 to 1)
    }

    /** Programmes for each of [epgIds] in [feedId], whether or not the guide lists a channel for them. */
    private suspend fun programmesFor(feedId: Long, vararg epgIds: String) = db.programmes().insertOrReplace(
        epgIds.map {
            Programme(feedId = feedId, epgChannelId = it, startUtcMillis = 0, endUtcMillis = 1, title = "Programme")
        },
    )

    @Test
    fun `a channel whose match the run clears isn't counted through its old match's programmes`() = testing {
        // The old id's programmes haven't aged out yet, but the guide stops showing the channel (#369).
        db.channels().upsertAll(listOf(channel(0, matchedEpgId = "old.guide")))
        programmesFor(guideFor(emptyList()), "old.guide")

        assertThat(guide.runMatcher()).isEqualTo(0 to 1)
    }

    @Test
    fun `a channel whose new match has no programmes isn't counted through its old match's`() = testing {
        db.channels().upsertAll(listOf(channel(0, matchedEpgId = "old.guide")))
        programmesFor(guideFor(listOf(0), populated = emptyList()), "old.guide")

        assertThat(guide.runMatcher()).isEqualTo(0 to 1)
    }

    @Test
    fun `a channel counts through its override or the provider's id, whatever its old and new matches`() = testing {
        db.channels().upsertAll(
            listOf(
                channel(0, matchedEpgId = "old.guide", epgOverrideId = "chosen.guide"),
                channel(1, matchedEpgId = "old.guide", epgChannelId = "provider.guide"),
            ),
        )
        programmesFor(guideFor(listOf(1), populated = emptyList()), "old.guide", "chosen.guide", "provider.guide")

        assertThat(guide.runMatcher()).isEqualTo(2 to 2)
    }

    @Test
    fun `a channel whose new match has programmes counts, whatever its old match`() = testing {
        db.channels().upsertAll(listOf(channel(0, matchedEpgId = "old.guide"), channel(1, matchedEpgId = "gone.guide")))
        programmesFor(guideFor(0..1), "old.guide")

        assertThat(guide.runMatcher()).isEqualTo(2 to 2)
    }

    @Test
    fun `a matcher run counts what the next guide pass counts from the matches it saved`() = testing {
        db.channels().upsertAll(
            listOf(
                channel(0, matchedEpgId = "old.guide"),
                channel(1, matchedEpgId = "old.guide"),
                channel(2, epgChannelId = "provider.guide"),
                channel(3),
            ),
        )
        val feed = guideFor(listOf(1, 3), populated = listOf(3))
        programmesFor(feed, "old.guide", "provider.guide")
        db.epgFeeds().markSynced(feed, NOW, "")

        val ran = guide.runMatcher()
        val summary = guide.syncAll(NOW)

        assertThat(channels.writes).hasSize(1)
        assertThat(ran).isEqualTo(summary.channelsMatched to summary.channelsTotal)
    }

    /** How many matches each write to the database carried. */
    private class CountingChannels(private val real: ChannelDao) : ChannelDao by real {
        val writes = mutableListOf<Int>()

        override suspend fun setMatchedEpgIds(matches: List<ChannelEpgMatch>) {
            writes += matches.size
            real.setMatchedEpgIds(matches)
        }
    }
}

/**
 * When each test's guide pass runs; its guide was downloaded then too. Near the start of time, so the
 * pass's pruning of ended programmes leaves the guide's, which end at 1.
 */
private const val NOW = 1_000L
