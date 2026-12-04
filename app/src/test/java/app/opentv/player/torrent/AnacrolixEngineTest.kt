/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import android.app.Application
import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnacrolixEngineTest {
    @get:Rule val temp = TemporaryFolder()

    private val request = TorrentRequest("0123456789abcdef0123456789abcdef01234567", fileIndex = 0)

    private fun engine(sdkInt: Int) = AnacrolixEngine(
        cache = TorrentCache(File(temp.root, "torrents"), TorrentEngineConfig(), freeBytes = { Long.MAX_VALUE }),
        sdkInt = sdkInt,
    )

    private fun failureOf(engine: AnacrolixEngine): TorrentStatus.Failed = runBlocking {
        engine.start(request)
        withTimeout(5_000) { engine.status.first { it is TorrentStatus.Failed } as TorrentStatus.Failed }
    }

    @Test
    fun `below Android 8_0 a torrent fails as an unsupported device`() {
        assertThat(failureOf(engine(sdkInt = 25)).reason).isEqualTo(TorrentFailure.UNSUPPORTED_DEVICE)
    }

    @Test
    fun `a device whose ABI the APK leaves out fails as an unsupported device`() {
        // The JVM, like an x86 box, has no build of the ARM-only native library to load.
        assertThat(failureOf(engine(sdkInt = 28)).reason).isEqualTo(TorrentFailure.UNSUPPORTED_DEVICE)
    }
}
