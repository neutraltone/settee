/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import org.junit.Test

class SizeTextTest {

    private val mib = 1L shl 20

    @Test
    fun `a size is in decimal gigabytes with one decimal, so the 960 MiB a torrent needs reads 1 GB`() {
        assertThat(sizeText(960 * mib, Locale.UK)).isEqualTo("1.0 GB")
        assertThat(sizeText(1024 * mib, Locale.UK)).isEqualTo("1.1 GB")
        assertThat(sizeText(960 * mib, Locale.GERMANY)).isEqualTo("1,0 GB")
    }

    @Test
    fun `a size under a gigabyte is in megabytes`() {
        assertThat(sizeText(712 * mib, Locale.UK)).isEqualTo("747 MB")
        assertThat(sizeText(1_000_000, Locale.UK)).isEqualTo("1 MB")
        assertThat(sizeText(1_000_000_000, Locale.UK)).isEqualTo("1.0 GB")
    }
}
