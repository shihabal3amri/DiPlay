package com.shilapi.xcertplay

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class LauncherShortcutIntentTest {
    @Config(sdk = [25])
    @Test fun olderPlatformsNeverRequestPinning() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            assertFalse(LauncherShortcut.supported(controller.get()))
            assertFalse(LauncherShortcut.request(controller.get()))
        }
    }

    @Config(sdk = [33])
    @Test fun pinnedShortcutReusesTheNormalLauncherEntry() {
        Robolectric.buildActivity(Activity::class.java).setup().use { controller ->
            val activity = controller.get()
            val shortcut = LauncherShortcut.shortcut(activity)
            val entry = ComponentName(activity, DiPlayActivity::class.java)
            val intent = requireNotNull(shortcut.intent)
            assertEquals(entry, shortcut.activity)
            assertEquals(entry, intent.component)
            assertEquals(Intent.ACTION_MAIN, intent.action)
            assertTrue(intent.hasCategory(Intent.CATEGORY_LAUNCHER))
            assertEquals(shortcut.id, LauncherShortcut.shortcut(activity).id)
        }
    }
}
