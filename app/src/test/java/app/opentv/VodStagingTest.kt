/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.db.OpenTvDatabase
import com.google.common.truth.Truth.assertThat
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A film or show list is decoded whole, staged on disk, before the transaction that saves it opens,
 * as live channels are (#750): decoded inside it, SQLite's writer was held for the length of the decode.
 */
// Plain Application: OpenTvApp schedules WorkManager on start, which the database doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VodStagingTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * How many batches were staged when the database was first asked about each table, which is
     * inside the transaction that saves it; absent until it was asked.
     */
    private val stagedAtFirstStatement: MutableMap<String, Int> = Collections.synchronizedMap(mutableMapOf())

    private val test = TestCatalog(
        context,
        db = Room.inMemoryDatabaseBuilder(context, OpenTvDatabase::class.java)
            .allowMainThreadQueries()
            // On the thread running the statement, before it runs, so the staged file is seen as it was then.
            .setQueryCallback(RoomDatabase.QueryCallback { sql, _ -> statement(sql) }, Runnable::run)
            .build(),
    )

    private fun statement(sql: String) {
        for ((table, pattern) in TITLE_STATEMENTS) {
            if (table !in stagedAtFirstStatement && pattern.containsMatchIn(sql)) {
                stagedAtFirstStatement[table] = test.staging.listFiles().orEmpty().sumOf { it.readLines().size }
            }
        }
    }

    private val db = test.db
    private val panel = test.panel

    @After
    fun close() = test.close()

    @Test
    fun `a film list is decoded whole before the transaction that saves it begins`() = testing {
        db.sources().insert(PANEL_SOURCE)
        panel.replies["get_vod_streams"] = films(1..LARGE)

        test.catalog.fetchMovies(PANEL_SOURCE)

        // All three batches of 500, two full and a part one, before the save asked about a film.
        assertThat(stagedAtFirstStatement["movies"]).isEqualTo(3)
        assertThat(db.movies().countForSource(PANEL_SOURCE.id)).isEqualTo(LARGE)
        assertThat(test.staging.list()).isEmpty()
    }

    @Test
    fun `a show list is decoded whole before the transaction that saves it begins`() = testing {
        db.sources().insert(PANEL_SOURCE)
        panel.replies["get_series"] = shows(1..LARGE)

        test.catalog.fetchShows(PANEL_SOURCE)

        assertThat(stagedAtFirstStatement["series"]).isEqualTo(3)
        assertThat(db.series().countForSource(PANEL_SOURCE.id)).isEqualTo(LARGE)
        assertThat(test.staging.list()).isEmpty()
    }

    @Test
    fun `a film list cut off partway saves nothing, retires nothing and leaves no staged copy behind`() = testing {
        db.sources().insert(PANEL_SOURCE)
        panel.replies["get_vod_streams"] = films(1..LARGE)
        test.catalog.fetchMovies(PANEL_SOURCE)
        // The films' details fill in in the background; done before, so only the refresh is compared.
        test.catalog.awaitBackground()
        val before = db.movies().forSource(PANEL_SOURCE.id)

        // Two full batches of a new list, the first of them renaming every film, then the reply breaks off.
        panel.replies["get_vod_streams"] = films(1..LARGE, name = "Renamed").dropLast(40)
        val result = test.catalog.fetchMovies(PANEL_SOURCE)

        assertThat(result.complete).isFalse()
        assertThat(db.movies().forSource(PANEL_SOURCE.id)).containsExactlyElementsIn(before)
        assertThat(test.staging.list()).isEmpty()
    }

    @Test
    fun `a show list cut off partway saves nothing, retires nothing and leaves no staged copy behind`() = testing {
        db.sources().insert(PANEL_SOURCE)
        panel.replies["get_series"] = shows(1..LARGE)
        test.catalog.fetchShows(PANEL_SOURCE)
        test.catalog.awaitBackground()
        val before = db.series().forSource(PANEL_SOURCE.id)

        panel.replies["get_series"] = shows(1..LARGE, name = "Renamed").dropLast(40)
        val result = test.catalog.fetchShows(PANEL_SOURCE)

        assertThat(result.complete).isFalse()
        assertThat(db.series().forSource(PANEL_SOURCE.id)).containsExactlyElementsIn(before)
        assertThat(test.staging.list()).isEmpty()
    }

    @Test
    fun `a screen watching films sees a list arrive whole, never a batch of it`() = testing {
        db.sources().insert(PANEL_SOURCE)
        panel.replies["get_vod_streams"] = films(1..LARGE)
        val seen = Collections.synchronizedList(mutableListOf<Int>())
        val watching = launch(Dispatchers.Default) { db.movies().observe(null).map { it.size }.collect { seen += it } }
        withTimeout(TIMEOUT) { db.movies().observe(null).first() }

        test.catalog.fetchMovies(PANEL_SOURCE)
        withTimeout(TIMEOUT) { while (seen.lastOrNull() != LARGE) delay(10) }
        watching.cancel()

        assertThat(seen.distinct()).containsExactly(0, LARGE).inOrder()
    }

    private companion object {
        /** Several batches' worth, with a part batch at the end. */
        const val LARGE = 1_200
        const val TIMEOUT = 10_000L

        /** A statement reading or writing each title table, as a save's first ones do. */
        val TITLE_STATEMENTS = listOf("movies", "series").associateWith { table ->
            Regex(
                """^\s*(SELECT|INSERT|UPDATE|DELETE)\b.*\b$table\b""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            )
        }

        fun films(ids: IntRange, name: String = "Film") = ids.joinToString(",", "[", "]") {
            """{"stream_id": $it, "name": "$name $it", "added": "100", "plot": "Plot $it.", "genre": "Drama"}"""
        }

        fun shows(ids: IntRange, name: String = "Show") = ids.joinToString(",", "[", "]") {
            """{"series_id": $it, "name": "$name $it", "last_modified": "100", "plot": "Plot $it."}"""
        }
    }
}
