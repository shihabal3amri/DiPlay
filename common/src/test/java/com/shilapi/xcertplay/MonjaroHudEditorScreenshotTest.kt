package com.shilapi.xcertplay

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/** The HUD canvas editor on the KX11 centre screen (1920×720, 160 dpi): renders, selects and drags. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w1920dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MonjaroHudEditorScreenshotTest {
    @After fun closeEditor() { MonjaroHudLayout.editorOpen = false }

    @Test fun canvasShowsWidgetsAndDragsTheSelectedOne() {
        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        listOf(HudWidget.FUEL, HudWidget.CLOCK).forEach { widget ->
            MonjaroHudLayout.save(activity, widget, MonjaroHudLayout.style(activity, widget).copy(shown = true))
        }
        MonjaroHudEditor(activity, { it.name.lowercase().replace('_', ' ') }).show()
        assertTrue(MonjaroHudLayout.editorOpen)
        val root = ShadowDialog.getLatestDialog().window!!.decorView
        render(root, "hud-editor")

        // Tap the speed-limit badge, then drag it 40 HUD pixels left.
        val canvas = descendants(root).single { it.javaClass.simpleName == "HudCanvasView" }
        val scale = minOf(canvas.width / 728f, canvas.height / 186f)
        val originX = (canvas.width - 728 * scale) / 2
        val originY = (canvas.height - 186 * scale) / 2
        val x = originX + 560 * scale
        val y = originY + 154 * scale
        val start = SystemClock.uptimeMillis()
        canvas.dispatchTouchEvent(MotionEvent.obtain(start, start, MotionEvent.ACTION_DOWN, x, y, 0))
        canvas.dispatchTouchEvent(MotionEvent.obtain(start, start + 50, MotionEvent.ACTION_MOVE, x - 40 * scale, y, 0))
        canvas.dispatchTouchEvent(MotionEvent.obtain(start, start + 100, MotionEvent.ACTION_UP, x - 40 * scale, y, 0))
        assertEquals(HudWidget.SPEED_LIMIT, MonjaroHudLayout.selected)
        assertEquals(488, MonjaroHudLayout.style(activity, HudWidget.SPEED_LIMIT).x)
        render(root, "hud-editor-selected")
    }

    private fun render(root: View, name: String) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val out = File("build/screenshots").apply { mkdirs() }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun descendants(view: View): List<View> =
        listOf(view) + ((view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { descendants(group.getChildAt(it)) } } ?: emptyList())
}
