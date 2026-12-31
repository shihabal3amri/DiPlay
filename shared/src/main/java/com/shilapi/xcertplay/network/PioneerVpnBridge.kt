package com.shilapi.xcertplay.network

import android.os.ParcelFileDescriptor
import android.util.Log
import com.shilapi.xcertplay.transport.EthernetIpv6Codec
import com.shilapi.xcertplay.transport.NcmUsbBridge
import java.io.Closeable
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/**
 * Moves IPv6 packets between an Android VpnService tun and the iPhone NCM Ethernet link.
 *
 * NCM carries Ethernet frames while the tun is a layer-3 device, so this bridge strips and
 * restores the Ethernet II header. Link-local neighbor discovery stays in the Android kernel,
 * mirroring LIVI's reliance on the host kernel for NDP on its TAP interface.
 */
internal class PioneerVpnBridge(
    private val ncm: NcmUsbBridge,
    private val tun: ParcelFileDescriptor,
    private val hostMac: ByteArray,
    private val onDiagnostic: (String) -> Unit = {},
    private val neighborAddress: ByteArray,
    private val onError: (Throwable) -> Unit,
) : Closeable {
    init {
        require(hostMac.size == EthernetIpv6Codec.MAC_BYTES) { "hostMac must be 6 bytes" }
    }

    private val running = AtomicBoolean(false)
    private var nativeHandle = 0L
    private val nativePackets get() = com.shilapi.xcertplay.pioneer.PioneerVpnPacketNative
    private lateinit var ncmToTunThread: Thread
    private lateinit var tunToNcmThread: Thread

    fun start() {
        check(running.compareAndSet(false, true)) { "bridge is already started" }
        try {
            run {
                com.shilapi.xcertplay.pioneer.PioneerConnectionTasks.update("buffers", "RUNNING")
                nativeHandle = nativePackets.create(tun.fd, hostMac, neighborAddress)
                check(nativeHandle != 0L) { "VPN native packet context unavailable; no fallback" }
                check(nativePackets.prepareUsbContext(
                    nativeHandle, ncm.usbFd, ncm.inEndpointAddress, ncm.outEndpointAddress,
                ) == 0) { "VPN native USBFS context initialization failed" }
                val ownerSession = com.shilapi.xcertplay.pioneer.PioneerWiredSession.sessionId
                val snapshot = {
                    synchronized(this) {
                        check(nativeHandle != 0L && com.shilapi.xcertplay.pioneer.PioneerWiredSession.isCurrent(ownerSession)) {
                            "VPN native session already closed"
                        }
                        nativePackets.snapshotJson(nativeHandle)
                    }
                }
                publishActiveSnapshot(snapshot)
                com.shilapi.xcertplay.pioneer.PioneerDebugRuntime.vpnNativeSnapshot = snapshot
                com.shilapi.xcertplay.pioneer.PioneerDebugRuntime.vpnEnableBatching = {
                    synchronized(this) {
                        nativeHandle != 0L && com.shilapi.xcertplay.pioneer.PioneerWiredSession.isCurrent(ownerSession) &&
                            nativePackets.enableBatching(nativeHandle) == 0
                    }
                }
                diagnostic("VPN_DATAPATH native USB receiveRequests=4 sendRequests=2 batchPackets=8; no batch wait")
            }
            ncmToTunThread = Thread({
                runNativeUrbReceiver()
            }, "ncm-ipv6-in").apply { isDaemon = true }
            tunToNcmThread = Thread({
                runNativeUrbSender()
            }, "ncm-ipv6-out").apply { isDaemon = true }
            ncmToTunThread.start()
            tunToNcmThread.start()
        } catch (error: Throwable) {
            runCatching { close() }.onFailure(error::addSuppressed)
            throw error
        }
    }

    @Synchronized override fun close() {
        if (!running.getAndSet(false) && nativeHandle == 0L) return
        publishActiveSnapshot(null)
        com.shilapi.xcertplay.pioneer.PioneerDebugRuntime.vpnNativeSnapshot = null
        com.shilapi.xcertplay.pioneer.PioneerDebugRuntime.vpnEnableBatching = null
        if (nativeHandle != 0L) nativePackets.stop(nativeHandle)
        // Native workers must cancel/reap their URBs while the shared USB FD is still open.
        if (nativeHandle != 0L) {
            if (::ncmToTunThread.isInitialized) join(ncmToTunThread)
            if (::tunToNcmThread.isInitialized) join(tunToNcmThread)
            check((!::ncmToTunThread.isInitialized || !ncmToTunThread.isAlive) &&
                (!::tunToNcmThread.isInitialized || !tunToNcmThread.isAlive)) { "VPN URBs did not quiesce; USB context retained" }
        }
        ncm.close()
        if (nativeHandle != 0L) nativePackets.close(nativeHandle)
        nativeHandle = 0L
        tun.close()
    }

    private fun runNativeUrbReceiver() {
        try {
            val result = nativePackets.runUsbReceiver(
                nativeHandle,
                ncm.usbFd,
                ncm.inEndpointAddress,
                ncm.outEndpointAddress,
                com.shilapi.xcertplay.pioneer.PioneerVpnIoPolicy.RECEIVE_REQUESTS,
            )
            if (running.get() && result < 0) {
                onError(IOException("VPN_NATIVE_URB_RX_FAILED rc=$result"))
            }
        } catch (error: Exception) { if (running.get()) onError(error) }
    }

    private fun runNativeUrbSender() {
        try {
            // Idempotent promotion only: startup must never overwrite a concurrent
            // first-frame callback by lowering its already-enabled batch limit.
            if (com.shilapi.xcertplay.pioneer.PioneerWiredSession.current?.firstFrame == true)
                check(nativePackets.enableBatching(nativeHandle) == 0)
            val result = nativePackets.runUsbSender(
                nativeHandle,
                ncm.usbFd,
                ncm.outEndpointAddress,
                com.shilapi.xcertplay.pioneer.PioneerVpnIoPolicy.SEND_REQUESTS,
            )
            if (running.get() && result < 0) {
                onError(IOException("VPN_NATIVE_URB_TX_FAILED rc=$result"))
            }
        } catch (error: Exception) { if (running.get()) onError(error) }
    }

    private fun join(thread: Thread) {
        if (thread === Thread.currentThread()) return
        try {
            thread.join(JOIN_TIMEOUT_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (thread.isAlive) thread.interrupt()
    }

    private fun diagnostic(message: String) {
        Log.i(TAG, message)
        runCatching { onDiagnostic(message) }
    }

    companion object {
        @Synchronized fun prepare() {
            com.shilapi.xcertplay.pioneer.PioneerConnectionTasks.update("components", "RUNNING")
            com.shilapi.xcertplay.pioneer.PioneerVpnPacketNative.prepare()
            com.shilapi.xcertplay.pioneer.PioneerConnectionTasks.update("components", "COMPLETE")
        }
        @Volatile
        var activeSnapshot: (() -> org.json.JSONObject)? = null
            private set

        private fun publishActiveSnapshot(snapshot: (() -> org.json.JSONObject)?) {
            activeSnapshot = snapshot
        }

        internal fun requireCompleteWrite(result: NcmUsbBridge.WriteResult) {
            if (!result.completed) throw IOException("VPN_NCM_WRITE_FAILED failure=${result.failure} " +
                "transferred=${result.transferred} expected=${result.expected}; delivery unconfirmed, reconnect required")
        }

        const val TAG = "xcertplay-usb"
        const val READ_TIMEOUT_MILLIS = 1_000L
        const val WRITE_TIMEOUT_MILLIS = 2_000
        const val TUN_READ_BYTES = 4_096
        const val ZERO_READ_BACKOFF_NANOS = 1_000_000L
        const val JOIN_TIMEOUT_MILLIS = 2_000L
    }
}
