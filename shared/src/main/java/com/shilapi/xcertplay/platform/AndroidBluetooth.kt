package com.shilapi.xcertplay.platform

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context

/** Shared Bluetooth adapter lookup handling firmwares where BluetoothManager returns null. */
object AndroidBluetooth {
    fun adapter(context: Context): BluetoothAdapter? =
        runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter }.getOrNull()
            ?: runCatching {
                @Suppress("DEPRECATION")
                BluetoothAdapter.getDefaultAdapter()
            }.getOrNull()
}
