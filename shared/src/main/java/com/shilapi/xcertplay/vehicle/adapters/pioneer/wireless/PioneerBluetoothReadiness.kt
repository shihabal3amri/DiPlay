package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.os.SystemClock
import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One attempt. The observer hands ownership to the connection worker after AP preparation. */
internal class PioneerBluetoothReadiness(
    private val log: (String) -> Unit,
    private val cancelled: () -> Boolean,
) {
    private val snapshot = PioneerBluetoothSnapshot()
    val adapter by lazy { PioneerAdapter().apply { initialize() } }
    private val stability = Stability()

    enum class ProfileKind { HFP_ONLY, A2DP_ONLY, BOTH }

    /** Keep time, never a device object or permission to write. Every use requires a fresh sample. */
    internal class Stability {
        private var last: PioneerBluetoothSnapshot.ConnectedPhone? = null
        private var firstQualifiedAt = 0L
        private var stableSince = 0L
        private var lastAt = 0L

        fun reset() { last = null }

        fun observe(phone: PioneerBluetoothSnapshot.ConnectedPhone?, now: Long): ProfileKind? {
            if (phone == null || phone.profiles < 0 || phone.profiles and AUDIO_MASK == 0) {
                reset()
                return null
            }
            val previous = last
            if (previous?.device != phone.device || now - lastAt !in 0L..PROFILE_STABLE_MILLIS) {
                firstQualifiedAt = now
                stableSince = now
            } else if (previous.profiles != phone.profiles) {
                stableSince = now
            }
            last = phone
            lastAt = now
            if (now - stableSince < PROFILE_STABLE_MILLIS) return null
            val audio = phone.profiles and AUDIO_MASK
            if (audio == AUDIO_MASK) return ProfileKind.BOTH
            if (now - firstQualifiedAt < PREFER_BOTH_MILLIS) return null
            return if (audio == HFP) ProfileKind.HFP_ONLY else ProfileKind.A2DP_ONLY
        }
    }

    private data class Sample(val phone: PioneerBluetoothSnapshot.ConnectedPhone, val device: PairedDevice)

    private fun checkActive() {
        if (cancelled() || Thread.currentThread().isInterrupted)
            throw InterruptedIOException("Vehicle Bluetooth readiness cancelled")
    }

    private fun sample(address: String?): Sample? {
        checkActive()
        // Stay passive until the OEM really has a phone profile. Re-resolve both handles every time.
        val phone = snapshot.connectedPhone(address) ?: return null
        checkActive()
        val device = adapter.paired().singleOrNull {
            it.handle == phone.device.handle && PioneerBlueforceNative.sameAddress(it.address, phone.device.address)
        } ?: return null
        if (!adapter.isConnected(device) || adapter.query("isConnecting") != false) return null
        return Sample(phone, device)
    }

    /** Read-only. No root operations, lease changes, serial callbacks or profile writes. */
    fun observeDuringHotspot(target: String?, finished: CountDownLatch) {
        PioneerBlueforceNative.verifyRuntime()
        val start = SystemClock.elapsedRealtime()
        var samples = 0
        var ready: ProfileKind? = null
        while (finished.count != 0L && !cancelled()) {
            val sample = sample(target)
            ready = stability.observe(sample?.phone, SystemClock.elapsedRealtime())
            samples++
            if (finished.await(OBSERVE_INTERVAL_MILLIS, TimeUnit.MILLISECONDS)) break
        }
        log("CAMRY_TIMING task=bluetooth_observe elapsedMs=${SystemClock.elapsedRealtime()-start} samples=$samples ready=$ready")
    }

    fun invalidate() = stability.reset()

    fun awaitStable(address: String, timeoutMillis: Long = SETTLE_TIMEOUT_MILLIS): PairedDevice {
        val start = SystemClock.elapsedRealtime()
        var polls = 0
        while (true) {
            checkActive()
            val sample = try {
                sample(address)
            } catch (error: InterruptedException) {
                throw error
            } catch (error: IllegalStateException) {
                if (polls == 0) log("Vehicle Bluetooth state unavailable: ${error.javaClass.simpleName}")
                null
            }
            checkActive()
            val now = SystemClock.elapsedRealtime()
            polls++
            val kind = stability.observe(sample?.phone, now)
            if (sample != null && kind != null) {
                log("CAMRY_TIMING task=bluetooth_stable elapsedMs=${now-start} polls=$polls " +
                    "kind=$kind profiles=${sample.phone.profiles} reused=${polls == 1}")
                return sample.device
            }
            if (now - start >= timeoutMillis) throw failure()
            Thread.sleep(POLL_MILLIS)
        }
    }

    companion object {
        private const val SETTLE_TIMEOUT_MILLIS = 20_000L
        private const val POLL_MILLIS = 250L
        private const val OBSERVE_INTERVAL_MILLIS = 500L
        private const val PROFILE_STABLE_MILLIS = 1_500L
        private const val PREFER_BOTH_MILLIS = 3_000L
        private const val HFP = 1
        private const val A2DP = 2
        private const val AUDIO_MASK = HFP or A2DP

        fun isReady(adapter: PioneerAdapter, device: PairedDevice): Boolean =
            PioneerBluetoothSnapshot().connectedAddress(device.address) != null &&
                runCatching { adapter.isConnected(device) }.getOrDefault(false)

        fun requireConnected(state: Int, connected: Int) {
            if (state != connected) throw failure()
        }

        private fun failure() = WirelessStartupException(WirelessStartupFailure.BLUETOOTH_NOT_CONNECTED,
            "蓝牙未连接，请连接后重试")
    }
}
