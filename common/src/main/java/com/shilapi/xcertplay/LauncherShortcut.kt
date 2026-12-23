package com.shilapi.xcertplay

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import com.shilapi.xcertplay.host.R

/** Only the default launcher can approve a pin. Never present a request as a confirmed pin. */
internal object LauncherShortcut {
    fun supported(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= 26 && safely {
            activity.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true
        }

    fun request(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= 26 && safely { requestPin(activity) }

    @RequiresApi(26)
    private fun requestPin(activity: Activity): Boolean {
        val manager = activity.getSystemService(ShortcutManager::class.java) ?: return false
        // Recheck on tap in case the selected launcher changed after Settings was rendered.
        if (!manager.isRequestPinShortcutSupported) return false
        return manager.requestPinShortcut(shortcut(activity), null)
    }

    @RequiresApi(26)
    internal fun shortcut(activity: Activity): ShortcutInfo {
        val entry = ComponentName(activity, DiPlayActivity::class.java)
        return ShortcutInfo.Builder(activity, "diplay.open")
            .setActivity(entry)
            .setShortLabel(activity.applicationInfo.loadLabel(activity.packageManager))
            .setIcon(Icon.createWithResource(activity, R.drawable.ic_carplay))
            .setIntent(Intent.makeMainActivity(entry))
            .build()
    }

    internal inline fun safely(action: () -> Boolean): Boolean = try {
        action()
    } catch (_: RuntimeException) {
        // Some OEMs expose the service but reject third-party requests.
        false
    }
}
