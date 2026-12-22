package com.shilapi.xcertplay.transport

import android.content.ComponentName
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Settings
import com.shilapi.xcertplay.transport.WirelessBluetoothLinkProvider.Phone
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class WirelessBluetoothLinkServiceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val component = ComponentName("car.link", "car.link.LinkService")
    private val worker = Executors.newSingleThreadExecutor()
    private var version = 1
    private var channel: () -> ParcelFileDescriptor? = { null }

    private val car = object : IWirelessBluetoothLink.Stub() {
        override fun version() = this@WirelessBluetoothLinkServiceTest.version
        override fun localAddress() = "AA:BB:CC:00:00:FF"
        override fun phoneAddresses() = arrayOf("AA:BB:CC:00:00:01", "AA:BB:CC:00:00:02")
        override fun phoneName(address: String) = if (address.endsWith("1")) "iPhone" else null
        override fun open(address: String) = channel()
    }

    @Before fun setUp() = shadowOf(app).setComponentNameAndServiceForBindService(component, car)
    @After fun tearDown() { worker.shutdownNow() }

    /** Runs on a worker, as DiPlay does, while the main looper delivers the connection. */
    private fun <T> onWorker(action: () -> T): T {
        val future = worker.submit(Callable(action))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!future.isDone && System.nanoTime() < deadline) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        try { return future.get(1, TimeUnit.SECONDS) } catch (error: ExecutionException) { throw error.cause!! }
    }
    private fun service(timeout: Long = 5_000) = WirelessBluetoothLinkService(app, component, timeout)
    private fun bindings() = shadowOf(app).boundServiceConnections.size

    @Test fun onlyTheGlobalSettingTurnsItOn() {
        assertNull(WirelessBluetoothLinkService.configured(app))
        for (value in listOf("", "no component")) {
            Settings.Global.putString(app.contentResolver, WirelessBluetoothLinkService.SETTING, value)
            assertNull(WirelessBluetoothLinkService.configured(app))
        }
        Settings.Global.putString(app.contentResolver, WirelessBluetoothLinkService.SETTING, component.flattenToString())
        assertEquals("AA:BB:CC:00:00:FF", onWorker { WirelessBluetoothLinkService.configured(app)!!.localAddress() })
    }

    @Test fun phonesAreReadAndTheBindingIsReleased() {
        assertEquals(listOf(Phone("AA:BB:CC:00:00:01", "iPhone"), Phone("AA:BB:CC:00:00:02", null)), onWorker { service().phones() })
        assertEquals(0, bindings())
    }

    @Test fun theBindingLastsAsLongAsTheChannel() {
        val pipe = ParcelFileDescriptor.createPipe()
        ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { it.write(byteArrayOf(1, 2, 3)) }
        channel = { pipe[0] }
        val link = onWorker { service().open(Phone("AA:BB:CC:00:00:01", null)) }
        assertEquals(1, bindings())
        assertArrayEquals(byteArrayOf(1, 2, 3), link.input.readBytes())
        link.close()
        link.close()
        assertEquals(0, bindings())
        assertFalse(pipe[0].fileDescriptor.valid())
    }

    @Test fun everyFailureIsAnIOExceptionAndReleasesTheBinding() {
        val phone = Phone("AA:BB:CC:00:00:01", null)
        assertThrows(IOException::class.java) { onWorker { service().open(phone) } } // no channel
        channel = { throw SecurityException("not allowed") }
        assertThrows(IOException::class.java) { onWorker { service().open(phone) } }
        version = 2
        assertThrows(IOException::class.java) { onWorker { service().phones() } }
        shadowOf(app).declareComponentUnbindable(component)
        assertThrows(IOException::class.java) { onWorker { service(200).phones() } }
        assertEquals(0, bindings())
    }
}
