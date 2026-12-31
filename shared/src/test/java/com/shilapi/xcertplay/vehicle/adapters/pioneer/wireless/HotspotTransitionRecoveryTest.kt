package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.net.wifi.WifiManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotTransitionRecoveryTest {
    @Test
    fun modeTransitionIsSettledOnlyAfterApAndWifiHaveReachedStableStates() {
        assertTrue(
            HotspotTransitionRecovery.modeTransitionSettled(
                11,
                interfacePresent = false,
                WifiManager.WIFI_STATE_ENABLED,
            ),
        )
        assertTrue(
            HotspotTransitionRecovery.modeTransitionSettled(
                13,
                interfacePresent = true,
                WifiManager.WIFI_STATE_DISABLED,
            ),
        )
        assertFalse(
            HotspotTransitionRecovery.modeTransitionSettled(
                11,
                interfacePresent = true,
                WifiManager.WIFI_STATE_ENABLED,
            ),
        )
        assertFalse(
            HotspotTransitionRecovery.modeTransitionSettled(
                11,
                interfacePresent = false,
                WifiManager.WIFI_STATE_ENABLING,
            ),
        )
    }

    @Test
    fun staTransitionIsSettledOnlyAfterApIsGoneAndRequestedWifiStateIsRestored() {
        assertTrue(
            HotspotTransitionRecovery.staTransitionSettled(
                11,
                interfacePresent = false,
                WifiManager.WIFI_STATE_ENABLED,
                expectedWifiEnabled = true,
            ),
        )
        assertTrue(
            HotspotTransitionRecovery.staTransitionSettled(
                11,
                interfacePresent = false,
                WifiManager.WIFI_STATE_DISABLED,
                expectedWifiEnabled = false,
            ),
        )
        assertFalse(
            HotspotTransitionRecovery.staTransitionSettled(
                11,
                interfacePresent = false,
                WifiManager.WIFI_STATE_DISABLED,
                expectedWifiEnabled = true,
            ),
        )
        assertFalse(
            HotspotTransitionRecovery.staTransitionSettled(
                13,
                interfacePresent = true,
                WifiManager.WIFI_STATE_ENABLED,
                expectedWifiEnabled = true,
            ),
        )
    }
}
