/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import app.opentv.ui.design.wholeLabels
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** A page's buttons show their whole label or their icon alone, never a cut label (#725). */
class WholeLabelsTest {

    // Each pill takes 10 around its label, or 20 as its icon alone.
    private fun fit(natural: List<Int>, highlighted: Int?, room: Int) =
        wholeLabels(natural, highlighted, room = room, labelled = 10, iconOnly = 20)

    @Test
    fun `labels that fit are all whole`() {
        assertThat(fit(listOf(50, 80, 60), highlighted = 0, room = 300)).containsExactly(50, 80, 60).inOrder()
    }

    @Test
    fun `where they don't fit, every other pill shows its icon alone, whatever its length`() {
        assertThat(fit(listOf(50, 80, 60, 100), highlighted = 1, room = 250))
            .containsExactly(null, 80, null, null).inOrder()
    }

    @Test
    fun `with the Highlight elsewhere, every pill shows its icon alone`() {
        assertThat(fit(listOf(50, 80, 60, 100), highlighted = null, room = 250))
            .containsExactly(null, null, null, null).inOrder()
    }

    @Test
    fun `the highlighted label is cut only when every other pill is already its icon`() {
        assertThat(fit(listOf(50, 80, 200), highlighted = 2, room = 150)).containsExactly(null, null, 97).inOrder()
    }
}
