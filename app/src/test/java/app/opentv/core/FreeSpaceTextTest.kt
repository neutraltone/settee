/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

class FreeSpaceTextTest {

    private val mib = 1L shl 20

    @Test
    fun `free space is written in gigabytes with one decimal, so the window's 960 MiB reads 1 GB`() {
        assertThat(freeSpaceGigabytes(960 * mib, Locale.UK)).isEqualTo("1.0")
        assertThat(freeSpaceGigabytes(712 * mib, Locale.UK)).isEqualTo("0.7")
        assertThat(freeSpaceGigabytes(960 * mib, Locale.GERMANY)).isEqualTo("1,0")
    }
}
