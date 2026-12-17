/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Whether a device restarted while a refresh was unfinished (#848): yes, no, or unknown where it can't say. */
class RebootedTest {

    @Test
    fun `whether the device restarted is told from the boot count saved and the one now`() {
        assertThat(RefreshUnfinished.Rebooted.of(saved = 13, current = 14)).isEqualTo(RefreshUnfinished.Rebooted.YES)
        assertThat(RefreshUnfinished.Rebooted.of(saved = 13, current = 13)).isEqualTo(RefreshUnfinished.Rebooted.NO)
        assertThat(RefreshUnfinished.Rebooted.of(saved = null, current = 13))
            .isEqualTo(RefreshUnfinished.Rebooted.UNKNOWN)
        assertThat(RefreshUnfinished.Rebooted.of(saved = 13, current = null))
            .isEqualTo(RefreshUnfinished.Rebooted.UNKNOWN)
    }
}
