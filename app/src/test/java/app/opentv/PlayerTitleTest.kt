/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.model.Channel
import app.opentv.data.model.Programme
import app.opentv.data.remote.StalkerApi
import app.opentv.data.remote.XtreamApi
import app.opentv.data.repo.MediaKey
import app.opentv.data.repo.Playable
import app.opentv.data.repo.PlaybackSources
import com.google.common.truth.Truth.assertThat
import java.util.TimeZone
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The player's title line, worded by the app's language (#811): the season and episode, then the
 * title, or "Episode" when the provider gave none; catch-up's channel, then its programme.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlayerTitleTest {

    private val test = TestCatalog(ApplicationProvider.getApplicationContext())
    private val db = test.db
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val sources =
        PlaybackSources(db, XtreamApi(test.panel.http), StalkerApi(test.panel.http), test.lineup, context)

    @After
    fun close() = test.close()

    @Test
    fun `an episode the provider gave no title plays as just Episode, after its season and number`() = testing {
        db.sources().insert(PANEL_SOURCE)
        db.episodes().upsertAll(listOf(testEpisode(1, 2).copy(title = "")))

        val playable = sources.forWatching(MediaKey.Episode(12)) as Playable.Ready

        assertThat(playable.title).isEqualTo("S1 E2 · Episode")
    }

    @Test
    fun `an episode the panel lists without a title plays as Episode in the app's words`() = testing {
        db.sources().insert(PANEL_SOURCE)
        test.panel.replies["get_series_info"] = """{"info": {}, "episodes": {"1": [{"id": "1-1", "episode_num": 1}]}}"""
        test.catalog.ensureEpisodes(PANEL_SOURCE, "7")
        val episode = db.episodes().forSeries(PANEL_SOURCE.id, "7").single()

        val playable = sources.forWatching(MediaKey.Episode(episode.id)) as Playable.Ready

        assertThat(playable.title).isEqualTo("S1 E1 · Episode")
    }

    @Test
    @Config(qualifiers = "de")
    fun `in German, an episode's title line is worded by the German resources`() = testing {
        db.sources().insert(PANEL_SOURCE)
        db.episodes().upsertAll(listOf(testEpisode(1, 2), testEpisode(1, 3).copy(title = "")))

        val titled = sources.forWatching(MediaKey.Episode(12)) as Playable.Ready
        val untitled = sources.forWatching(MediaKey.Episode(13)) as Playable.Ready

        val code = context.getString(R.string.common_season_episode, 1, 2)
        assertThat(titled.title).isEqualTo(context.getString(R.string.player_title_episode, code, "Episode 2"))
        assertThat(untitled.title).isEqualTo(
            context.getString(
                R.string.player_title_episode,
                context.getString(R.string.common_season_episode, 1, 3),
                context.getString(R.string.episode_untitled),
            ),
        )
    }

    @Test
    @Config(qualifiers = "de")
    fun `in German, catch-up's title line is worded by the German resources`() = testing {
        db.sources().insert(PANEL_SOURCE)
        db.channels().upsertAll(listOf(bbcOne()))
        val id = db.channels().everyRow().single().id
        db.programmes().insertOrReplace(listOf(news()))

        val zone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        val playable = try {
            sources.forWatching(MediaKey.Catchup(id, NEWS_START)) as Playable.Ready
        } finally {
            TimeZone.setDefault(zone)
        }

        assertThat(playable.title).isEqualTo(context.getString(R.string.player_title_catchup, "BBC One", "News"))
    }

    private fun bbcOne() = Channel(
        sourceId = PANEL_SOURCE.id,
        streamId = "9",
        name = "UK| BBC ONE",
        displayName = "BBC One",
        categoryId = null,
        logoUrl = null,
        epgChannelId = "bbc1",
        number = 1,
        streamUrl = "http://example.com/live/u/p/9.m3u8",
    )

    private fun news() = Programme(
        feedId = 1,
        epgChannelId = "bbc1",
        startUtcMillis = NEWS_START,
        endUtcMillis = NEWS_START + 30 * 60_000L,
        title = "News",
    )

    private companion object {
        const val NEWS_START = 1_699_995_600_000L
    }
}
