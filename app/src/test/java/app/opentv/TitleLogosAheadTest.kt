/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.data.repo.TitleKind
import app.opentv.data.repo.TitleLogoSubject
import app.opentv.data.repo.TitleLogosAhead
import app.opentv.data.repo.TitleRef
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Choosing the Title Logos of the titles a viewer is likely to open, ahead of any Hero. */
class TitleLogosAheadTest {

    /** The titles' rows, as stored: candidates and the choice among them. */
    private val rows = MutableStateFlow<Map<TitleRef, TitleLogoSubject>>(emptyMap())

    /** What TMDB answers for a title it's asked about early: its candidates. */
    private val tmdb = mutableMapOf<TitleRef, String>()

    /** Continue Watching, recently played and Favourites, in that order. */
    private val library = MutableStateFlow<List<TitleRef>>(emptyList())

    private val askedTmdb = mutableListOf<TitleRef>()
    private val chosen = mutableListOf<TitleRef>()
    private var choosing = 0
    private var mostAtOnce = 0

    private val ahead = TitleLogosAhead(
        library = library,
        stored = { refs -> rows.map { stored -> refs.mapNotNull { stored[it] } } },
        askTmdb = { subject ->
            val ref = subject.ref
            askedTmdb += ref
            tmdb[ref]?.let { logos -> save(ref) { it.copy(logos = logos) } }
        },
        choose = { subject ->
            choosing++
            mostAtOnce = maxOf(mostAtOnce, choosing)
            // A download and a look, which take a while.
            delay(100)
            chosen += subject.ref
            save(subject.ref) { it.copy(chosen = it.logos!!.substringBefore(',')) }
            choosing--
        },
    )

    private fun film(id: Long) = TitleRef(TitleKind.MOVIE, id)

    private fun show(id: Long) = TitleRef(TitleKind.SERIES, id)

    private val TitleLogoSubject.ref get() = TitleRef(kind, id)

    private fun store(ref: TitleRef, logos: String?, chosen: String? = null) =
        rows.update { it + (ref to TitleLogoSubject(ref.kind, ref.id, logos, chosen)) }

    private fun save(ref: TitleRef, change: (TitleLogoSubject) -> TitleLogoSubject) =
        rows.update { it + (ref to change(it.getValue(ref))) }

    private fun TestScope.running() = backgroundScope.launch { ahead.run() }

    /** Lets the background work finish: waiting "until idle" would leave it alone, as it never ends. */
    private fun TestScope.settle() {
        advanceTimeBy(10_000)
        runCurrent()
    }

    @Test
    fun `the library's titles are chosen in order, one at a time, passing those decided or with no logos`() = runTest {
        store(film(1), "/a.svg")
        store(show(2), "/b.svg", chosen = "/b.svg")
        store(film(3), "")
        store(show(4), "/c.svg,/d.svg")
        store(film(5), "/e.svg", chosen = "")
        library.value = listOf(film(1), show(2), film(3), show(4), film(5))

        running()
        settle()

        assertThat(chosen).containsExactly(film(1), show(4)).inOrder()
        assertThat(mostAtOnce).isEqualTo(1)
        assertThat(askedTmdb).isEmpty()
    }

    @Test
    fun `TMDB is asked early only for titles it hasn't answered, and their logos are chosen once it has`() = runTest {
        store(film(1), null)
        store(film(2), "/b.svg")
        store(film(3), null)
        tmdb[film(1)] = "/a.svg"
        library.value = listOf(film(1), film(2), film(3))

        running()
        settle()

        assertThat(askedTmdb).containsExactly(film(1), film(3)).inOrder()
        assertThat(chosen).containsExactly(film(2), film(1))
    }

    @Test
    fun `a title TMDB still has no answer for isn't asked about again and again`() = runTest {
        store(film(1), null)
        library.value = listOf(film(1))
        running()
        settle()

        store(film(2), "/b.svg")
        library.value = listOf(film(1), film(2))
        settle()

        assertThat(askedTmdb).containsExactly(film(1))
        assertThat(chosen).containsExactly(film(2))
    }

    @Test
    fun `after a language change TMDB is asked early again about a title it hadn't answered`() = runTest {
        store(film(1), null)
        library.value = listOf(film(1))
        running()
        settle()

        ahead.forget()
        store(film(2), "/b.svg")
        library.value = listOf(film(1), film(2))
        settle()

        assertThat(askedTmdb).containsExactly(film(1), film(1))
    }

    @Test
    fun `a title new to Continue Watching or the Favourites is chosen when it arrives`() = runTest {
        store(film(1), "/a.svg")
        store(show(2), "/b.svg")
        library.value = listOf(film(1))
        running()
        settle()

        library.value = listOf(show(2), film(1))
        settle()

        assertThat(chosen).containsExactly(film(1), show(2)).inOrder()
    }

    @Test
    fun `new logos from TMDB, which clear a title's choice, are chosen among again`() = runTest {
        store(film(1), "/a.svg")
        library.value = listOf(film(1))
        running()
        settle()

        store(film(1), "/new.svg")
        settle()

        assertThat(chosen).containsExactly(film(1), film(1))
        assertThat(rows.value.getValue(film(1)).chosen).isEqualTo("/new.svg")
    }

    @Test
    fun `a title whose logos couldn't be decided on isn't looked at again until they change`() = runTest {
        store(film(1), "/a.svg")
        store(film(2), "/b.svg")
        // Undecided: nothing is saved.
        val undecided = TitleLogosAhead(
            library = library,
            stored = { refs -> rows.map { stored -> refs.mapNotNull { stored[it] } } },
            askTmdb = {},
            choose = { chosen += it.ref },
        )
        library.value = listOf(film(1))
        backgroundScope.launch { undecided.run() }
        settle()

        library.value = listOf(film(1), film(2))
        settle()

        assertThat(chosen).containsExactly(film(1), film(2)).inOrder()
    }

    @Test
    fun `a row's first ten cards are chosen once it has loaded, after the library`() = runTest {
        (1L..12).forEach { store(film(it), "/$it.svg") }
        store(show(1), "/s.svg")
        library.value = listOf(show(1))
        running()

        ahead.offer("home:recent", (1L..12).map(::film))
        settle()

        assertThat(chosen).containsExactlyElementsIn(listOf(show(1)) + (1L..10).map(::film)).inOrder()
    }

    @Test
    fun `a title in the library and a row too is chosen once`() = runTest {
        store(film(1), "/a.svg")
        library.value = listOf(film(1))
        running()
        ahead.offer("home:recent", listOf(film(1)))
        settle()

        assertThat(chosen).containsExactly(film(1))
    }
}
