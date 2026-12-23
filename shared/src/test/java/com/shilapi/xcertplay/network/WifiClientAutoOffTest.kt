package com.shilapi.xcertplay.network

import android.content.Context
import android.net.wifi.WifiManager
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class WifiClientAutoOffTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val wifi: WifiManager get() = context.getSystemService(WifiManager::class.java)

    @Before
    fun setUp() {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        wifi.setWifiEnabled(true)
    }

    @After
    fun tearDown() {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun enableOption() {
        CarHotspotSettings.setEnabled(context, true)
        CarHotspotSettings.setAutoDisableWifiClient(context, true)
    }

    @Test
    fun onlyTurnsWifiOffWhenBothOptionsAreOnAndKeepsTheState() {
        CarHotspotSettings.setEnabled(context, true)
        assertFalse(WifiClientAutoOff.disableAfterHotspot(context))
        assertTrue(wifi.isWifiEnabled)

        CarHotspotSettings.setAutoDisableWifiClient(context, true)
        assertTrue(WifiClientAutoOff.disableAfterHotspot(context))
        assertTrue(WifiClientAutoOff.turnedOffByUs(context))
        assertFalse(wifi.isWifiEnabled)
        assertTrue(WifiClientAutoOff.report(context).contains("turnedOffByDiPlay=true"))
    }

    @Test
    fun restoreOnlyTouchesWifiDiplayTurnedOff() {
        assertFalse(WifiClientAutoOff.restoreIfWeTurnedItOff(context))
        assertTrue(wifi.isWifiEnabled)

        enableOption()
        assertTrue(WifiClientAutoOff.disableAfterHotspot(context))
        assertTrue(WifiClientAutoOff.restoreIfWeTurnedItOff(context))
        assertTrue(wifi.isWifiEnabled)
        assertFalse(WifiClientAutoOff.turnedOffByUs(context))
        assertFalse(WifiClientAutoOff.restoreIfWeTurnedItOff(context))
    }

    @Test
    fun anAlreadyOffWifiClientIsNotRecordedOrTurnedOn() {
        wifi.setWifiEnabled(false)
        enableOption()
        assertFalse(WifiClientAutoOff.disableAfterHotspot(context))
        assertFalse(WifiClientAutoOff.turnedOffByUs(context))
        assertFalse(WifiClientAutoOff.restoreIfWeTurnedItOff(context))
        assertFalse(wifi.isWifiEnabled)
    }

    @Test
    fun turningTheOptionOffRestoresWifi() {
        enableOption()
        assertTrue(WifiClientAutoOff.disableAfterHotspot(context))
        CarHotspotSettings.setAutoDisableWifiClient(context, false)
        assertTrue(wifi.isWifiEnabled)
        assertFalse(WifiClientAutoOff.turnedOffByUs(context))
    }

    @Test
    fun turningAutomaticHotspotOffRestoresWifi() {
        enableOption()
        assertTrue(WifiClientAutoOff.disableAfterHotspot(context))
        CarHotspotSettings.setEnabled(context, false)
        assertTrue(wifi.isWifiEnabled)
        assertFalse(WifiClientAutoOff.turnedOffByUs(context))
    }

    private companion object {
        const val PREFS = "diplay_car_hotspot"
    }
}
