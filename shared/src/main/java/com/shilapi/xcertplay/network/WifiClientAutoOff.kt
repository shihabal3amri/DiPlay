// SPDX-License-Identifier: AGPL-3.0-only
package com.shilapi.xcertplay.network

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log

/**
 * Optional companion to the automatic car hotspot: after the hotspot is up, turn the Wi-Fi client
 * (station) off so the single radio stops leaving the CarPlay channel for network searches.
 *
 * Order matters: starting tethering may need Wi-Fi, so this runs only after
 * [CarHotspotTethering.enable] returned READY. It remembers whether DiPlay actually turned Wi-Fi
 * off. Restoring puts Wi-Fi back only when that record exists and never enables a client that was
 * already off. Safe no-op without WifiManager or permission.
 */
object WifiClientAutoOff {
    private const val PREFS = "diplay_car_hotspot"
    private const val KEY_TURNED_OFF = "wifi_client_off_by_diplay"
    private const val TAG = "DiPlay-WifiOff"
    private const val WAIT_MILLIS = 1_500L

    fun turnedOffByUs(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_TURNED_OFF, false)

    /** Read-only evidence for the report: whether Wi-Fi is on and whether DiPlay changed it. */
    fun report(context: Context): String {
        val app = context.applicationContext
        val wifi = runCatching { app.getSystemService(WifiManager::class.java)?.isWifiEnabled }.getOrNull()
        fun global(key: String): Int = runCatching {
            Settings.Global.getInt(app.contentResolver, key, 0)
        }.getOrDefault(-1)
        return "Car WiFi client: enabled=$wifi turnedOffByDiPlay=${turnedOffByUs(app)} " +
            "wifiOffByPower=${global("wifi_off_by_power")} apOffByPower=${global("ap_off_by_power")} " +
            "wifiPowerMode=${global("wifi_power_mode")}"
    }

    /**
     * Called after [CarHotspotTethering.enable] returned READY. Returns true when it changed Wi-Fi.
     * If the framework re-enabled Wi-Fi while starting tethering, this turns it off again and
     * records the change for a later restore. Does nothing unless both automatic hotspot options
     * are on, or when Wi-Fi was already off.
     */
    @Synchronized
    fun disableAfterHotspot(context: Context, log: (String) -> Unit = { Log.i(TAG, it) }): Boolean {
        val app = context.applicationContext
        if (!CarHotspotSettings.enabled(app) || !CarHotspotSettings.autoDisableWifiClient(app)) return false
        val wifi = app.getSystemService(WifiManager::class.java) ?: return false
        val before = wifi.isWifiEnabled
        if (!before) {
            log("Wi-Fi client after hotspot: already off")
            return false
        }
        val changed = runCatching { wifi.setWifiEnabled(false) }.onFailure {
            log("Wi-Fi client off after hotspot failed: ${it.javaClass.simpleName}")
        }.getOrDefault(false)
        if (!changed) return false
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_TURNED_OFF, true).apply()
        log("Wi-Fi client turned off after automatic car hotspot")
        // Let the framework settle so the next logic/run sees the final state (startTethering may
        // itself have just brought Wi-Fi up); do not hold the hotspot startup indefinitely.
        val deadline = SystemClock.elapsedRealtime() + WAIT_MILLIS
        while (wifi.isWifiEnabled && SystemClock.elapsedRealtime() < deadline) {
            runCatching { Thread.sleep(25) }
        }
        log("Wi-Fi client after hotspot: before=$before after=${wifi.isWifiEnabled}")
        return true
    }

    /** Restores Wi-Fi only when DiPlay was the one that turned it off. */
    @Synchronized
    fun restoreIfWeTurnedItOff(context: Context, log: (String) -> Unit = { Log.i(TAG, it) }): Boolean {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_TURNED_OFF, false)) return false
        val wifi = app.getSystemService(WifiManager::class.java) ?: return false
        if (!wifi.isWifiEnabled) {
            val restored = runCatching { wifi.setWifiEnabled(true) }.onFailure {
                log("Wi-Fi client restore failed: ${it.javaClass.simpleName}")
            }.getOrDefault(false)
            if (!restored) return false
            log("Wi-Fi client restored after automatic car hotspot")
        }
        prefs.edit().remove(KEY_TURNED_OFF).apply()
        return true
    }
}
