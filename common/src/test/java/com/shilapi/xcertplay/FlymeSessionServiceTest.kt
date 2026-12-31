package com.shilapi.xcertplay

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class FlymeSessionServiceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val extra get() = manager.activeNotifications.filter { it.tag == "diplay.flyme.session" }

    private fun setHome(version: String) {
        val pkg = "com.flyme.auto.launcher"
        val pm = shadowOf(app.packageManager)
        pm.installPackage(PackageInfo().apply {
            packageName = pkg
            versionName = version
            applicationInfo = ApplicationInfo().apply { packageName = pkg }
        })
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        pm.addResolveInfoForIntent(intent, ResolveInfo().apply {
            isDefault = true
            match = IntentFilter.MATCH_CATEGORY_EMPTY
            activityInfo = ActivityInfo().apply {
                name = "com.flyme.auto.launcher.main.LauncherActivity"
                packageName = pkg
                applicationInfo = app.packageManager.getApplicationInfo(pkg, 0)
            }
        })
    }

    @Test fun sessionKeepsOneOrdinaryNotificationUntilDestroyed() {
        setHome("2.0.0.(e22h)(25120121)(174c170)")
        val controller = Robolectric.buildService(DiPlaySessionService::class.java).create()
        val service = controller.get()
        service.onStartCommand(null, 0, 1)
        service.onStartCommand(null, 0, 2)
        val original = shadowOf(service).lastForegroundNotification
        val status = extra.single().notification
        assertEquals(0, status.flags and Notification.FLAG_FOREGROUND_SERVICE)
        assertTrue(status.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(original.channelId, status.channelId)
        assertNotNull(status.contentIntent)
        assertEquals(1, original.actions.size)
        controller.destroy()
        assertTrue(extra.isEmpty())
    }

    @Test fun blockedNotificationsLeaveTheServiceAlone() {
        setHome("2.0.0.(e22h)(25120121)(174c170)")
        shadowOf(manager).setNotificationsEnabled(false)
        val controller = Robolectric.buildService(DiPlaySessionService::class.java).create()
        controller.get().onStartCommand(null, 0, 1)
        assertTrue(extra.isEmpty())
        assertNotNull(shadowOf(controller.get()).lastForegroundNotification)
        controller.destroy()
    }

    @Test fun unknownLauncherVersionKeepsTheOriginalServiceOnly() {
        setHome("untested")
        val controller = Robolectric.buildService(DiPlaySessionService::class.java).create()
        controller.get().onStartCommand(null, 0, 1)
        assertTrue(extra.isEmpty())
        assertNotNull(shadowOf(controller.get()).lastForegroundNotification)
        controller.destroy()
    }
}
