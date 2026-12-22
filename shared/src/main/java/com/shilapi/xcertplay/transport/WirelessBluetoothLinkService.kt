package com.shilapi.xcertplay.transport

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A [WirelessBluetoothLinkProvider] in another app on the head unit. DiPlay uses one only when it
 * is named in the global setting [SETTING], which takes ADB or a system app to write: an installed
 * app cannot offer itself, because the channel carries the car hotspot's password to the iPhone.
 */
class WirelessBluetoothLinkService internal constructor(
    context: Context,
    private val component: ComponentName,
    private val bindTimeoutMillis: Long = BIND_TIMEOUT_MILLIS,
) : WirelessBluetoothLinkProvider {
    private val appContext = context.applicationContext

    override fun localAddress(): String = call { it.localAddress() }
        ?: throw IOException("The car's Bluetooth link reports no address")

    override fun phones(): List<WirelessBluetoothLinkProvider.Phone> = call { link ->
        link.phoneAddresses().orEmpty().map { WirelessBluetoothLinkProvider.Phone(it, link.phoneName(it)) }
    }

    override fun open(phone: WirelessBluetoothLinkProvider.Phone): WirelessBluetoothLinkProvider.Link {
        val binding = Binding()
        try {
            val socket = remote { binding.connect().open(phone.address) }
                ?: throw IOException("The car's Bluetooth link returned no channel")
            // The binding lives as long as the channel, so Android keeps the other app running.
            return SocketLink(socket, binding::close)
        } catch (error: Throwable) {
            binding.close()
            throw error
        }
    }

    private fun <T> call(action: (IWirelessBluetoothLink) -> T): T {
        val binding = Binding()
        try { return remote { action(binding.connect()) } } finally { binding.close() }
    }

    /** What the other app throws, or its death, is a failed attempt and never a crash here. */
    private fun <T> remote(action: () -> T): T = try {
        action()
    } catch (error: IOException) {
        throw error
    } catch (error: Exception) {
        throw IOException("The car's Bluetooth link failed: ${error.message ?: error.javaClass.simpleName}", error)
    }

    private inner class Binding : ServiceConnection {
        private val answered = CountDownLatch(1)
        private val released = AtomicBoolean(false)
        private var requested = false
        @Volatile private var binder: IBinder? = null

        fun connect(): IWirelessBluetoothLink {
            check(Looper.myLooper() != Looper.getMainLooper()) { "The Bluetooth link must not be bound on the main thread" }
            requested = true
            if (!appContext.bindService(Intent(ACTION).setComponent(component), this, Context.BIND_AUTO_CREATE)) {
                throw IOException("The car's Bluetooth link is not installed or refused the connection")
            }
            if (!answered.await(bindTimeoutMillis, TimeUnit.MILLISECONDS)) {
                throw IOException("The car's Bluetooth link did not start")
            }
            val link = IWirelessBluetoothLink.Stub.asInterface(binder)
                ?: throw IOException("The car's Bluetooth link refused the connection")
            val version = link.version()
            if (version != VERSION) throw IOException("The car's Bluetooth link has version $version; DiPlay needs $VERSION")
            return link
        }

        fun close() {
            // A failed bindService still needs its unbind.
            if (requested && released.compareAndSet(false, true)) runCatching { appContext.unbindService(this) }
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) { binder = service; answered.countDown() }
        override fun onServiceDisconnected(name: ComponentName) = Unit // the channel's socket ends with the process
        override fun onBindingDied(name: ComponentName) = answered.countDown()
        override fun onNullBinding(name: ComponentName) = answered.countDown()
    }

    private class SocketLink(
        private val socket: ParcelFileDescriptor,
        private val onClosed: () -> Unit,
    ) : WirelessBluetoothLinkProvider.Link {
        private val closed = AtomicBoolean(false)
        override val input: InputStream = FileInputStream(socket.fileDescriptor)
        override val output: OutputStream = FileOutputStream(socket.fileDescriptor)

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                // Closing a descriptor does not wake a read that is waiting on it; a shutdown does.
                runCatching { Os.shutdown(socket.fileDescriptor, OsConstants.SHUT_RDWR) }
                socket.close()
            } finally {
                onClosed()
            }
        }
    }

    companion object {
        const val ACTION = "com.shihab.diplay.action.WIRELESS_BLUETOOTH_LINK"
        /** Settings.Global: the service as package/class; absent on every head unit that needs none. */
        const val SETTING = "diplay_bluetooth_link"
        const val VERSION = 1
        private const val BIND_TIMEOUT_MILLIS = 5_000L

        /** The link this head unit was set up with, or null: then wireless uses Android's Bluetooth. */
        fun configured(context: Context): WirelessBluetoothLinkService? =
            runCatching { Settings.Global.getString(context.contentResolver, SETTING) }.getOrNull()
                ?.let(ComponentName::unflattenFromString)
                ?.let { WirelessBluetoothLinkService(context, it) }
    }
}
