/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The counts the app words, read at 1 and at 2 or more in English (#811): "1 recording", never
 * "1 recordings" or "item(s)". The screens that show them pass the count, so this is what they say.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class EnglishCountsTest {

    private val resources: Resources = ApplicationProvider.getApplicationContext<android.app.Application>().resources

    private fun count(id: Int, n: Int, vararg args: Any) = resources.getQuantityString(id, n, *args)

    @Test
    fun `recordings in use in Recording settings`() {
        assertThat(
            count(R.plurals.settings_rec_storage, 1, "2 GB", 1, "8 GB"),
        ).isEqualTo("2 GB used by 1 recording · 8 GB free")
        assertThat(
            count(R.plurals.settings_rec_storage, 2, "2 GB", 2, "8 GB"),
        ).isEqualTo("2 GB used by 2 recordings · 8 GB free")
    }

    @Test
    fun `programmes being recorded, in the notification`() {
        assertThat(count(R.plurals.rec_notification_many, 2, 2)).isEqualTo("Recording 2 programmes")
    }

    @Test
    fun `OpenSubtitles downloads left`() {
        assertThat(count(R.plurals.opensubtitles_downloads_left, 1, 1)).isEqualTo("1 download left today")
        assertThat(count(R.plurals.opensubtitles_downloads_left, 9, 9)).isEqualTo("9 downloads left today")
    }

    @Test
    fun `items and devices synced`() {
        assertThat(count(R.plurals.sync_synced_items, 1, 1)).isEqualTo("Synced 1 item.")
        assertThat(count(R.plurals.sync_synced_items, 3, 3)).isEqualTo("Synced 3 items.")
        val one = resources.getString(
            R.string.sync_nas_done_from,
            count(R.plurals.sync_items, 1, 1),
            count(R.plurals.sync_devices, 1, 1),
        )
        val several = resources.getString(
            R.string.sync_nas_done_from,
            count(R.plurals.sync_items, 4, 4),
            count(R.plurals.sync_devices, 2, 2),
        )
        assertThat(one).isEqualTo("Synced 1 item from 1 device.")
        assertThat(several).isEqualTo("Synced 4 items from 2 devices.")
    }

    @Test
    fun `the Next Episode countdown`() {
        assertThat(count(R.plurals.player_next_episode_in, 1, 1)).isEqualTo("Next episode in 1")
        assertThat(count(R.plurals.player_next_episode_in, 5, 5)).isEqualTo("Next episode in 5")
    }

    @Test
    fun `sleep timer minutes`() {
        assertThat(count(R.plurals.settings_sleep_minutes, 1, 1)).isEqualTo("1 minute")
        assertThat(count(R.plurals.settings_sleep_minutes, 30, 30)).isEqualTo("30 minutes")
    }

    @Test
    fun `diagnostics counts`() {
        assertThat(count(R.plurals.diagnostics_database_value, 1, "1 MB", 1)).isEqualTo("1 MB, 1 row")
        assertThat(count(R.plurals.diagnostics_database_value, 2, "1 MB", 2)).isEqualTo("1 MB, 2 rows")
        assertThat(count(R.plurals.diagnostics_times, 2, 2)).isEqualTo("2 times")
        assertThat(count(R.plurals.diagnostics_opens_value, 1, "1.2 s", 0, 1))
            .isEqualTo("The last took 1.2 s. 0 of the last 1 failed.")
        assertThat(count(R.plurals.diagnostics_opens_failed_value, 3, "1.2 s", 1, 3))
            .isEqualTo("The last failed after 1.2 s. 1 of the last 3 failed.")
    }

    @Test
    fun `more booked on a series link`() {
        assertThat(count(R.plurals.rec_series_next_more, 1, "Fri 9:00", 1)).isEqualTo("Next records Fri 9:00 · +1 more")
        assertThat(count(R.plurals.rec_series_next_more, 2, "Fri 9:00", 2)).isEqualTo("Next records Fri 9:00 · +2 more")
    }
}
