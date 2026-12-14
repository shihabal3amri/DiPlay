package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * DiPlay's car-data widgets on the KX11 windshield HUD (turn signals, fuel, range, odometer, gear,
 * outside temperature, RPM, clock), placed and styled by [MonjaroHudLayout]. They show while CarPlay's
 * live HUD runs; while the canvas editor is open they show with sample values, so they can be placed parked.
 */
internal object MonjaroHudWidgets {
    private const val TAG = "DiPlay-KX11-HUD"
    private const val DISPLAY_ID = 2
    /** About 30 frames a second while a turn signal animates. */
    private const val TICK_MILLIS = 33L
    /** A lamp the car reports as steadily on is blinked here: on, then off, like the cluster. */
    private const val STEADY_AFTER_MILLIS = 900L
    private const val BLINK_ON_MILLIS = 400L
    private const val BLINK_PERIOD_MILLIS = 700L

    private const val CLOCK_MILLIS = 1000L
    private val widgets = HudWidget.entries - HudWidget.NAV_CARD - HudWidget.SPEED_LIMIT - HudWidget.WAZE_ALERT - HudWidget.LANES
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var active = false
    private var stopLayout: (() -> Unit)? = null // kept for the process: Settings edits preview live
    private var stopVehicle: (() -> Unit)? = null
    private var vehicle = VehicleHudState()
    private var leftSince = 0L
    private var rightSince = 0L
    private val views = HashMap<HudWidget, WidgetView>()
    private var ticking = false
    private val tick = Runnable { ticking = false; tickNow() }

    /** Called once DiPlay runs on the KX11: follows the layout, so Settings edits preview at once. */
    fun install(context: Context) = main.post { installNow(context) }

    private fun installNow(context: Context) {
        if (app != null) return
        app = context.applicationContext
        stopLayout = MonjaroHudLayout.observe { refresh() }
    }

    fun setActive(context: Context, live: Boolean) = main.post {
        installNow(context)
        if (active == live) return@post
        active = live
        refresh()
    }

    private fun needsVehicle(): Boolean = active || MonjaroHudLayout.editorOpen

    private fun refresh() {
        val context = app ?: return
        if (needsVehicle() && stopVehicle == null) {
            stopVehicle = EcarxVehicleData.observe(context) { state -> main.post { onVehicle(state) } }
        } else if (!needsVehicle()) {
            stopVehicle?.invoke(); stopVehicle = null
            vehicle = VehicleHudState()
        }
        val supported = supported(context)
        for (widget in widgets) {
            val style = MonjaroHudLayout.style(context, widget)
            val editing = MonjaroHudLayout.editorOpen
            if (!supported || !style.shown || !(editing || active)) { remove(widget); continue }
            val box = MonjaroHudLayout.box(widget, style)
            val view = views[widget] ?: add(context, widget, box) ?: continue
            view.color = MonjaroHudLayout.color(style)
            view.variant = style.variant
            view.editing = editing
            view.outlined = MonjaroHudLayout.selected == widget
            val params = view.layoutParams as WindowManager.LayoutParams
            if (params.x != box.x || params.y != box.y || params.width != box.width || params.height != box.height) {
                params.x = box.x; params.y = box.y; params.width = box.width; params.height = box.height
                runCatching { windowManager(view)?.updateViewLayout(view, params) }
            }
            view.invalidate()
        }
        scheduleTick()
    }

    private fun onVehicle(state: VehicleHudState) {
        val now = SystemClock.elapsedRealtime()
        if (state.left && !vehicle.left) leftSince = now
        if (state.right && !vehicle.right) rightSince = now
        vehicle = state
        views.values.forEach { it.invalidate() }
        scheduleTick()
    }

    /** Redraws blinking arrows every 100 ms, and the clock every second. */
    private fun scheduleTick() {
        if (ticking) return
        val signals = views[HudWidget.TURN_SIGNALS]
        val blinking = signals != null && (vehicle.left || vehicle.right || signals.editing)
        val delay = when {
            blinking -> TICK_MILLIS
            views.containsKey(HudWidget.CLOCK) -> CLOCK_MILLIS
            else -> return
        }
        ticking = true
        main.postDelayed(tick, delay)
    }

    private fun tickNow() {
        views[HudWidget.TURN_SIGNALS]?.invalidate()
        views[HudWidget.CLOCK]?.invalidate()
        scheduleTick()
    }

    /**
     * A side's progress through the current lamp flash (0 to 1, held at 1 once the animation ends),
     * or null while it is dark. It follows the car's lamp; a lamp the car reports as steadily on is
     * blinked here, so the animation still repeats.
     */
    internal fun phase(on: Boolean, since: Long, now: Long): Float? {
        if (!on) return null
        val steady = now - since
        if (steady < STEADY_AFTER_MILLIS) return (steady / BLINK_ON_MILLIS.toFloat()).coerceIn(0f, 1f)
        val cycle = (steady - STEADY_AFTER_MILLIS) % BLINK_PERIOD_MILLIS
        return if (cycle < BLINK_ON_MILLIS) cycle / BLINK_ON_MILLIS.toFloat() else null
    }

    /** The editor's sample: both sides flashing on the blink cycle. */
    internal fun samplePhase(now: Long): Float? {
        val cycle = now % BLINK_PERIOD_MILLIS
        return if (cycle < BLINK_ON_MILLIS) cycle / BLINK_ON_MILLIS.toFloat() else null
    }

    private fun supported(context: Context): Boolean {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(DISPLAY_ID) ?: return false
        val size = Point()
        @Suppress("DEPRECATION") display.getRealSize(size)
        return size.x == 1920 && size.y == 1080 && display.rotation == 0 && Settings.canDrawOverlays(context) &&
            MonjaroHudLayout.available(context)
    }

    private fun add(context: Context, widget: HudWidget, box: HudBox): WidgetView? {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(DISPLAY_ID) ?: return null
        val displayContext = context.createDisplayContext(display)
        val manager = displayContext.getSystemService(WindowManager::class.java) ?: return null
        val view = WidgetView(displayContext, widget)
        val params = WindowManager.LayoutParams(box.width, box.height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = box.x; y = box.y
            title = "DiPlay KX11 ${widget.key}"
        }
        return runCatching {
            manager.addView(view, params)
            views[widget] = view
            Log.i(TAG, "${widget.key} on display 2 at ${box.x},${box.y} ${box.width}x${box.height}")
            view
        }.onFailure { Log.w(TAG, "${widget.key} refused", it) }.getOrNull()
    }

    private fun remove(widget: HudWidget) {
        val view = views.remove(widget) ?: return
        runCatching { windowManager(view)?.removeViewImmediate(view) }
    }

    private fun windowManager(view: View): WindowManager? = view.context.getSystemService(WindowManager::class.java)

    private class WidgetView(context: Context, private val widget: HudWidget) : View(context) {
        var color = Color.WHITE
        var variant = 0
        var editing = false
        var outlined = false
        private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(150, 255, 255, 255)
        }

        override fun onDraw(canvas: Canvas) {
            // The selected widget's bounds, so it can be placed on the windshield too.
            if (outlined) canvas.drawRect(1f, 1f, width - 1f, height - 1f, outline)
            val state = vehicle
            val now = SystemClock.elapsedRealtime()
            val sample = if (editing) samplePhase(now) else null
            val tint = if (widget == HudWidget.FUEL && !editing) HudWidgetPainter.fuelColor(state.fuelLiters, color) else color
            HudWidgetPainter.draw(canvas, widget, width.toFloat(), height.toFloat(), tint,
                value = HudWidgetPainter.value(widget, state, editing, android.text.format.DateFormat.is24HourFormat(context)),
                left = phase(state.left, leftSince, now) ?: sample,
                right = phase(state.right, rightSince, now) ?: sample,
                variant = variant)
        }
    }
}
