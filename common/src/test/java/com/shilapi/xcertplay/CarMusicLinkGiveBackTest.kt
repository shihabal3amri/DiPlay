package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Looper
import android.os.Process
import com.shilapi.xcertplay.hud.CarMusicLinkDrop
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowProcess

/** The ways out of DiPlay give back the car's Bluetooth music setting a session turned off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class CarMusicLinkGiveBackTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun swipingDiPlayAwayGivesTheSettingBackWithinTheCall() {
        val service = Robolectric.buildService(DiPlaySessionService::class.java).create()
        val sink = CarMusicSink.heldBySession(app)
        // BYD's recents ends the process about 10 ms later: no message is handled after this call.
        service.get().onTaskRemoved(null)
        assertEquals(listOf("setPriority 100"), sink.calls)
    }
}

/** Stands in for the car's A2DP sink. Public, because DiPlay calls the members by reflection. */
class CarMusicSink private constructor() : BluetoothProfile {
    private var priority = 100
    private var on = true
    val calls = mutableListOf<String>()

    fun getPriority(device: BluetoothDevice): Int = if (on) priority else 0
    fun setPriority(device: BluetoothDevice, value: Int): Boolean {
        calls += "setPriority $value" + if (ShadowProcess.wasKilled(Process.myPid())) " too late" else ""
        if (on) priority = value
        return on
    }
    override fun getConnectedDevices(): List<BluetoothDevice> = emptyList()
    override fun getDevicesMatchingConnectionStates(states: IntArray?): List<BluetoothDevice> = emptyList()
    override fun getConnectionState(device: BluetoothDevice?): Int = BluetoothProfile.STATE_DISCONNECTED

    fun bluetooth(on: Boolean) {
        this.on = on
        val adapter = shadowOf(BluetoothAdapter.getDefaultAdapter())
        adapter.setEnabled(on)
        if (on) adapter.setProfileProxy(11, this) // BluetoothProfile.A2DP_SINK
    }

    companion object {
        /** The car's sink with the setting turned off by a CarPlay session, which the returned sink owns. */
        fun heldBySession(context: Context): CarMusicSink {
            val sink = CarMusicSink()
            sink.bluetooth(on = true)
            CarMusicLinkDrop.start(context, sink, enabled = true, carBluetoothAudio = false,
                address = "00:11:22:33:44:55", stillActive = { true }) {}
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("setPriority 0"), sink.calls)
            sink.calls.clear()
            return sink
        }
    }
}
