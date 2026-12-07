/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A refresh that lists the same films and shows as last time rewrites none of them (#720): on a big
 * provider, rewriting every stored title, plot and cast and indexes included, was most of a refresh's
 * own time on a Fire TV Stick. Each still has to be stamped as listed, or the next refresh would retire it.
 */
// Plain Application: OpenTvApp schedules WorkManager on start, which the database doesn't need.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UnchangedTitlesRefreshTest {

    private val test = TestCatalog(ApplicationProvider.getApplicationContext())
    private val db = test.db
    private val panel = test.panel

    @After
    fun close() {
        test.close()
    }

    @Test
    fun `a refresh listing the same films rewrites none of them, and still keeps them all`() = testing {
        // A release date marks each film looked up, so the background pass leaves them alone afterwards.
        panel.replies["get_vod_info"] = """{"info": {"releasedate": "2011-09-02"}}"""
        panel.replies["get_vod_streams"] = films(1, 2, 3)
        test.syncVod()
        val first = db.everyMovie().sortedBy { it.streamId }
        countRewrites("movies")

        test.syncVod()
        panel.replies["get_vod_streams"] = films(1, 2)
        test.syncVod()

        assertThat(rewrites()).isEqualTo(0)
        assertThat(db.everyMovie().map { it.streamId to it.id })
            .containsExactly("1" to first[0].id, "2" to first[1].id)
    }

    @Test
    fun `a refresh listing the same shows rewrites none of them, and still keeps them all`() = testing {
        panel.replies["get_series"] = shows(1, 2, 3)
        test.syncVod()
        val first = db.everySeries().sortedBy { it.seriesId }
        countRewrites("series")

        test.syncVod()
        panel.replies["get_series"] = shows(1, 2)
        test.syncVod()

        assertThat(rewrites()).isEqualTo(0)
        assertThat(db.everySeries().map { it.seriesId to it.id })
            .containsExactly("1" to first[0].id, "2" to first[1].id)
    }

    @Test
    fun `a film the provider renamed is rewritten, and only that one`() = testing {
        panel.replies["get_vod_info"] = """{"info": {"releasedate": "2011-09-02"}}"""
        panel.replies["get_vod_streams"] = films(1, 2, 3)
        test.syncVod()
        countRewrites("movies")

        panel.replies["get_vod_streams"] = films(1, 2, 3).replace("Film 2", "Film Two")
        test.syncVod()

        assertThat(rewrites()).isEqualTo(1)
        assertThat(db.everyMovie().map { it.name }).containsExactly("Film 1", "Film Two", "Film 3")
    }

    /**
     * Counts every update of [table] that rewrites a title's name, as saving a whole row does, from now
     * on. Stamping a title as listed sets only its stamp, so it isn't counted.
     */
    private fun countRewrites(table: String) {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TABLE rewrites (n INTEGER)")
        sql.execSQL(
            "CREATE TRIGGER count_rewrites AFTER UPDATE OF name ON $table BEGIN INSERT INTO rewrites VALUES (1); END",
        )
    }

    private fun rewrites(): Int = db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM rewrites").use {
        it.moveToFirst()
        it.getInt(0)
    }

    private fun films(vararg ids: Int) = ids.joinToString(",", "[", "]") {
        """{"stream_id": $it, "name": "Film $it", "added": "100", "plot": "Plot $it.", "cast": "Actor $it",
            "genre": "Drama", "rating": "7.5", "stream_icon": "https://example.com/$it.jpg"}"""
    }

    private fun shows(vararg ids: Int) = ids.joinToString(",", "[", "]") {
        """{"series_id": $it, "name": "Show $it", "last_modified": "100", "plot": "Plot $it.", "cast": "Actor $it",
            "genre": "Drama", "rating": "7.5", "cover": "https://example.com/$it.jpg"}"""
    }
}
