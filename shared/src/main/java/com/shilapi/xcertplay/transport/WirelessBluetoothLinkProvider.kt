package com.shilapi.xcertplay.transport

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Bluetooth link of a head unit whose phone connection runs on the maker's own Bluetooth
 * module, where Android's adapter is off or reaches no phone. It only carries the bytes of the
 * iAP2 channel that starts wireless CarPlay; authentication and everything after it stay here.
 *
 * All calls block and belong on a worker thread. They throw [IOException] with the cause.
 */
interface WirelessBluetoothLinkProvider {
    data class Phone(val address: String, val name: String?)

    /** One open iAP2 channel. [close] must also end a [input] read that is waiting. */
    interface Link : Closeable {
        val input: InputStream
        val output: OutputStream
    }

    /** The head unit's own Bluetooth address. */
    fun localAddress(): String

    /** The iPhones this head unit can reach now. */
    fun phones(): List<Phone>

    fun open(phone: Phone): Link
}

internal object WirelessBluetoothLinkOpener {
    /** The iPhone the driver chose, or the only one there is. */
    fun choose(phones: List<WirelessBluetoothLinkProvider.Phone>, chosen: String?): WirelessBluetoothLinkProvider.Phone =
        when {
            chosen != null -> phones.firstOrNull { it.address.equals(chosen, ignoreCase = true) }
                ?: throw IOException("The selected iPhone is not connected to the car's Bluetooth")
            phones.isEmpty() -> throw IOException("No iPhone is connected to the car's Bluetooth")
            else -> phones.singleOrNull()
                ?: throw IOException("More than one iPhone is connected to the car's Bluetooth; choose one in DiPlay")
        }

    /**
     * Opens the link, or returns null once [cancelled]. A link that arrives after the timeout or
     * the cancellation is closed, so an abandoned attempt never keeps the iPhone's channel.
     */
    fun open(
        provider: WirelessBluetoothLinkProvider,
        phone: WirelessBluetoothLinkProvider.Phone,
        timeoutMillis: Long,
        cancelled: () -> Boolean,
    ): WirelessBluetoothLinkProvider.Link? {
        val lock = Any()
        val done = CountDownLatch(1)
        var abandoned = false
        var outcome: Result<WirelessBluetoothLinkProvider.Link>? = null
        Thread({
            val result = runCatching { provider.open(phone) }
            val late = synchronized(lock) {
                if (!abandoned) outcome = result
                abandoned
            }
            if (late) result.getOrNull()?.let { runCatching { it.close() } }
            done.countDown()
        }, "diplay-bluetooth-link-open").apply { isDaemon = true; start() }

        fun abandon() {
            val arrived = synchronized(lock) { abandoned = true; outcome }
            arrived?.getOrNull()?.let { runCatching { it.close() } }
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        try {
            while (!done.await(POLL_MILLIS, TimeUnit.MILLISECONDS)) {
                if (cancelled()) { abandon(); return null }
                if (System.nanoTime() - deadline >= 0) {
                    abandon()
                    throw IOException("The car's Bluetooth did not open the iPhone channel within ${timeoutMillis}ms")
                }
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            abandon()
            throw IOException("Interrupted while the car's Bluetooth opened the iPhone channel", error)
        }
        if (cancelled()) { abandon(); return null }
        val result = synchronized(lock) { checkNotNull(outcome) }
        return result.getOrElse { error ->
            throw error as? IOException ?: IOException("The car's Bluetooth could not open the iPhone channel", error)
        }
    }

    private const val POLL_MILLIS = 100L
}
