/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.imageLoader
import coil.memory.MemoryCache
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The images Settee keeps decoded in memory: few enough for a 1 GB Fire TV Stick, and none left once
 * the viewer has left the app (#763).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = CountingOpenTvApp::class)
class ImageMemoryTest {

    @get:Rule
    val testGraph = TestGraph()

    private val app = ApplicationProvider.getApplicationContext<CountingOpenTvApp>()

    @After
    fun resetCoil() = Coil.reset()

    @Test
    fun `the memory cache is 15 percent of the app's memory class, as on the Stick`() {
        // The Stick's dalvik.vm.heapgrowthlimit, and it isn't a low-RAM device.
        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        shadowOf(activityManager).setMemoryClass(128)

        val loader = app.newImageLoader()

        // 0.15 × 128 MB, in bytes.
        assertThat(loader.memoryCache!!.maxSize).isEqualTo(20_132_659)
    }

    @Test
    fun `leaving Settee empties the memory cache`() {
        val cache = postersInMemory()

        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)

        assertThat(cache.size).isEqualTo(0)
    }

    @Test
    fun `the memory cache stays empty for every level past leaving Settee`() {
        listOf(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, ComponentCallbacks2.TRIM_MEMORY_COMPLETE).forEach { level ->
            val cache = postersInMemory()

            app.onTrimMemory(level)

            assertThat(cache.size).isEqualTo(0)
        }
    }

    @Test
    fun `running low on memory while Settee is on screen keeps some posters in memory`() {
        val cache = postersInMemory()

        app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

        assertThat(cache.size).isGreaterThan(0)
    }

    @Test
    fun `the disk cache keeps its folder and 256 MB, so posters repaint after the memory cache is emptied`() {
        val disk = app.newImageLoader().diskCache!!

        assertThat(disk.directory.toFile()).isEqualTo(app.cacheDir.resolve("image_cache"))
        assertThat(disk.maxSize).isEqualTo(268_435_456L)
    }

    /** Two posters decoded into the cache Coil hands every screen. */
    private fun postersInMemory(): MemoryCache {
        val cache = app.imageLoader.memoryCache!!
        listOf("poster:1", "poster:2").forEach { key ->
            cache[MemoryCache.Key(key)] = MemoryCache.Value(Bitmap.createBitmap(100, 150, Bitmap.Config.RGB_565))
        }
        assertThat(cache.size).isGreaterThan(0)
        return cache
    }
}
