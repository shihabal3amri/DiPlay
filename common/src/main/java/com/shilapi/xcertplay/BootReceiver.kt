package com.shilapi.xcertplay

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.shilapi.xcertplay.pioneer.CamryAdaptation
import com.shilapi.xcertplay.telecom.PhoneAudioRoute
import com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless.PioneerBootApFrequency

/** Starts DiPlay after boot and releases deferred third-party launch requests. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            if (!gateReady() && intent.hasExtra(UsbManager.EXTRA_DEVICE)) {
                prepareBootAp(context, "usb_attached")
                if (!usbBootRequested && !bootLaunchDispatched && gateApplies(context) &&
                    AirPlayPersistence.loadAutoStartOnBoot(context) && !CarPlayBackgroundSession.hasProjection()) {
                    usbBootRequested = true
                    val now = SystemClock.elapsedRealtime()
                    Log.i(TAG, "CAMRY_WIRELESS phase=BOOT_GATE_REQUESTED monoMs=$now uptimeMs=${SystemClock.uptimeMillis()} source=usb_attached")
                    scheduleGateCheck(context, fromThirdParty = false, fromUsb = true)
                }
            }
            return
        }
        val first = intent.action == Intent.ACTION_BOOT_COMPLETED
        if (!first && intent.action != CHECK_BOOT_GATE) return
        val fromUsb = !first && intent.getBooleanExtra(FROM_USB, false)
        val launchEnabled = AirPlayPersistence.loadAutoStartOnBoot(context)
        if (first) {
            bootBroadcastReceived = true
            StartupDiagnosticSnapshot.received(context, launchEnabled)
            PhoneAudioRoute.attach(context)
        }
        val fromThirdParty = if (first) !launchEnabled && thirdPartyBootPending
            else intent.getBooleanExtra(FROM_THIRD_PARTY, false)
        if (!launchEnabled && !fromThirdParty) return
        if (bootLaunchDispatched) {
            if (first) StartupDiagnosticSnapshot.launchResult(context)
            return
        }
        val pioneer = gateApplies(context)
        if (pioneer && CarPlayBackgroundSession.hasProjection()) {
            Log.i(TAG, "UI_ROUTE skip boot launch while projection exists")
            return
        }
        if (fromUsb && !pioneer) return
        if (first && pioneer) prepareBootAp(context, "boot_broadcast")
        val settle = (fromUsb || fromThirdParty) && !hasReceivedBootBroadcast(context)
        if (pioneer && !launchGateReady(settle, intent.getLongExtra(READY_AT, 0))) {
            scheduleGateCheck(context, fromThirdParty, intent.getLongExtra(DEADLINE, 0), fromUsb, settle)
            return
        }

        // Shaped like the launcher icon's intent: a USB authenticator or iPhone plugged in can open CarPlay
        // before this broadcast, and DiPlayActivity then returns to that session instead of showing Home over it.
        val launch = Intent(context, DiPlayActivity::class.java).apply {
            if (pioneer) {
                val openedAt = SystemClock.elapsedRealtime()
                putExtra(GATE_OPENED_AT, openedAt)
                if (launchEnabled) authorizeBootHotspotCheck(openedAt)
                val source = when {
                    fromThirdParty -> "third_party"
                    fromUsb -> "usb_attached"
                    else -> "boot_broadcast"
                }
                Log.w(TAG, "CAMRY_WIRELESS phase=BOOT_GATE_OPENED monoMs=$openedAt source=$source")
            }
            else setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        WheelKeyServiceReset.bootLaunch()
        try {
            context.startActivity(launch)
            if (pioneer) bootLaunchDispatched = true
            thirdPartyBootPending = false
            if (!fromThirdParty) StartupDiagnosticSnapshot.launchResult(context)
        } catch (error: RuntimeException) {
            if (!fromThirdParty) StartupDiagnosticSnapshot.launchResult(context, error)
            Log.w(TAG, "Boot auto-start could not launch DiPlayActivity", error)
        }
    }

    internal companion object {
        const val GATE_OPENED_AT = "camry_boot_gate_mono_ms"
        private const val CHECK_BOOT_GATE = "com.shilapi.xcertplay.CHECK_CAMRY_BOOT_GATE"
        private const val FROM_THIRD_PARTY = "from_third_party"
        private const val FROM_USB = "from_usb"
        private const val DEADLINE = "deadline"
        private const val READY_AT = "system_ready_mono_ms"
        private const val TAG = "xcertplay-boot"
        private const val CAMRY_BOOT_HELPER = "com.tencent.mm"
        private const val SURFACE_SETTLE_MILLIS = 5_000L
        private const val BOOT_HOTSPOT_WINDOW_MILLIS = 30_000L
        // BootReceiver and the launcher/Activity entry points run on the main thread.
        private var thirdPartyBootPending = false
        private var bootBroadcastReceived = false
        private var usbBootRequested = false
        private var bootLaunchDispatched = false
        private var systemReadyAt = 0L
        private var bootHotspotAuthorizedUntil = 0L
        private val earlyGateHandler by lazy { Handler(Looper.getMainLooper()) }

        @Synchronized private fun authorizeBootHotspotCheck(now: Long) {
            bootHotspotAuthorizedUntil = now + BOOT_HOTSPOT_WINDOW_MILLIS
        }

        @Synchronized fun consumeBootHotspotCheck(): Boolean {
            if (SystemClock.elapsedRealtime() >= bootHotspotAuthorizedUntil) return false
            bootHotspotAuthorizedUntil = 0L
            return true
        }

        fun gateApplies(context: Context): Boolean = CamryAdaptation.enabled(context) &&
            DiPlayPreferences.autoConnect(context) && DiPlayPreferences.autoConnectWireless(context)

        fun gateReady(): Boolean = runCatching {
            val get = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            get.invoke(null, "sys.boot_completed") == "1" && get.invoke(null, "init.svc.bootanim") == "stopped"
        }.getOrDefault(false)

        private fun hasReceivedBootBroadcast(context: Context): Boolean =
            bootBroadcastReceived || StartupDiagnosticSnapshot.receivedThisBoot(context)

        private fun launchGateReady(settle: Boolean, previousReadyAt: Long = 0): Boolean {
            if (!gateReady()) {
                if (settle) systemReadyAt = 0
                return false
            }
            if (!settle) return true

            val now = SystemClock.uptimeMillis()
            if (previousReadyAt in 1..now && (systemReadyAt == 0L || previousReadyAt < systemReadyAt)) {
                systemReadyAt = previousReadyAt
            }
            if (systemReadyAt == 0L) {
                systemReadyAt = now
                Log.w(TAG, "CAMRY_WIRELESS phase=BOOT_GATE_SYSTEM_READY monoMs=${SystemClock.elapsedRealtime()} uptimeMs=$now settleMs=$SURFACE_SETTLE_MILLIS")
            }
            return now - systemReadyAt >= SURFACE_SETTLE_MILLIS
        }

        private fun prepareBootAp(context: Context, source: String) {
            if (gateApplies(context) && AirPlayPersistence.loadAutoStartOnBoot(context) &&
                Disclaimer.acceptedForCurrentVersion(context) && !CarPlayBackgroundSession.hasSession()) {
                PioneerBootApFrequency.prepare(context, source)
            }
        }

        fun deferEarlyEntry(activity: Activity, intent: Intent): Boolean {
            if (!DiPlayActivity.isDefaultEntry(intent) || !gateApplies(activity) ||
                CarPlayBackgroundSession.hasProjection() || !isThirdPartyBootLaunch(activity)) return false
            val settle = !hasReceivedBootBroadcast(activity)
            if (launchGateReady(settle)) return false
            prepareBootAp(activity, "early_launcher")
            thirdPartyBootPending = true
            scheduleGateCheck(activity, fromThirdParty = true, settle = settle)
            return true
        }

        private fun isThirdPartyBootLaunch(activity: Activity): Boolean = runCatching {
            // Android 7 records the initiating package even for startActivity without a result.
            if (Build.VERSION.SDK_INT !in 24..25) return false
            val token = Activity::class.java.getMethod("getActivityToken").invoke(activity) as IBinder
            val manager = Class.forName("android.app.ActivityManagerNative").getMethod("getDefault").invoke(null)
            val caller = Class.forName("android.app.IActivityManager")
                .getMethod("getLaunchedFromPackage", IBinder::class.java).invoke(manager, token)
            // The stock desktop can route icon clicks through the OEM app broker.
            // Only the verified boot helper identifies a known automatic launch.
            caller == CAMRY_BOOT_HELPER
        }.getOrDefault(false)

        private fun scheduleGateCheck(context: Context, fromThirdParty: Boolean, deadline: Long = 0,
                                      fromUsb: Boolean = false, settle: Boolean = false) {
            val now = SystemClock.uptimeMillis()
            val until = if (deadline > 0) deadline else now + 90_000
            val readyAt = if (settle) systemReadyAt else 0L
            if (readyAt == 0L && now >= until) {
                if (fromThirdParty) thirdPartyBootPending = false
                Log.w(TAG, "CAMRY_WIRELESS phase=BOOT_GATE_TIMEOUT monoMs=${SystemClock.elapsedRealtime()} uptimeMs=$now")
                return
            }
            val retry = Intent(context, BootReceiver::class.java).setAction(CHECK_BOOT_GATE)
                .putExtra(DEADLINE, until).putExtra(FROM_THIRD_PARTY, fromThirdParty)
                .putExtra(FROM_USB, fromUsb).putExtra(READY_AT, readyAt)
            val delay = if (readyAt > 0) maxOf(0, readyAt + SURFACE_SETTLE_MILLIS - now) else 500L
            if (fromUsb) {
                // Pioneer can correct elapsedRealtime by decades during early USB boot.
                // The main looper uses the monotonic uptime clock for this pending request.
                val app = context.applicationContext
                earlyGateHandler.postDelayed({ BootReceiver().onReceive(app, retry) }, delay)
                return
            }
            // An external launcher request is independent of the user's in-app boot-launch preference.
            val pending = PendingIntent.getBroadcast(context, if (fromThirdParty) 1 else 0, retry,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val alarms = context.getSystemService(AlarmManager::class.java)
            val nextCheck = SystemClock.elapsedRealtime() + delay
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
                alarms.setExact(AlarmManager.ELAPSED_REALTIME, nextCheck, pending)
            } else alarms.set(AlarmManager.ELAPSED_REALTIME, nextCheck, pending)
        }
    }
}
