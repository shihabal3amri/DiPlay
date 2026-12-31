package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.content.Context
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import java.security.SecureRandom

/** Reuses system credentials, with an app-private backup that survives system AP configuration loss. */
internal object PioneerHotspotConfiguration {
    private val random = SecureRandom()
    private const val PREFERENCES = "pioneer-hotspot-credentials"
    internal data class Credentials(val ssid: String, val passphrase: String)
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private const val SSID_PREFIX = "Camry-"
    private const val LEGACY_SSID_PREFIX = "Camery-"

    internal fun needsSsidMigration(ssid: String?): Boolean = ssid?.startsWith(LEGACY_SSID_PREFIX) == true

    internal fun correctedSsid(ssid: String): String =
        if (needsSsidMigration(ssid)) SSID_PREFIX + ssid.removePrefix(LEGACY_SSID_PREFIX) else ssid

    fun configuredSsid(context: Context, wifi: WifiManager): String? {
        val live = runCatching {
            wifi.javaClass.getMethod("getWifiApConfiguration").invoke(wifi) as? WifiConfiguration
        }.getOrNull()
        if (valid(live)) return correctedSsid(checkNotNull(live).SSID)
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val saved = preferences.getString("ssid", "").orEmpty()
        return saved.takeIf { valid(it, preferences.getString("passphrase", "").orEmpty()) }
            ?.let(::correctedSsid)
    }

    @Synchronized
    fun ensure(context: Context, wifi: WifiManager): WifiConfiguration {
        val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        return ensure(
            read = { wifi.javaClass.getMethod("getWifiApConfiguration").invoke(wifi) as? WifiConfiguration },
            state = { wifi.javaClass.getMethod("getWifiApState").invoke(wifi) as Int },
            write = { config ->
                // Verified firmware enforces CHANGE_WIFI_STATE and persists via WifiApConfigStore.
                wifi.javaClass.getMethod("setWifiApConfiguration", WifiConfiguration::class.java)
                    .invoke(wifi, config) != false
            },
            loadSaved = { Credentials(preferences.getString("ssid", "").orEmpty(),
                preferences.getString("passphrase", "").orEmpty()) },
            save = { credentials ->
                if (preferences.getString("ssid", null) != credentials.ssid ||
                    preferences.getString("passphrase", null) != credentials.passphrase) {
                    // Commit the pair before changing the system AP so retry/power loss won't generate another pair.
                    check(preferences.edit().putString("ssid", credentials.ssid)
                        .putString("passphrase", credentials.passphrase).commit()) {
                        "Could not persist vehicle hotspot credentials"
                    }
                }
            },
        )
    }

    internal fun ensure(
        read: () -> WifiConfiguration?,
        state: () -> Int,
        write: (WifiConfiguration) -> Boolean,
        loadSaved: () -> Credentials? = { null },
        save: (Credentials) -> Unit = {},
    ): WifiConfiguration {
        val current = read()
        if (valid(current)) {
            val configured = checkNotNull(current)
            val ssid = correctedSsid(configured.SSID)
            if (ssid == configured.SSID) {
                // Respect valid changes made in the car settings and synchronize the backup.
                save(Credentials(ssid, configured.preSharedKey))
                return configured
            }
            // A legacy name must be rewritten in the persisted AP configuration. The caller
            // stops a running AP first because the firmware only reloads the name on restart.
            check(state() == 11) { "Stop the vehicle hotspot before correcting its name" }
            val corrected = configuration(ssid, configured.preSharedKey)
            save(Credentials(ssid, configured.preSharedKey))
            check(write(corrected)) { "Vehicle hotspot configuration was rejected" }
            val saved = read()
            check(saved != null && valid(saved) && saved.SSID == corrected.SSID &&
                saved.preSharedKey == corrected.preSharedKey) {
                "Vehicle hotspot configuration could not be confirmed"
            }
            return checkNotNull(saved)
        }
        check(state() == 11) { "Stop the vehicle hotspot before initializing its configuration" }
        val credentials = loadSaved()?.takeIf { valid(it.ssid, it.passphrase) }
            ?.let { Credentials(correctedSsid(it.ssid), it.passphrase) }
            ?: Credentials(SSID_PREFIX + token(4), token(16))
        save(credentials)
        val created = configuration(credentials.ssid, credentials.passphrase)
        check(write(created)) { "Vehicle hotspot configuration was rejected" }
        val saved = read()
        check(saved != null && valid(saved) && saved.SSID == created.SSID && saved.preSharedKey == created.preSharedKey) {
            "Vehicle hotspot configuration could not be confirmed"
        }
        return checkNotNull(saved)
    }

    private fun valid(config: WifiConfiguration?): Boolean {
        val ssid = config?.SSID ?: return false
        val password = config.preSharedKey ?: return false
        return valid(ssid, password)
    }

    private fun valid(ssid: String, password: String): Boolean =
        ssid.isNotBlank() && '\u0000' !in ssid && ssid.toByteArray(Charsets.UTF_8).size <= 32 &&
            password.length in 8..63 && password.all { it.code in 32..126 }

    private fun configuration(ssid: String, passphrase: String) = WifiConfiguration().apply {
        SSID = ssid
        preSharedKey = passphrase
        allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA2_PSK)
        allowedProtocols.set(WifiConfiguration.Protocol.RSN)
        allowedPairwiseCiphers.set(WifiConfiguration.PairwiseCipher.CCMP)
        allowedGroupCiphers.set(WifiConfiguration.GroupCipher.CCMP)
    }

    private fun token(length: Int) = buildString {
        repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
    }
}
