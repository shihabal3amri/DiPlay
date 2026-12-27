package com.shilapi.xcertplay

import android.content.Context
import android.provider.Settings
import com.shilapi.xcertplay.platform.AndroidBluetooth

internal object DiPlayBluetooth {
    private val MAC_REGEX = Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")

    fun localAddress(context: Context): String? {
        val adapter = runCatching { AndroidBluetooth.adapter(context)?.address }.getOrNull()
        val setting = runCatching { Settings.Secure.getString(context.contentResolver, "bluetooth_address") }.getOrNull()
        return listOfNotNull(adapter, setting).firstOrNull {
            MAC_REGEX.matches(it) &&
                !it.startsWith("02:00:00:00:00:") && it != "00:00:00:00:00:00"
        }
    }
}
