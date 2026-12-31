package com.shilapi.xcertplay

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class FreeSafetyNoticeVisibilityTest {
    private val application: Application = RuntimeEnvironment.getApplication()

    @After
    fun restoreDefault() {
        AirPlayPersistence.saveShowFreeSafetyNotice(application, true)
    }

    @Test
    fun settingDefaultsOnAndHidesTheHomeHeaderNoticeImmediately() {
        val preferences = application.getSharedPreferences("xcertplay_airplay", 0)
        preferences.edit().remove("show_free_safety_notice").commit()
        assertTrue(AirPlayPersistence.loadShowFreeSafetyNotice(application))

        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        val notice = activity.getString(R.string.home_license_notice)
        val method = DiPlayActivity::class.java.getDeclaredMethod(
            "standardHeader",
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }

        val visible = method.invoke(activity, false) as View
        assertTrue(descendants(visible).filterIsInstance<TextView>().any { it.text.toString() == notice })

        AirPlayPersistence.saveShowFreeSafetyNotice(activity, false)
        val hidden = method.invoke(activity, false) as View
        assertFalse(descendants(hidden).filterIsInstance<TextView>().any { it.text.toString() == notice })
    }

    @Test
    fun settingRemovesTheConnectionScreenNoticeAndItsSpacing() {
        AirPlayPersistence.saveShowFreeSafetyNotice(application, false)
        val activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        val method = CarPlayHostActivity::class.java.getDeclaredMethod("buildContentView")
            .apply { isAccessible = true }
        method.invoke(activity)
        val viewport = CarPlayHostActivity::class.java.getDeclaredField("connectionPanel")
            .apply { isAccessible = true }.get(activity) as FrameLayout
        val scroll = viewport.getChildAt(0) as ScrollView
        val content = scroll.getChildAt(0) as FrameLayout
        val notice = activity.getString(R.string.home_license_notice)

        assertFalse(descendants(content).filterIsInstance<TextView>().any { it.text.toString() == notice })
        // Without the notice the panel is the only child, so no hidden spacing remains.
        assertEquals(1, content.childCount)
        assertTrue(content.getChildAt(0) is LinearLayout)
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                yieldAll(descendants(view.getChildAt(index)))
            }
        }
    }
}
