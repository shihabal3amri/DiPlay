package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.Looper
import com.shilapi.xcertplay.airplay.*
import com.shilapi.xcertplay.mfi.MfiAuthenticator
import com.shilapi.xcertplay.mfi.MfiCertificateType
import com.shilapi.xcertplay.network.*
import com.shilapi.xcertplay.orchestration.*
import com.shilapi.xcertplay.transport.BluetoothRadioCheck
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import com.shilapi.xcertplay.transport.WirelessBluetoothLinkProvider
import com.shilapi.xcertplay.transport.WirelessBluetoothLinkProvider.Phone
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

/** A wireless start on a head unit whose Android Bluetooth is off, with and without the car's own link. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class WirelessBluetoothLinkStartTest {
    private val failures = CopyOnWriteArrayList<CarPlayStatus.Failed>()
    private val statuses = CopyOnWriteArrayList<CarPlayStatus>()
    private val logs = CopyOnWriteArrayList<String>()
    private lateinit var controller: CarPlayController
    private var hotspotStarts = 0
    private var attached: AirPlayConfig? = null

    @After fun tearDown() {
        controller.close()
        assertTrue(controller.awaitClosed(5_000))
    }

    /** The car's Bluetooth with an iPhone that reads the first bytes and then ends the channel. */
    private class FakeCar(
        private val phones: List<Phone> = listOf(Phone("AA:BB:CC:00:00:01", "iPhone")),
        private val address: String = "AA:BB:CC:00:00:FF",
    ) : WirelessBluetoothLinkProvider {
        val opened = CopyOnWriteArrayList<Phone>()
        val received = ByteArrayOutputStream()
        val closed = CountDownLatch(1)
        private val ended = CountDownLatch(1)
        override fun localAddress() = address
        override fun phones() = phones
        override fun open(phone: Phone): WirelessBluetoothLinkProvider.Link {
            opened += phone
            return object : WirelessBluetoothLinkProvider.Link {
                override val input = object : InputStream() {
                    override fun read(): Int { ended.await(); return -1 }
                    override fun read(b: ByteArray, off: Int, len: Int) = read()
                }
                override val output = object : OutputStream() {
                    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        synchronized(received) { received.write(b, off, len) }
                        ended.countDown()
                    }
                }
                override fun close() { ended.countDown(); closed.countDown() }
            }
        }
    }

    private fun start(car: WirelessBluetoothLinkProvider?, chosen: String? = null) {
        val app = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean = false
        }
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setState(BluetoothAdapter.STATE_OFF)
        controller = CarPlayController(app, CarPlayRuntimeConfig(mfiTarget = MfiTarget.LOCAL,
            transport = CarPlayTransport.WIRELESS, wirelessHotspotMode = WirelessHotspotMode.LOCAL_ONLY_HOTSPOT,
            identification = Iap2IdentificationConfig(name = "test", modelIdentifier = "test", manufacturer = "test",
                serialNumber = "test", firmwareVersion = "1", hardwareVersion = "1", carPlayUsbInterfaceNumber = 3),
            wirelessBluetoothDeviceAddress = chosen),
            AirPlayConfig("test", "test", "", "1", AirPlayDisplayConfig(800, 480)),
            AirPlayIdentity(ByteArray(32), ByteArray(32), "test"), PairingStore(),
            object : AirPlaySessionListener { override fun onDebugLog(message: String) { logs += message } },
            object : AirPlayMediaHandler {},
            { statuses += it; if (it is CarPlayStatus.Failed) failures += it },
            bluetoothLinkProvider = car)
        val phase = controller.javaClass.getDeclaredField("phase").apply { isAccessible = true }
        phase.set(controller, phase.type.enumConstants.single { (it as Enum<*>).name == "WIRELESS" })
        ReflectionHelpers.setField(controller, "mfiSession", MfiSession(object : MfiAuthenticator {
            override val certificateType = MfiCertificateType.MFI
            override fun protocolMajor() = 3
            override fun readCertificate(maximumOutputLength: Int) = ByteArray(1)
            override fun signChallenge(challenge: ByteArray) = challenge
        }, null))
        val loopback = InetAddress.getByName("127.0.0.1")
        val vpn = mock(CarPlayVpnService::class.java) { call ->
            when (call.method.name) {
                "attachWireless" -> {
                    attached = call.arguments.filterIsInstance<AirPlayConfig>().single()
                    CarPlayVpnService.AttachResult.Started
                }
                "servedAddresses" -> listOf(loopback)
                "boundPort" -> 7000
                else -> RETURNS_DEFAULTS.answer(call)
            }
        }
        ReflectionHelpers.setField(controller, "vpnService", vpn)
        val info = hotspotInfo(loopback)
        // Everything but the Bluetooth part of the start is replaced: hotspot, AirPlay listener, discovery.
        mockConstruction(LocalOnlyHotspotManager::class.java) { hotspot, _ ->
            doAnswer { hotspotStarts++; info }.`when`(hotspot).start(anyLong())
            doReturn("association=unknown").`when`(hotspot).connectionDiagnosticSnapshot()
        }.use {
            mockConstruction(CarPlayBonjour::class.java) { bonjour, _ ->
                doReturn("bonjour=test").`when`(bonjour).diagnosticSnapshot()
            }.use {
                controller.javaClass.getDeclaredMethod("runWireless", Int::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(controller, 0)
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun hotspotInfo(host: InetAddress) = WirelessHotspotInfo(ssid = "test", passphrase = "testtest",
        security = Iap2WirelessSecurity.entries.first { it.name.contains("WPA") }, channel = 36, frequencyMHz = 5180, bssid = null,
        interfaceName = "lo", hostAddress = host, bandLabel = "5 GHz", backend = WirelessHotspotBackend.LOCAL_ONLY_HOTSPOT)

    @Test fun theStartRunsOverTheCarsLinkWhileAndroidsBluetoothIsOff() {
        val car = FakeCar()
        start(car)
        assertEquals(listOf("iPhone"), car.opened.map { it.name })
        assertEquals("AA:BB:CC:00:00:FF", attached?.btMac)
        // The iAP2 detection marker: the first thing an accessory says to an iPhone.
        val first = synchronized(car.received) { car.received.toByteArray() }
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x55, 0x02, 0x00, 0xEE.toByte(), 0x10), first.copyOf(6))
        assertTrue(statuses.toString(), CarPlayStatus.RunningWireless in statuses || failures.isNotEmpty())
        assertFalse(failures.any { it.message.contains(BluetoothRadioCheck.RADIO_OFF_MARK) })
        // The iPhone ended the channel, so the attempt ended, and it let go of the car's Bluetooth.
        assertTrue(car.closed.await(5, TimeUnit.SECONDS))
        assertFalse("an address reached the log", logs.any { it.contains("AA:BB:CC") })
    }

    @Test fun withoutTheLinkARadioThatIsOffStillStopsTheStart() {
        start(null)
        assertEquals(BluetoothRadioCheck.RADIO_OFF, failures.single().message)
        assertEquals(0, hotspotStarts)
    }

    @Test fun withoutTheChosenIphoneTheWifiIsLeftAlone() {
        val car = FakeCar()
        start(car, chosen = "AA:BB:CC:00:00:02")
        assertEquals(1, failures.size)
        assertEquals(0, hotspotStarts)
        assertTrue(car.opened.isEmpty())
    }

    @Test fun aPlaceholderAddressStopsTheStart() {
        val car = FakeCar(address = "02:00:00:00:00:00")
        start(car)
        assertEquals(1, failures.size)
        assertEquals(0, hotspotStarts)
        assertTrue(car.opened.isEmpty())
    }

    @Test fun aLinkThatCannotOpenIsOneFailedAttempt() {
        val car = object : WirelessBluetoothLinkProvider by FakeCar() {
            override fun open(phone: Phone): WirelessBluetoothLinkProvider.Link = throw IOException("channel refused")
        }
        start(car)
        assertEquals("channel refused", failures.single().message)
        assertEquals(1, hotspotStarts)
    }
}
