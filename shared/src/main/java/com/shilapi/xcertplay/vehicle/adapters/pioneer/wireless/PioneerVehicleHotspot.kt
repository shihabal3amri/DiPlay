package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessHotspotManager
import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.pioneer.PioneerRootIpc

/** Per-connection handle: closing an old handle cannot close a reused hotspot. */
class PioneerVehicleHotspot(context: Context, private var isCancelled: () -> Boolean,
    private val log: (String) -> Unit, private val reconcileBootHotspot: Boolean = false) : WirelessHotspotManager {
    companion object {
        fun configuredSsid(context: Context): String? {
            val wifi=context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            return PioneerHotspotConfiguration.configuredSsid(context, wifi)
        }
    }
    private val app=context.applicationContext.also { PioneerHotspotRetention.initialize(it) }
    private var delegate=PioneerHotspotRetention.take()?.also {
        it.bindLog(log);it.bindCancellation { isCancelled() }
    }
    private var reused=delegate!=null
    @Volatile private var onTiming: (String, Long, String) -> Unit = { _, _, _ -> }
    @Synchronized fun bindTiming(observer: (String, Long, String) -> Unit) {
        onTiming = observer
        delegate?.bindTiming(observer)
    }
    private var onPreparation: (String) -> Unit = {}
    @Synchronized fun bindPreparation(observer: (String) -> Unit) {
        onPreparation=observer;delegate?.bindPreparation(observer)
    }
    private var closed=false
    private var started=false
    var startMode: String = "unknown"
        private set
    @Synchronized fun bindCancellation(cancelled: () -> Boolean) {
        isCancelled=cancelled
        delegate?.bindCancellation(cancelled)
    }
    @Synchronized fun prewarm() {
        if(!closed && !isCancelled() && !reused) { claimRetained();if(!reused) current().prewarm() }
    }
    private fun claimRetained() {
        if(reused || started) return
        val retained=PioneerHotspotRetention.take() ?: return
        // A previous controller can finish teardown after this handle was prewarmed.
        // Retire only our unexecuted prewarm, then adopt the newly idle AP lease.
        try { delegate?.close() } catch(failure: Exception) {
            try { retained.close() } catch(cleanup: Exception) { failure.addSuppressed(cleanup) }
            throw failure
        }
        retained.bindLog(log);retained.bindCancellation { isCancelled() }
        retained.bindTiming(onTiming);retained.bindPreparation(onPreparation)
        delegate=retained;reused=true
    }
    private fun current(): OwnedPioneerHotspot = delegate ?: OwnedPioneerHotspot(app,{ isCancelled() },log,reconcileBootHotspot).also { it.bindTiming(onTiming);it.bindPreparation(onPreparation);delegate=it }
    @Synchronized override fun start(timeoutMillis: Long): WirelessHotspotInfo {
        check(!closed && !isCancelled()) { "Vehicle hotspot cancelled" }
        check(!started) { "Vehicle hotspot already started" }
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        fun remainingBudget(): Long {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) throw WirelessStartupException(WirelessStartupFailure.HOTSPOT_NOT_READY,
                "Vehicle hotspot preparation timed out", timeoutMillis)
            return remaining
        }
        claimRetained()
        started=true
        if(reused) {
            reused=false
            try {
                return current().resume(remainingBudget()).also { startMode = "retained"; log("Vehicle AP reused; skipped hotspot creation") }
            } catch(failure: Exception) {
                log("Vehicle AP reuse unavailable: ${failure.javaClass.simpleName}")
                current().close();delegate=null
                if (failure is PioneerRootIpc.CompletionUnknown) throw failure
                check(!isCancelled()) { "Vehicle hotspot cancelled" }
            }
        }
        return current().start(remainingBudget()).also { startMode = if (current().retainable()) "created" else "existing" }
    }
    @Synchronized override fun validateReady() { check(!closed);current().validateReady() }
    @Synchronized override fun connectionDiagnosticSnapshot() = delegate?.connectionDiagnosticSnapshot() ?: "vehicle_ap=pending"
    @Synchronized override fun close() {
        closeInternal(retainForAutomaticRetry = false)
    }
    @Synchronized fun closeForAutomaticRetry() {
        closeInternal(retainForAutomaticRetry = true)
    }
    private fun closeInternal(retainForAutomaticRetry: Boolean) {
        if(closed) return
        closed=true
        val owned=delegate ?: return
        delegate=null
        owned.bindCancellation { false }
        owned.bindTiming { _, _, _ -> }
        owned.bindPreparation {}
        if (retainForAutomaticRetry && owned.retainable() && PioneerVehicleWireless.supported()) {
            owned.bindLog { android.util.Log.i("PioneerHotspot",it) }
            PioneerHotspotRetention.retainForRetry(app,owned)
        } else if (PioneerHotspotRetention.retention(app) == 0) {
            owned.closeAndRestoreSta()
        } else if(owned.retainable() && PioneerVehicleWireless.supported()) {
            owned.bindLog { android.util.Log.i("PioneerHotspot",it) }
            PioneerHotspotRetention.retain(app,owned)
        } else owned.close()
    }
}
