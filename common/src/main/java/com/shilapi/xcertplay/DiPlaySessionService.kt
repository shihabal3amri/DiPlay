package com.shilapi.xcertplay

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.shilapi.xcertplay.host.R

/** Keeps an explicitly started connection alive when another car app is in the foreground. */
class DiPlaySessionService : Service() {
    private var flymeStatusPosted = false

    // Before Android 13 the in-app language is a context override, so the notification needs it too.
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            CarPlayBackgroundSession.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.session_notification_channel), NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, CHANNEL)
        } else {
            // Android 7.x has no notification channels; the priority stands in for the channel importance.
            @Suppress("DEPRECATION")
            Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        }
        val open = PendingIntent.getActivity(this, 0, CarPlayScreen.intent(this), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, DiPlaySessionService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = builder
            .setSmallIcon(R.drawable.ic_diplay_notification)
            .setContentTitle("DiPlay")
            .setContentText(getString(R.string.session_notification_running))
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.disconnect), stop).build()).build()
        if (Build.VERSION.SDK_INT >= 29) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (Build.VERSION.SDK_INT >= 30 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            // Without it Android stops location updates while another car app (the reversing camera,
            // the car's own map) covers CarPlay, and the iPhone gets no position until DiPlay is back.
            if (AirPlayPersistence.loadLocationReportingEnabled(this) &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            startForeground(1, notification, types)
        } else startForeground(1, notification)
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.P) postFlymeStatus(open)
        return START_NOT_STICKY
    }

    // Flyme's RecentAppMonitor ignores the foreground service notification when it
    // checks a stopped task. Keep a separate return action for this session.
    @android.annotation.TargetApi(Build.VERSION_CODES.P)
    private fun postFlymeStatus(open: PendingIntent) {
        try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val home = packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName ?: return
            if (home != FlymeSessionPolicy.HOME) return
            val version = packageManager.getPackageInfo(home, 0).versionName
            if (!FlymeSessionPolicy.applies(Build.VERSION.SDK_INT, home, version)) return
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (!manager.areNotificationsEnabled()) return
            val channel = manager.getNotificationChannel(CHANNEL) ?: return
            if (channel.importance == NotificationManager.IMPORTANCE_NONE) return

            // Do not reuse the notification passed to startForeground. It can carry flag 0x40.
            val status = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_diplay_notification)
                .setContentTitle("DiPlay")
                .setContentText(getString(R.string.session_notification_running))
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .build()
            manager.notify(FLYME_STATUS_TAG, FLYME_STATUS_ID, status)
            flymeStatusPosted = true
        } catch (_: PackageManager.NameNotFoundException) {
            // HOME changed during lookup. Leave the foreground service alone.
        } catch (error: RuntimeException) {
            android.util.Log.w("DiPlayFlyme", "Optional session notification unavailable", error)
        }
    }

    override fun onDestroy() {
        try {
            if (flymeStatusPosted) {
                getSystemService(NotificationManager::class.java)?.cancel(FLYME_STATUS_TAG, FLYME_STATUS_ID)
            }
        } catch (error: RuntimeException) {
            android.util.Log.w("DiPlayFlyme", "Could not cancel optional notification", error)
        } finally {
            super.onDestroy()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // BYD's recents force-stops the package ~10 ms after removing the task: end guidance first.
        com.shilapi.xcertplay.hud.BydNavigationOutputs.endNow()
        // And give back the car's Bluetooth music setting, which otherwise waits 20 s after the session.
        com.shilapi.xcertplay.hud.CarMusicLinkDrop.restoreNow(this)
        CarPlayBackgroundSession.stop()
        stopSelf()
    }
    companion object {
        private const val FLYME_STATUS_TAG = "diplay.flyme.session"
        private const val FLYME_STATUS_ID = 22
        const val ACTION_STOP = "com.shihab.diplay.DISCONNECT"
        private const val CHANNEL = "diplay_connection"
    }
}
