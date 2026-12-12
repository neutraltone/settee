/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.ui.graphics.ImageBitmap
import app.opentv.data.repo.TitleKind
import app.opentv.data.repo.TitleLogoSubject
import app.opentv.data.repo.TitleRef
import app.opentv.ui.vod.TitleLogoPromotion
import app.opentv.ui.vod.TitleLogos
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** Promoting the logo of the card with the Highlight, one card at a time. */
class TitleLogoPromotionTest {

    private val started = mutableListOf<Long>()
    private val finished = mutableListOf<Long>()
    private val cancelled = mutableListOf<Long>()

    /** Logos that take a second to come off the disk. */
    private val logos = object : TitleLogos {
        override fun ready(subject: TitleLogoSubject): ImageBitmap? = null

        override suspend fun prepare(subject: TitleLogoSubject) = Unit

        override suspend fun promote(subject: TitleLogoSubject) {
            started += subject.id
            try {
                delay(1_000)
                finished += subject.id
            } catch (e: CancellationException) {
                cancelled += subject.id
                throw e
            }
        }

        override suspend fun chooseAhead(subject: TitleLogoSubject) = Unit

        override fun offerRow(row: String, titles: List<TitleRef>) = Unit
    }

    private fun film(id: Long) = TitleLogoSubject(TitleKind.MOVIE, id, logos = null, chosen = null)

    private fun TestScope.promotion() = TitleLogoPromotion(logos, backgroundScope)

    @Test
    fun `the Highlight moving to another card gives up on the last card's logo`() = runTest {
        val promotion = promotion()

        promotion.highlighted(film(1))
        runCurrent()
        promotion.highlighted(film(2))
        advanceTimeBy(2_000)
        runCurrent()

        assertThat(cancelled).containsExactly(1L)
        assertThat(finished).containsExactly(2L)
    }

    @Test
    fun `the same card again while its logo loads doesn't start it over, and once loaded promotes it again`() =
        runTest {
            val promotion = promotion()

            promotion.highlighted(film(1))
            runCurrent()
            promotion.highlighted(film(1))
            advanceTimeBy(2_000)
            runCurrent()
            promotion.highlighted(film(1))
            runCurrent()

            assertThat(started).containsExactly(1L, 1L)
            assertThat(cancelled).isEmpty()
        }
}
