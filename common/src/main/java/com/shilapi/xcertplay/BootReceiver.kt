package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import android.util.Log
import com.shilapi.xcertplay.telecom.PhoneAudioRoute

/**
 * Starts the CarPlay host after boot when the user has enabled the startup option.
 * The KX11's firmware never sends BOOT_COMPLETED to apps it did not ship ("will not send to third part
 * app"), so this also listens for LOCKED_BOOT_COMPLETED, which comes earlier and is not filtered by name.
 * That one arrives before the user's storage unlocks; the start waits for the unlock.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> start(context)
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                val app = context.applicationContext ?: context
                if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != false) {
                    start(app)
                    return
                }
                val pending = goAsync()
                app.registerReceiver(object : BroadcastReceiver() {
                    override fun onReceive(unlocked: Context, unlock: Intent) {
                        runCatching { app.unregisterReceiver(this) }
                        start(app)
                        pending.finish()
                    }
                }, IntentFilter(Intent.ACTION_USER_UNLOCKED))
            }
        }
    }

    private fun start(context: Context) = launchAfterBoot(context)

    companion object {
        private const val TAG = "xcertplay-boot"
        @Volatile private var started = false
        /** Tests run several boots in one process. */
        internal fun resetForTest() { started = false }
        /** The accessibility service counts as "just booted" within this long of the head unit starting. */
        private const val ACCESSIBILITY_BOOT_MILLIS = 3 * 60_000L

        /**
         * The wheel-key accessibility service, when the driver turned it on: Android binds it at every boot
         * whatever the firmware filters, so it is a second way to start DiPlay with the car (as mHUD does).
         */
        fun accessibilityBound(context: Context) {
            // Only the KX11 needs it: other head units deliver BOOT_COMPLETED.
            if (!com.shilapi.xcertplay.network.MonjaroHeadUnit.detected) return
            if (android.os.SystemClock.elapsedRealtime() < ACCESSIBILITY_BOOT_MILLIS) launchAfterBoot(context)
        }

        fun launchAfterBoot(context: Context) {
            // Every way in (both broadcasts, the accessibility service) opens DiPlay once per process; a
            // disabled start or a refused launch leaves the next one free to try.
            if (started) return
            // Starts the watcher for other apps' calls when that setting is on, even without opening DiPlay.
            PhoneAudioRoute.attach(context)
            val launchEnabled = AirPlayPersistence.loadAutoStartOnBoot(context)
            StartupDiagnosticSnapshot.received(context, launchEnabled)
            if (!launchEnabled) return

            // Shaped like the launcher icon's intent: a USB authenticator or iPhone plugged in can open CarPlay
            // before this broadcast, and DiPlayActivity then returns to that session instead of showing Home over it.
            val launch = Intent(context, DiPlayActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
            }
            WheelKeyServiceReset.bootLaunch()
            try {
                context.startActivity(launch)
                started = true
                StartupDiagnosticSnapshot.launchResult(context)
            } catch (error: RuntimeException) {
                StartupDiagnosticSnapshot.launchResult(context, error)
                Log.w(TAG, "Boot auto-start could not launch DiPlayActivity", error)
            }
        }
    }
}
