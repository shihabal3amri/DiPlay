package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.app.Application
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Keeps only an owned, fully prepared AP; the CarPlay controller owns no idle resources. */
object PioneerHotspotRetention {
    const val RETENTION_NEVER = -1
    private const val RETRY_RETENTION_SECONDS = 20
    private const val RETENTION_KEY = "camry_hotspot_retention_seconds"
    private val worker=Executors.newSingleThreadScheduledExecutor { job -> Thread(job,"pioneer-hotspot-retention").apply { isDaemon=true } }
    @Volatile private var app: Application?=null
    private val slot=HotspotRetentionSlot<OwnedPioneerHotspot>(SystemClock::elapsedRealtime,
        { delay, task -> worker.schedule({
            runCatching { task() }.onFailure { android.util.Log.e("PioneerHotspot","Delayed AP cleanup failed",it) }
            stopIdleService()
        },delay,TimeUnit.MILLISECONDS);Unit }, { it.closeRetained() })
    internal fun initialize(context: Context) { app=context.applicationContext as? Application }
    @Synchronized internal fun take(): OwnedPioneerHotspot? = try {
        slot.take()?.also {
            try { it.markRetainedKeep(false) }
            catch (error: Exception) {
                runCatching { it.close() }.onFailure(error::addSuppressed)
                throw error
            }
        }
    } catch(failure: Exception) {
        // close() leaves the journal for the normal cold-start recovery path.
        android.util.Log.e("PioneerHotspot","Expired AP cleanup requires recovery",failure)
        null
    } finally { stopIdleService() }
    @Synchronized internal fun retain(context: Context, hotspot: OwnedPioneerHotspot) {
        initialize(context)
        val delay=seconds(context)
        val keep = keepMode(context)
        if (keep) try { hotspot.markRetainedKeep() } catch (error: Exception) {
            runCatching { hotspot.close() }.onFailure(error::addSuppressed)
            throw error
        }
        slot.retain(hotspot,delay,keep)
        android.util.Log.i("PioneerHotspot","Vehicle AP retention seconds=$delay idle=${slot.hasIdle()}")
        if(slot.hasIdle()) {
            // The supported head unit is Android 7. A started service keeps the timer
            // independent of the connection Activity. On restricted systems, clean up.
            runCatching { checkNotNull(context.startService(Intent(context,PioneerHotspotRetentionService::class.java))) }
                .onFailure { clearAsync() }
        } else stopIdleService()
    }

    @Synchronized internal fun retainForRetry(context: Context, hotspot: OwnedPioneerHotspot) {
        initialize(context)
        val configured = retention(context)
        val keep = configured == RETENTION_NEVER
        val delay = if (keep) configured else maxOf(RETRY_RETENTION_SECONDS, configured)
        if (keep) hotspot.markRetainedKeep()
        slot.retain(hotspot, delay, keep)
        android.util.Log.i(
            "PioneerHotspot",
            "Vehicle AP retained for automatic retry seconds=${if (keep) "forever" else delay} idle=${slot.hasIdle()}",
        )
        if (slot.hasIdle()) {
            runCatching {
                checkNotNull(context.startService(Intent(context, PioneerHotspotRetentionService::class.java)))
            }.onFailure { clearAsync() }
        } else {
            stopIdleService()
        }
    }
    fun retention(context: Context): Int {
        val prefs = context.getSharedPreferences("diplay_car_hotspot", Context.MODE_PRIVATE)
        if (prefs.contains(RETENTION_KEY)) return normalizeRetention(prefs.getInt(RETENTION_KEY, RETENTION_NEVER))
        val migrated = if (prefs.contains("camry_disconnect_retention_seconds")) {
            prefs.getInt("camry_disconnect_retention_seconds", 20).coerceIn(0, 60)
        } else {
            RETENTION_NEVER
        }
        prefs.edit().putInt(RETENTION_KEY, migrated)
            .remove("camry_keep_hotspot_mode")
            .remove("camry_disconnect_retention_seconds")
            .apply()
        return migrated
    }

    fun keepMode(context: Context): Boolean = retention(context) == RETENTION_NEVER

    fun seconds(context: Context): Int = retention(context).coerceIn(0, 60)

    fun setRetention(context: Context, value: Int) {
        val app = context.applicationContext
        initialize(app)
        val normalized = normalizeRetention(value)
        if (normalized == retention(app)) return
        val previousKeep = keepMode(app)
        val keep = normalized == RETENTION_NEVER
        val clear = if (!keep && previousKeep) slot.clearIdleAction() else null
        val prefs = app.getSharedPreferences("diplay_car_hotspot", Context.MODE_PRIVATE)
        prefs.edit().putInt(RETENTION_KEY, normalized).apply()
        if (!keep) prefs.edit().remove("camry_managed_boot_ap").apply()
        worker.execute {
            if (normalized == retention(app)) {
                runCatching {
                    when {
                        keep -> slot.keep { it.markRetainedKeep() }
                        previousKeep -> {
                            if (clear != null) clear.run()
                            else OwnedPioneerHotspot(app, { keepMode(app) }, { android.util.Log.i("PioneerHotspot", it) })
                                .releasePersistedRetention()
                        }
                        else -> synchronized(this) { slot.reschedule(normalized) }
                    }
                }.onFailure { android.util.Log.e("PioneerHotspot", "Cannot update retained AP", it) }
            }
            stopIdleService()
        }
    }

    private fun normalizeRetention(value: Int): Int =
        if (value == RETENTION_NEVER) RETENTION_NEVER else value.coerceIn(0, 60)

    fun clearAsync() { val clear=slot.clearAction();worker.execute {
        runCatching { clear() }.onFailure { android.util.Log.e("PioneerHotspot","AP cleanup failed",it) }
        stopIdleService()
    } }
    internal fun serviceStarted(service: Service, startId: Int) {
        worker.execute { if(!slot.hasIdle()) service.stopSelf(startId) }
    }
    @Synchronized private fun stopIdleService() { if(!slot.hasIdle()) app?.stopService(Intent(app,PioneerHotspotRetentionService::class.java)) }
}

/** START_NOT_STICKY: after process death the existing on-disk lease recovery remains authoritative. */
class PioneerHotspotRetentionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        PioneerHotspotRetention.serviceStarted(this,startId)
        return START_NOT_STICKY
    }
}
