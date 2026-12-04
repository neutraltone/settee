/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage

/*
 * How a row of pills fits its labels where they don't all fit (docs/LOOK.md, Pills and Details): none
 * cut, the one with the Highlight whole and all the others as their icon alone.
 */

/** The pill [label] names, by its label or, shown as its icon alone, by the icon's description. */
fun SemanticsNodeInteractionsProvider.pill(label: String): SemanticsNodeInteraction =
    onNode((hasText(label) or hasContentDescription(label)) and hasClickAction())

/** Whether the pill [label] shows its label, rather than its icon alone. */
fun SemanticsNodeInteractionsProvider.showsLabel(label: String): Boolean =
    onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

/** No label of [labels] is cut: each is drawn whole, or not at all. */
fun SemanticsNodeInteractionsProvider.assertNoLabelCut(labels: List<String>) {
    for (label in labels.filter { showsLabel(it) }) {
        onNodeWithText(label, useUnmergedTree = true).assertShownWhole()
    }
}

/**
 * The pill [highlighted] has the Highlight and its whole label, every other of [labels] shows its icon
 * alone, and they're all as tall as each other.
 */
fun SemanticsNodeInteractionsProvider.assertHighlightKeepsLabel(highlighted: String, labels: List<String>) {
    onNode(hasText(highlighted) and isFocused()).assertExists()
    onNodeWithText(highlighted, useUnmergedTree = true).assertShownWhole()
    assertWithMessage("pills showing their label").that(labels.filter { showsLabel(it) }).containsExactly(highlighted)
    assertThat(labels.map { pill(it).fetchSemanticsNode().boundsInRoot.height }.distinct()).hasSize(1)
}

/** The pills [labels] name are in one row, left to right, all of each on the screen. */
fun SemanticsNodeInteractionsProvider.assertInOneRow(labels: List<String>, screenRight: Float) {
    val bounds = labels.map { pill(it).fetchSemanticsNode().boundsInRoot }
    assertThat(bounds.map { it.top }.distinct()).hasSize(1)
    assertWithMessage("$bounds").that(bounds.zipWithNext().all { (left, right) -> left.right <= right.left })
        .isTrue()
    assertThat(bounds.last().right).isAtMost(screenRight)
}
