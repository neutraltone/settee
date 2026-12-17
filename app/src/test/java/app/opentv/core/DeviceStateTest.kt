/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * Every Crash Report's `vpn` tag (#848), read from the active network as Android describes it: `yes`
 * through a VPN, `no` without, `unknown` with no network to ask about.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeviceStateTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)

    private fun activeNetworkCarries(vararg transports: Int) {
        val capabilities = ShadowNetworkCapabilities.newInstance()
        transports.forEach { shadowOf(capabilities).addTransportType(it) }
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, capabilities)
    }

    @Test
    fun `a network through a VPN says yes`() {
        activeNetworkCarries(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_VPN)

        assertThat(DeviceState.vpnOf(app)).isEqualTo("yes")
    }

    @Test
    fun `a network without one says no`() {
        activeNetworkCarries(NetworkCapabilities.TRANSPORT_ETHERNET)

        assertThat(DeviceState.vpnOf(app)).isEqualTo("no")
    }

    @Test
    fun `no network at all says unknown`() {
        shadowOf(connectivity).setDefaultNetworkActive(false)
        shadowOf(connectivity).setActiveNetworkInfo(null)

        assertThat(DeviceState.vpnOf(app)).isEqualTo("unknown")
    }
}
