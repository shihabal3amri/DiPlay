package com.shilapi.xcertplay.platform

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 33], manifest = Config.NONE)
class SharedPlatformHelpersTest {
    @Test fun bluetoothAdapterFallsBackWhenManagerAdapterIsNull() {
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(BluetoothManager::class.java)
        val original = ReflectionHelpers.getField<BluetoothAdapter?>(manager, "mAdapter")
        try {
            ReflectionHelpers.setField(manager, "mAdapter", null)
            val fallback = AndroidBluetooth.adapter(context)
            assertNotNull(fallback)
            assertSame(BluetoothAdapter.getDefaultAdapter(), fallback)
        } finally {
            ReflectionHelpers.setField(manager, "mAdapter", original)
        }
    }

    @Test fun broadcastReceiverRegistersAndReceivesOnOldAndNewAndroid() {
        val context = RuntimeEnvironment.getApplication()
        val received = AtomicInteger()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                received.incrementAndGet()
            }
        }
        val filter = IntentFilter("com.shilapi.xcertplay.TEST_SHARED_RECEIVER")
        BroadcastReceivers.register(context, receiver, filter, exported = false)
        try {
            context.sendBroadcast(Intent("com.shilapi.xcertplay.TEST_SHARED_RECEIVER").setPackage(context.packageName))
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(1, received.get())
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    @Test fun systemPropertiesReturnsFallbackWhenPropertyIsAbsent() {
        assertEquals("", AndroidSystemProperties.get("ro.diplay.nonexistent.test.prop"))
        assertEquals("fallback", AndroidSystemProperties.get("ro.diplay.nonexistent.test.prop", "fallback"))
        assertNull(AndroidSystemProperties.getOrNull("ro.diplay.nonexistent.test.prop"))
    }
}
