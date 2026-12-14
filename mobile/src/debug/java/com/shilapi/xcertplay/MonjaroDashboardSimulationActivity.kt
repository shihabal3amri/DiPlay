package com.shilapi.xcertplay

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.View
import android.view.Window

/** Debug-only visual model of the KX11 display map. It never ships in release builds. */
class MonjaroDashboardSimulationActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        setContentView(MonjaroDashboardSimulationView(this, intent.getStringExtra("surface") ?: "dashboard"))
    }
}

private class MonjaroDashboardSimulationView(
    context: android.content.Context,
    private val surface: String,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.create("sans", android.graphics.Typeface.NORMAL) }
    private val arrow = Path()

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.rgb(7, 10, 15))
        when (surface) {
            "passenger-a", "passenger-b" -> drawPassenger(canvas)
            "center" -> drawCenter(canvas)
            else -> drawKx11Panel(canvas)
        }
    }

    private fun drawKx11Panel(canvas: Canvas) {
        label(canvas, "KX11 INSTRUMENT + HUD SIMULATION", 32f, 48f, 28f, Color.WHITE)
        label(canvas, "Android 9  •  firmware 20.24.10.23024.51631", 32f, 84f, 18f, Color.LTGRAY)
        label(canvas, "P", 80f, 220f, 96f, Color.WHITE)
        label(canvas, "0 km/h", 80f, 300f, 42f, Color.WHITE)
        label(canvas, "Factory speed / ADAS area reserved", 80f, 352f, 20f, Color.GRAY)
        label(canvas, "instrument cluster", 1180f, 180f, 24f, Color.GRAY)

        val hudTop = 720f
        val hudHeight = 186f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.color = Color.rgb(56, 189, 248)
        canvas.drawRect(2f, hudTop + 2f, 728f, hudTop + hudHeight - 2f, paint)
        paint.style = Paint.Style.FILL
        label(canvas, "VERIFIED HUD STRIP  x=0..728  y=720..906", 24f, hudTop + 34f, 18f, Color.rgb(125, 211, 252))
        label(canvas, "WAZE TEST ROUTE", 24f, hudTop + 72f, 16f, Color.LTGRAY)
        drawRightArrow(canvas, 138f, hudTop + 126f, 42f, Color.rgb(74, 222, 128))
        label(canvas, "180 m", 210f, hudTop + 128f, 36f, Color.WHITE)
        label(canvas, "Main Street", 370f, hudTop + 128f, 28f, Color.WHITE)
        label(canvas, "DiPlay overlay boundary", 1050f, hudTop + 100f, 18f, Color.GRAY)
    }

    private fun drawPassenger(canvas: Canvas) {
        label(canvas, if (surface == "passenger-a") "PASSENGER DISPLAY A" else "PASSENGER DISPLAY B", 48f, 76f, 32f, Color.WHITE)
        label(canvas, "KX11 multi-display fixture", 48f, 124f, 20f, Color.LTGRAY)
        label(canvas, "CarPlay map mirror surface", 48f, 230f, 26f, Color.rgb(125, 211, 252))
        paint.color = Color.rgb(16, 44, 66)
        canvas.drawRoundRect(48f, 270f, width - 48f, height - 48f, 24f, 24f, paint)
        label(canvas, "Passenger map / media placeholder", 88f, 350f, 24f, Color.WHITE)
    }

    private fun drawCenter(canvas: Canvas) {
        label(canvas, "DiPlay app test", 56f, 84f, 42f, Color.WHITE)
        label(canvas, "Wireless CarPlay application surface", 56f, 130f, 22f, Color.LTGRAY)
        label(canvas, "Synthetic route: Waze-style left / right / straight frames", 56f, 250f, 24f, Color.rgb(125, 211, 252))
        label(canvas, "HUD target: display 2, 1920×1080, strip 728×186 at y=720", 56f, 306f, 22f, Color.WHITE)
        label(canvas, "Local simulator. No iPhone authentication or vehicle service is used.", 56f, 420f, 20f, Color.LTGRAY)
    }

    private fun drawRightArrow(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        arrow.reset()
        arrow.moveTo(cx - size, cy - size / 3f)
        arrow.lineTo(cx, cy - size / 3f)
        arrow.lineTo(cx, cy - size)
        arrow.lineTo(cx + size, cy)
        arrow.lineTo(cx, cy + size)
        arrow.lineTo(cx, cy + size / 3f)
        arrow.lineTo(cx - size, cy + size / 3f)
        arrow.close()
        paint.color = color
        canvas.drawPath(arrow, paint)
    }

    private fun label(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int) {
        paint.color = color
        paint.textSize = size
        paint.style = Paint.Style.FILL
        canvas.drawText(text, x, y, paint)
    }
}
