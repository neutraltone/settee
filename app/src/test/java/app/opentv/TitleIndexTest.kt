/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.media3.common.MimeTypes
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.model.Category
import app.opentv.data.model.CoverRow
import app.opentv.data.model.Movie
import app.opentv.data.model.Series
import app.opentv.data.model.StreamKind
import app.opentv.data.repo.CoverBadge
import app.opentv.data.repo.TitleIndex
import app.opentv.data.repo.VodTitle
import app.opentv.data.repo.regroupGapMillis
import app.opentv.data.repo.titleCovers
import app.opentv.player.DecoderSize
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every film and show grouped into titles once, for what lists and covers show (#181, ADR 0007). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TitleIndexTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val filmListReads = AtomicInteger()
    private val showListReads = AtomicInteger()

    /** Every statement Room reports, in order, for a test of what runs inside a transaction. */
    private val statements = CopyOnWriteArrayList<String>()

    /** Where Room reports each query; drained by [listReads] so a late report isn't missed. */
    private val queryLog = Executors.newSingleThreadExecutor()
    private val db = Room.inMemoryDatabaseBuilder(context, OpenTvDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryCallback(
            { sql, _ ->
                statements += sql.trim()
                if (sql.trim().startsWith(FILM_LIST)) filmListReads.incrementAndGet()
                if (sql.trim().startsWith(SHOW_LIST)) showListReads.incrementAndGet()
            },
            queryLog,
        )
        .build()
    private val stick = FakeDecoders(MimeTypes.VIDEO_H265 to DecoderSize(1920, 1088))
    private val index = TitleIndex(db, stick)

    @After
    fun close() {
        runBlocking { index.close() }
        db.close()
        queryLog.shutdown()
    }

    /** [reads] once every query run so far has been reported. */
    private fun listReads(reads: AtomicInteger): Int {
        queryLog.submit {}.get()
        return reads.get()
    }

    /** [block] with an index that waits [gapMillis] between groupings, closed after. */
    private fun withGap(gapMillis: Long, block: suspend (TitleIndex) -> Unit) = runBlocking {
        val paced = TitleIndex(db, stick, regroupGap = { gapMillis })
        try {
            block(paced)
        } finally {
            paced.close()
        }
    }

    @Test
    fun `a film's Versions in other categories are one title with it`(): Unit = runBlocking {
        db.movies().upsertAll(
            listOf(
                movie(1, "4K-EN - Superbad (2007)", "4k"),
                movie(2, "EN - Superbad (2007)", "en"),
                movie(3, "EN - Juno (2007)", "en", tmdbId = "7326"),
            ),
        )

        val titles = index.movies.filterNotNull().first()

        assertThat(titles.of(2)?.versionIds?.toList()).containsExactly(1L, 2L)
        assertThat(titles.of(3)?.versionIds?.toList()).containsExactly(3L)
    }

    @Test
    fun `a title's Versions on different pages of the films are still one title`(): Unit = runBlocking {
        db.movies().upsertAll(
            listOf(
                movie(1, "4K-EN - Superbad (2007)", "4k"),
                movie(2, "EN - Juno (2007)", "en", tmdbId = "7326"),
                movie(3, "EN - Heat (1995)", "en", tmdbId = "949"),
                movie(4, "EN - Alien (1979)", "en", tmdbId = "348"),
                movie(5, "EN - Superbad (2007)", "en"),
            ),
        )
        val paged = TitleIndex(db, stick, pageSize = 2)
        try {
            val titles = paged.movies.filterNotNull().first()

            assertThat(titles.of(5)?.versionIds?.toList()).containsExactly(1L, 5L)
            assertThat(titles.of(4)?.versionIds?.toList()).containsExactly(4L)
        } finally {
            paged.close()
        }
    }

    @Test
    fun `the films are grouped from one snapshot of their pages, so a refresh between two can't split a title`(): Unit =
        runBlocking {
            db.movies().upsertAll((1L..5L).map { movie(it, "EN - Film $it (2007)", "en", tmdbId = "$it") })
            val paged = TitleIndex(db, stick, pageSize = 2)
            try {
                paged.movies.filterNotNull().first()
            } finally {
                paged.close()
            }
            queryLog.submit {}.get()

            // Room's log leaves out the BEGIN of a read transaction, so its END is what shows one: the
            // pages end inside a transaction that started before the first, with none ending or
            // starting between them. Read outside one, the next to start or end after the pages is a
            // BEGIN, if any.
            val log = statements.toList()
            val pages = log.indices.filter { log[it].startsWith(FILM_LIST) }
            fun bounds(sql: String) = sql.startsWith("BEGIN") || sql.startsWith("END TRANSACTION")
            val shown = log.joinToString("\n")
            assertWithMessage(shown).that(pages).hasSize(3)
            assertWithMessage(shown).that(log.subList(pages.first(), pages.last()).none(::bounds)).isTrue()
            assertWithMessage(shown).that(log.drop(pages.last()).firstOrNull(::bounds)).isEqualTo("END TRANSACTION")
        }

    @Test
    fun `a list keeps the first row of each title`(): Unit = runBlocking {
        db.movies().upsertAll(listOf(movie(1, "NF - Superbad (2007)", "nf"), movie(2, "EN - Superbad (2007)", "en")))

        val titles = index.movies.filterNotNull().first()

        assertThat(titles.distinct(listOf(2L, 1L)) { it }).containsExactly(2L)
    }

    @Test
    fun `once grouped, the Version the viewer is on stays the cover for its title`(): Unit = runBlocking {
        val names = listOf("NF - Superbad (2007)", "EN - Superbad (2007)")
        db.movies().upsertAll(listOf(movie(1, names[0], "nf"), movie(2, names[1], "en")))
        val rows = names.mapIndexed { i, name -> CoverRow(i + 1L, name, null, null) }
        val titles = index.movies.filterNotNull().first()

        assertThat(titleCovers(rows, titles).map { it.id }).containsExactly(1L)
        assertThat(titleCovers(rows, titles, highlighted = 2).map { it.id }).containsExactly(2L)
    }

    @Test
    fun `once grouped, the Version the viewer is on stays where it was in the grid`(): Unit = runBlocking {
        val names = listOf("NF - Superbad (2007)", "EN - Another Film (2010)", "EN - Superbad (2007)")
        db.movies().upsertAll(
            listOf(movie(1, names[0], "nf"), movie(2, names[1], "en", tmdbId = "9999"), movie(3, names[2], "en")),
        )
        val rows = names.mapIndexed { i, name -> CoverRow(i + 1L, name, null, null) }
        val titles = index.movies.filterNotNull().first()

        assertThat(titleCovers(rows, titles).map { it.id }).containsExactly(1L, 2L).inOrder()
        assertThat(titleCovers(rows, titles, highlighted = 3).map { it.id }).containsExactly(2L, 3L).inOrder()
    }

    @Test
    fun `a title's cover is its first Version in the category that plays here, under the title's key`(): Unit =
        runBlocking {
            val names = listOf("4K-EN - Superbad (2007)", "EN - Superbad (2007)", "EN - Juno (2007)")
            db.movies().upsertAll(
                listOf(movie(1, names[0], "4k"), movie(2, names[1], "en"), movie(3, names[2], "en", tmdbId = "7326")),
            )
            val rows = names.mapIndexed { i, name -> CoverRow(i + 1L, name, null, null) }
            val titles = index.movies.filterNotNull().first()

            val covers = titleCovers(rows, titles)

            // The Stick decodes up to 1080p, so the 4K Version doesn't stand for Superbad, but the title
            // keeps one key whichever of its Versions does.
            assertThat(covers.map { it.id }).containsExactly(2L, 3L).inOrder()
            assertThat(covers.map { it.titleKey }).containsExactly(1L, 3L).inOrder()
        }

    @Test
    fun `before grouping, each row is its own cover under its own key, its badge left to its name`() {
        val rows =
            listOf(CoverRow(1, "4K-EN - Superbad (2007)", null, null), CoverRow(2, "EN - Superbad (2007)", null, null))

        val covers = titleCovers(rows, TitleIndex.Titles.NONE)

        assertThat(covers.map { it.id }).containsExactly(1L, 2L).inOrder()
        assertThat(covers.map { it.titleKey }).containsExactly(1L, 2L).inOrder()
        assertThat(covers.map { it.badge }).containsExactly(CoverBadge.FromName, CoverBadge.FromName)
    }

    @Test
    fun `a row's own cover, as a shelf draws it, is under its title's key and badge once grouped`(): Unit =
        runBlocking {
            db.movies().upsertAll(
                listOf(movie(1, "4K-EN - Superbad (2007)", "4k"), movie(2, "EN - Superbad (2007)", "en")),
            )
            val titles = index.movies.filterNotNull().first()

            val grouped = titles.cover(2, "EN - Superbad (2007)", null)
            val ungrouped = TitleIndex.Titles.NONE.cover(2, "EN - Superbad (2007)", null)

            assertThat(grouped.titleKey).isEqualTo(1L)
            assertThat(grouped.badge).isEqualTo(CoverBadge.OfTitle(titles.badgeOf(2)))
            assertThat(ungrouped.titleKey).isEqualTo(2L)
            assertThat(ungrouped.badge).isEqualTo(CoverBadge.FromName)
        }

    @Test
    fun `a cover's badge counts every Version and what its category says`(): Unit = runBlocking {
        db.categories().upsertAll(listOf(Category("cam", 1, "CAM MOVIES", StreamKind.MOVIE)))
        db.movies().upsertAll(listOf(movie(1, "4K-EN - New Film (2026)", "4k"), movie(2, "New Film (2026)", "cam")))

        assertThat(index.movies.filterNotNull().first().badgeOf(2)).isEqualTo("CAM")
    }

    @Test
    fun `shows are grouped the same way`(): Unit = runBlocking {
        db.series().upsertAll(
            listOf(series(1, "4K-NF - The Diplomat (2023) (US)"), series(2, "EN - The Diplomat (2023) (US)")),
        )

        val titles = index.series.filterNotNull().first()

        assertThat(titles.of(1)?.versionIds?.toList()).containsExactly(1L, 2L)
        assertThat(titles.badgeOf(1)).isNull()
    }

    @Test
    fun `nothing is grouped until something asks or the index is started`(): Unit = runBlocking {
        // A sync with nobody looking builds the index too: grouping a whole catalogue then would take a
        // Stick's memory from the recording or refresh that started the process (#582).
        db.movies().upsertAll(listOf(movie(1, "EN - Superbad (2007)", "en")))

        delay(1_500)

        assertThat(index.movies.value).isNull()
    }

    @Test
    fun `a started index groups titles before anything asks for them`(): Unit = runBlocking {
        // So the grouping is done while the viewer picks a Profile, not after Home asks (#582).
        db.movies().upsertAll(listOf(movie(1, "EN - Superbad (2007)", "en")))

        index.start()
        // Read, never collected: nothing subscribes.
        val grouped = withTimeoutOrNull(5_000) {
            while (index.movies.value?.of(1) == null) delay(20)
            true
        }

        assertThat(grouped).isTrue()
    }

    @Test
    fun `titles are grouped while a refresh keeps writing`(): Unit = runBlocking {
        // A refresh filling in films' details writes a batch every moment; waiting for it to settle
        // left Recently Added waiting until it finished (#582).
        db.movies().upsertAll(listOf(movie(1, "EN - Superbad (2007)", "en")))
        val writing = launch(Dispatchers.Default) {
            var n = 2L
            while (isActive) {
                db.movies().upsertAll(listOf(movie(n, "EN - Film $n (2007)", "en", tmdbId = "$n")))
                n++
                delay(200)
            }
        }

        val grouped = withTimeoutOrNull(8_000) { index.movies.filterNotNull().first() }
        writing.cancel()

        assertThat(grouped?.of(1)).isNotNull()
    }

    @Test
    fun `a list doesn't wait for ever on titles that haven't been grouped`() = runTest {
        // A scope that never runs: the grouping never starts.
        val stalled = TitleIndex(db, stick, scope = CoroutineScope(StandardTestDispatcher()))
        val films = listOf(VodTitle.OfMovie(movie(1, "NF - Superbad (2007)", "nf")))

        val shown = withTimeoutOrNull(60_000) { stalled.distinctTitles(flowOf(films)).first() }

        assertThat(shown).isEqualTo(films)
    }

    @Test
    fun `titles for a grid don't wait for ever on a grouping that hasn't happened`() = runTest {
        // A scope that never runs: the grouping never starts.
        val stalled = TitleIndex(db, stick, scope = CoroutineScope(StandardTestDispatcher()))

        val films = withTimeoutOrNull(60_000) { stalled.moviesOrUngrouped.first() }
        val shows = withTimeoutOrNull(60_000) { stalled.seriesOrUngrouped.first() }

        // Every row its own title, until the grouping comes.
        assertThat(films).isNotNull()
        assertThat(shows).isNotNull()
        assertThat(films!!.of(1)).isNull()
    }

    @Test
    fun `films filled in one after another, as the background pass does, don't each read every film again`() =
        withGap(STEADY_GAP_MILLIS) { paced ->
            db.movies().upsertAll((1L..2_000L).map { movie(it, "Film $it (2001)", "en", tmdbId = "$it") })
            paced.movies.filterNotNull().first()
            listReads(filmListReads)
            filmListReads.set(0)

            // Further apart than the settle, as a pass waiting on its provider saves.
            for (id in 1L..6L) {
                delay(600)
                db.movies().upsertAll(listOf(movie(id, "Film $id (2001)", "en", tmdbId = "$id").copy(genre = "Drama")))
            }

            assertThat(listReads(filmListReads)).isAtMost(1)
        }

    @Test
    fun `shows filled in one after another don't each read every show again`() = withGap(STEADY_GAP_MILLIS) { paced ->
        db.series().upsertAll((1L..2_000L).map { series(it, "Show $it (2001)") })
        paced.series.filterNotNull().first()
        listReads(showListReads)
        showListReads.set(0)

        for (id in 1L..6L) {
            delay(600)
            db.series().upsertAll(listOf(series(id, "Show $id (2001)").copy(genre = "Drama")))
        }

        assertThat(listReads(showListReads)).isAtMost(1)
    }

    @Test
    fun `a film added after the first grouping joins its title once the gap has passed`() =
        withGap(GAP_MILLIS) { paced ->
            db.movies().upsertAll(listOf(movie(1, "EN - Superbad (2007)", "en")))
            paced.movies.filterNotNull().first()

            db.movies().upsertAll(listOf(movie(2, "4K - Superbad (2007)", "4k")))

            val grouped = withTimeout(GAP_MILLIS * 3) { paced.movies.filterNotNull().first { it.of(2) != null } }
            assertThat(grouped.of(2)?.versionIds?.toList()).containsExactly(1L, 2L)
        }

    @Test
    fun `a catalogue saved after an empty first grouping, as on setup, is grouped without waiting out a gap`() =
        withGap(STEADY_GAP_MILLIS) { paced ->
            paced.movies.filterNotNull().first()

            db.movies().upsertAll(
                listOf(movie(1, "EN - Superbad (2007)", "en"), movie(2, "4K - Superbad (2007)", "4k")),
            )

            val grouped = withTimeout(GAP_MILLIS) { paced.movies.filterNotNull().first { it.of(2) != null } }
            assertThat(grouped.of(2)?.versionIds?.toList()).containsExactly(1L, 2L)
        }

    @Test
    fun `the gap between groupings keeps them to a twentieth of the time, between ten seconds and ten minutes`() {
        assertThat(regroupGapMillis(5)).isEqualTo(10_000)
        assertThat(regroupGapMillis(2_000)).isEqualTo(38_000)
        assertThat(regroupGapMillis(60_000)).isEqualTo(600_000)
    }

    private fun movie(id: Long, name: String, category: String, tmdbId: String = "8363") = Movie(
        id = id,
        sourceId = 1,
        streamId = "$id",
        name = name,
        categoryId = category,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        durationSeconds = null,
        containerExtension = "mkv",
        streamUrl = "https://example.com/$id",
        tmdbId = tmdbId,
    )

    private fun series(id: Long, name: String) = Series(
        id = id,
        sourceId = 1,
        seriesId = "s$id",
        name = name,
        categoryId = null,
        posterUrl = null,
        rating = null,
        year = null,
        plot = null,
        tmdbId = "203857",
    )

    private companion object {
        const val FILM_LIST = "SELECT id, sourceId, name, tmdbId, year, categoryId FROM movies"
        const val SHOW_LIST = "SELECT id, sourceId, name, tmdbId, year, categoryId FROM series"
        const val GAP_MILLIS = 2_000L

        /** Longer than the six saves take, as on a Stick, where one grouping takes many seconds. */
        const val STEADY_GAP_MILLIS = 10_000L
    }
}
