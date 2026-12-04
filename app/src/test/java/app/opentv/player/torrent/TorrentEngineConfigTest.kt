/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class TorrentEngineConfigTest {
    @Test
    fun `some space is always kept free for the system by default`() {
        assertThat(TorrentEngineConfig().keepFreeBytes).isGreaterThan(0L)
    }

    @Test
    fun `a window that couldn't play a film is refused`() {
        assertThrows(IllegalArgumentException::class.java) { TorrentWindow(aheadBytes = 0) }
        assertThrows(IllegalArgumentException::class.java) { TorrentWindow(behindBytes = -1) }
        assertThrows(IllegalArgumentException::class.java) { TorrentWindow(urgentBytes = 0) }
        assertThrows(IllegalArgumentException::class.java) { TorrentWindow(aheadBytes = 10, urgentBytes = 11) }
        assertThrows(IllegalArgumentException::class.java) { TorrentWindow(smallestEndBytes = 0) }
        assertThrows(IllegalArgumentException::class.java) { TorrentWindow(smallestSlackBytes = -1) }
        assertThrows(IllegalArgumentException::class.java) { TorrentWindow(partialIdleMillis = 0) }
    }

    @Test
    fun `a request needs a 40 character hex info hash`() {
        TorrentRequest("0123456789abcdefABCDEF0123456789abcdef01", fileIndex = 0)
        assertThrows(IllegalArgumentException::class.java) { TorrentRequest("abc", fileIndex = 0) }
        assertThrows(IllegalArgumentException::class.java) {
            TorrentRequest("z123456789abcdef0123456789abcdef01234567", fileIndex = 0)
        }
    }
}
