package com.shilapi.xcertplay

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Compact/full and RTL screenshots of the Permissions page at 1.5x text size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], shadows = [AdaptiveSettingsUiTest.HotspotSearchProbe::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PermissionsPageScreenshotsTest {
    @Test fun permissionsPageRendersAtLargeFontsInThreeLayouts() {
        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        DiPlayActivity::class.java.getDeclaredField("settingsCategory").apply { isAccessible = true }
            .set(activity, SettingsCategory.PERMISSIONS)
        // Cards get their spacing rhythm only on the settings page.
        DiPlayActivity::class.java.getDeclaredField("page").apply { isAccessible = true }.set(activity, "settings")
        try {
            for ((filename, widthDp, language) in listOf(
                Triple("compact-ja", 320, "ja-JP"),
                Triple("full-en", 960, "en-US"),
                Triple("compact-ar-rtl", 320, "ar-SA"),
            )) {
                val locale = Locale.forLanguageTag(language)
                val config = Configuration(activity.resources.configuration).apply {
                    fontScale = 1.5f
                    setLocale(locale)
                    setLayoutDirection(locale)
                }
                @Suppress("DEPRECATION")
                activity.resources.updateConfiguration(config, activity.resources.displayMetrics)
                val page = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = if (language.startsWith("ar")) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
                }
                DiPlayActivity::class.java.getDeclaredMethod("permissionsSettings", LinearLayout::class.java)
                    .apply { isAccessible = true }.invoke(activity, page)
                assertTrue(allViews(page).filterIsInstance<TextView>().any {
                    it.text.toString() == activity.getString(R.string.settings_permission_grant_adb)
                })
                val width = (widthDp * activity.resources.displayMetrics.density).toInt()
                page.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                page.layout(0, 0, width, page.measuredHeight)
                val bitmap = Bitmap.createBitmap(width, page.measuredHeight, Bitmap.Config.ARGB_8888)
                try {
                    page.draw(Canvas(bitmap))
                    val directory = File("build/reports/permissions-page-ui").apply { mkdirs() }
                    FileOutputStream(File(directory, "$filename.png")).use { output ->
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            activity.finish()
        }
    }

    private fun allViews(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(allViews(view.getChildAt(i)))
    }
}
