/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.db.StagedBatches
import app.opentv.data.model.Channel
import app.opentv.data.model.ChannelEpgMatch
import app.opentv.data.model.ChannelUserState
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.userState
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ChannelCatalogueMergeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val db = Room.inMemoryDatabaseBuilder(context, OpenTvDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    private val channels = db.channels()

    @After
    fun close() = db.close()

    private suspend fun source(name: String) =
        db.sources().insert(Source(name = name, kind = SourceKind.M3U, url = "https://example.com/$name.m3u"))

    /** A row as a provider sends it on every refresh: fresh name and URL, none of the viewer's state. */
    private fun fromProvider(sourceId: Long, streamId: String, hidden: Boolean = false, refresh: Int = 1) = Channel(
        sourceId = sourceId,
        streamId = streamId,
        name = "Station $streamId ($refresh)",
        groupKey = "station$streamId",
        streamUrl = "https://example.com/$streamId/$refresh.ts",
        categoryId = null,
        logoUrl = null,
        epgChannelId = null,
        number = null,
        hidden = hidden,
    )

    private suspend fun stored(sourceId: Long, streamId: String) =
        channels.forSource(sourceId).single { it.streamId == streamId }

    @Test
    fun `a refresh keeps the viewer's settings and the row's id`() = testing {
        val sourceId = source("Home")
        channels.replaceCatalogue(
            sourceId,
            listOf(fromProvider(sourceId, "a"), fromProvider(sourceId, "b")),
            syncStamp = 1,
        )
        val before = stored(sourceId, "a")
        channels.setHidden(before.id, hidden = true)
        channels.setSortIndex(before.id, 7)
        channels.setCustomName(before.id, "My Station")
        channels.setEpgOverride(before.id, "override.guide")
        channels.setMatchedEpgIds(listOf(ChannelEpgMatch(before.id, "matched.guide")))

        channels.replaceCatalogue(
            sourceId,
            listOf(fromProvider(sourceId, "a", refresh = 2), fromProvider(sourceId, "b", refresh = 2)),
            syncStamp = 2,
        )

        val after = stored(sourceId, "a")
        assertThat(after.id).isEqualTo(before.id)
        assertThat(after.hidden).isTrue()
        assertThat(after.sortIndex).isEqualTo(7)
        assertThat(after.customName).isEqualTo("My Station")
        assertThat(after.epgOverrideId).isEqualTo("override.guide")
        assertThat(after.matchedEpgId).isEqualTo("matched.guide")
        assertThat(after.name).isEqualTo("Station a (2)")
        assertThat(after.streamUrl).isEqualTo("https://example.com/a/2.ts")
        assertThat(after.lastSeenMillis).isEqualTo(2)
    }

    /** [ChannelDao.replaceCatalogue] as Xtream's list goes through it, staged a batch at a time. */
    private suspend fun replaceStaged(sourceId: Long, incoming: List<Channel>, syncStamp: Long) =
        StagedBatches.stage(null, Channel.serializer()) { stage -> stage(incoming) }.use {
            channels.replaceCatalogue(sourceId, syncStamp, it)
        }

    private suspend fun editsComeBackAfterAMissedRefresh(
        replace: suspend (sourceId: Long, incoming: List<Channel>, syncStamp: Long) -> Unit,
    ) {
        val sourceId = source("Home")
        replace(sourceId, listOf(fromProvider(sourceId, "a"), fromProvider(sourceId, "b")), 1)
        val b = stored(sourceId, "b")
        channels.setSortIndex(b.id, 7)
        channels.setCustomName(b.id, "My Station")
        channels.setEpgOverride(b.id, "override.guide")
        channels.setMatchedEpgIds(listOf(ChannelEpgMatch(b.id, "matched.guide")))

        replace(sourceId, listOf(fromProvider(sourceId, "a", refresh = 2)), 2)
        replace(sourceId, listOf(fromProvider(sourceId, "a", refresh = 3), fromProvider(sourceId, "b", refresh = 3)), 3)

        val back = stored(sourceId, "b")
        assertThat(back.sortIndex).isEqualTo(7)
        assertThat(back.customName).isEqualTo("My Station")
        assertThat(back.epgOverrideId).isEqualTo("override.guide")
        assertThat(back.matchedEpgId).isEqualTo("matched.guide")
        assertThat(back.name).isEqualTo("Station b (3)")
    }

    @Test
    fun `a channel missing from one refresh comes back with the viewer's edits`() = testing {
        editsComeBackAfterAMissedRefresh { sourceId, incoming, stamp ->
            channels.replaceCatalogue(sourceId, incoming, stamp)
        }
    }

    @Test
    fun `a channel missing from one staged refresh comes back with the viewer's edits`() = testing {
        editsComeBackAfterAMissedRefresh { sourceId, incoming, stamp -> replaceStaged(sourceId, incoming, stamp) }
    }

    @Test
    fun `a channel's edits are not carried to another source's channel of the same stream id`() = testing {
        val home = source("Home")
        val other = source("Other")
        channels.replaceCatalogue(home, listOf(fromProvider(home, "a"), fromProvider(home, "b")), syncStamp = 1)
        channels.setCustomName(stored(home, "b").id, "My Station")
        channels.replaceCatalogue(home, listOf(fromProvider(home, "a")), syncStamp = 2)

        channels.replaceCatalogue(other, listOf(fromProvider(other, "b")), syncStamp = 3)

        assertThat(stored(other, "b").customName).isNull()
    }

    @Test
    fun `a row the provider now hides is hidden, even though the viewer never hid it`() = testing {
        val sourceId = source("Home")
        channels.replaceCatalogue(sourceId, listOf(fromProvider(sourceId, "### UK ###")), syncStamp = 1)

        channels.replaceCatalogue(sourceId, listOf(fromProvider(sourceId, "### UK ###", hidden = true)), syncStamp = 2)

        assertThat(stored(sourceId, "### UK ###").hidden).isTrue()
    }

    @Test
    fun `the state a refresh keeps is read for that source's channels alone`() = testing {
        val home = source("Home")
        val other = source("Other")
        channels.replaceCatalogue(home, listOf(fromProvider(home, "a")), syncStamp = 1)
        channels.replaceCatalogue(other, listOf(fromProvider(other, "b")), syncStamp = 1)
        val a = stored(home, "a")
        channels.setHidden(a.id, hidden = true)
        channels.setSortIndex(a.id, 3)
        channels.setCustomName(a.id, "Renamed")
        channels.setEpgOverride(a.id, "override.guide")
        channels.setMatchedEpgIds(listOf(ChannelEpgMatch(a.id, "matched.guide")))

        assertThat(channels.byStreamIds(home, listOf("a", "b")).map { it.userState }).containsExactly(
            ChannelUserState(
                streamId = "a",
                id = a.id,
                hidden = true,
                sortIndex = 3,
                customName = "Renamed",
                epgOverrideId = "override.guide",
                matchedEpgId = "matched.guide",
            ),
        )
    }
}
