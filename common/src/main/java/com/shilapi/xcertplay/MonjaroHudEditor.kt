package com.shilapi.xcertplay

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot
import com.shilapi.xcertplay.host.R
import kotlin.math.roundToInt

/**
 * mHUD-style canvas editor for the KX11 windshield HUD: a scaled copy of the HUD area with every placed
 * widget on it. Drag a widget to move it, drag its corner or pinch to resize it, tap it to choose its
 * colour, hide it or reset it; hidden widgets are added back from the bar. Every change also moves the
 * widget on the windshield, where the editor shows sample values while it is open.
 */
internal class MonjaroHudEditor(
    private val activity: Activity,
    private val title: (HudWidget) -> String,
    private val onClose: () -> Unit = {},
) {
    private val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    private val canvas = HudCanvasView(activity)
    private val bar = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).roundToInt()

    fun show() {
        MonjaroHudGuidancePreview.install(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BACKGROUND)
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        val header = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titles = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(text(activity.getString(R.string.settings_hud_title), 22, Color.WHITE, bold = true))
        titles.addView(text(activity.getString(R.string.settings_hud_editor_hint), 15, MUTED))
        header.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(pill(activity.getString(R.string.settings_hud_done), primary = true) { dialog.dismiss() })
        root.addView(header)
        canvas.onSelect = { renderBar() }
        root.addView(canvas, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12); bottomMargin = dp(12) })
        root.addView(HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        }, LinearLayout.LayoutParams(-1, dp(64)))
        renderBar()
        dialog.setContentView(root)
        dialog.setOnDismissListener { MonjaroHudLayout.editorOpen = false; onClose() }
        MonjaroHudLayout.editorOpen = true
        dialog.show()
    }

    /** The bar under the canvas: the selected widget's controls, then the widgets that can be added. */
    private fun renderBar() {
        bar.removeAllViews()
        val selected = canvas.selected
        if (selected != null) {
            val style = MonjaroHudLayout.style(activity, selected)
            bar.addView(text(title(selected), 18, Color.WHITE, bold = true), gap())
            if (selected.hasColor) {
                MonjaroHudLayout.colors.forEachIndexed { index, color ->
                    bar.addView(swatch(color, index == style.color) {
                        canvas.update(selected, MonjaroHudLayout.style(activity, selected).copy(color = index))
                        renderBar()
                    }.apply { contentDescription = activity.getString(COLOR_NAMES[index]) }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) })
                }
                bar.addView(View(activity), LinearLayout.LayoutParams(dp(12), 1))
            }
            if (selected == HudWidget.TURN_SIGNALS) {
                TurnSignalStyle.entries.forEach { look ->
                    bar.addView(pill(activity.getString(SIGNAL_NAMES[look.ordinal]), primary = look.ordinal == style.variant) {
                        canvas.update(selected, MonjaroHudLayout.style(activity, selected).copy(variant = look.ordinal))
                        renderBar()
                    }, gap(8))
                }
                bar.addView(View(activity), LinearLayout.LayoutParams(dp(12), 1))
            }
            bar.addView(pill("−") { canvas.resize(selected, -MonjaroHudLayout.SIZE_STEP) }.apply {
                contentDescription = activity.getString(R.string.settings_hud_size)
            }, gap(8))
            bar.addView(text("${style.sizePercent} %", 16, Color.WHITE), gap(8))
            bar.addView(pill("+") { canvas.resize(selected, MonjaroHudLayout.SIZE_STEP) }.apply {
                contentDescription = activity.getString(R.string.settings_hud_size)
            }, gap())
            bar.addView(pill(activity.getString(R.string.settings_hud_hide)) {
                canvas.update(selected, MonjaroHudLayout.style(activity, selected).copy(shown = false))
                canvas.select(null)
            }, gap(8))
            bar.addView(pill(activity.getString(R.string.settings_hud_reset)) {
                MonjaroHudLayout.reset(activity, selected)
                if (!MonjaroHudLayout.style(activity, selected).shown) canvas.select(null) else canvas.select(selected)
                canvas.invalidate()
            }, gap(24))
        } else {
            bar.addView(text(activity.getString(R.string.settings_hud_select_hint), 16, MUTED), gap(24))
        }
        val hidden = HudWidget.entries.filter { !MonjaroHudLayout.style(activity, it).shown }
        if (hidden.isNotEmpty()) {
            bar.addView(text(activity.getString(R.string.settings_hud_add), 16, MUTED), gap(8))
            hidden.forEach { widget ->
                bar.addView(pill("+ ${title(widget)}") {
                    canvas.update(widget, MonjaroHudLayout.style(activity, widget).copy(shown = true))
                    canvas.select(widget)
                }, gap(8))
            }
        }
    }

    private fun gap(end: Int = 16) = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(end); gravity = Gravity.CENTER_VERTICAL }

    private fun text(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun pill(label: String, primary: Boolean = false, click: () -> Unit) = Button(activity).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        setTextColor(if (primary) Color.BLACK else Color.WHITE)
        minHeight = dp(48); minimumHeight = dp(48)
        setPadding(dp(18), 0, dp(18), 0)
        stateListAnimator = null
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(if (primary) ACCENT else SURFACE)
        }
        setOnClickListener { click() }
    }

    private fun swatch(color: Int, chosen: Boolean, click: () -> Unit) = View(activity).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (chosen) setStroke(dp(4), ACCENT) else setStroke(dp(1), Color.GRAY)
        }
        isClickable = true
        setOnClickListener { click() }
    }

    /** The HUD area at the largest scale that fits, with each shown widget drawn as on the windshield. */
    private inner class HudCanvasView(context: Context) : View(context) {
        var onSelect: () -> Unit = {}
        var selected: HudWidget? = null
            private set
        private var scale = 1f
        private var originX = 0f
        private var originY = 0f
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.rgb(90, 100, 115) }
        private val grid = Paint().apply { color = Color.rgb(28, 32, 40); strokeWidth = 1f }
        private val ghost = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.rgb(110, 110, 110)
            pathEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
        }
        private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 1.5f; color = Color.argb(110, 255, 255, 255)
            pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
        }
        private val chosen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = ACCENT }
        private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT }
        private val black = Paint().apply { color = Color.BLACK }

        private var mode = Mode.NONE
        private var startX = 0f
        private var startY = 0f
        private var startStyle: HudWidgetStyle? = null
        private var startBox: HudBox? = null
        private var startDistance = 0f

        fun select(widget: HudWidget?) {
            selected = widget
            MonjaroHudLayout.selected = widget
            invalidate()
            onSelect()
        }

        fun update(widget: HudWidget, style: HudWidgetStyle) {
            MonjaroHudLayout.save(context, widget, style)
            invalidate()
        }

        fun resize(widget: HudWidget, delta: Int) {
            val style = MonjaroHudLayout.style(context, widget)
            update(widget, fitted(widget, style.copy(sizePercent = clampSize(widget, style.sizePercent + delta))))
            onSelect()
        }

        private fun clampSize(widget: HudWidget, percent: Int): Int =
            (percent / MonjaroHudLayout.SIZE_STEP * MonjaroHudLayout.SIZE_STEP)
                .coerceIn(MonjaroHudLayout.MIN_SIZE, MonjaroHudLayout.maxSize(widget))

        /** Stores the position the HUD will really use, so a widget pushed into an edge does not drift. */
        private fun fitted(widget: HudWidget, style: HudWidgetStyle): HudWidgetStyle {
            val box = MonjaroHudLayout.box(widget, style)
            return style.copy(x = box.x - MonjaroHudLayout.HUD_LEFT, y = box.y - MonjaroHudLayout.HUD_TOP)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            scale = minOf(w / MonjaroHudLayout.HUD_WIDTH.toFloat(), h / MonjaroHudLayout.HUD_HEIGHT.toFloat())
            originX = (w - MonjaroHudLayout.HUD_WIDTH * scale) / 2
            originY = (h - MonjaroHudLayout.HUD_HEIGHT * scale) / 2
        }

        private fun rect(box: HudBox) = RectF(
            originX + (box.x - MonjaroHudLayout.HUD_LEFT) * scale,
            originY + (box.y - MonjaroHudLayout.HUD_TOP) * scale,
            originX + (box.x - MonjaroHudLayout.HUD_LEFT + box.width) * scale,
            originY + (box.y - MonjaroHudLayout.HUD_TOP + box.height) * scale,
        )

        private fun shown(): List<HudWidget> {
            val list = HudWidget.entries.filter { MonjaroHudLayout.style(context, it).shown }
            // The selected widget is drawn last and found first.
            return selected?.takeIf { it in list }?.let { list - it + it } ?: list
        }

        private fun handleRect(r: RectF): RectF {
            val size = 26f * resources.displayMetrics.density
            return RectF(r.right - size / 2, r.bottom - size / 2, r.right + size / 2, r.bottom + size / 2)
        }

        override fun onDraw(c: Canvas) {
            val hud = RectF(originX, originY, originX + MonjaroHudLayout.HUD_WIDTH * scale,
                originY + MonjaroHudLayout.HUD_HEIGHT * scale)
            c.drawRect(hud, black)
            var gx = 0
            while (gx <= MonjaroHudLayout.HUD_WIDTH) {
                c.drawLine(originX + gx * scale, hud.top, originX + gx * scale, hud.bottom, grid); gx += 52
            }
            var gy = 0
            while (gy <= MonjaroHudLayout.HUD_HEIGHT) {
                c.drawLine(hud.left, originY + gy * scale, hud.right, originY + gy * scale, grid); gy += 31
            }
            // The car's own HUD content: fixed, drawn first so widgets are arranged around it.
            MonjaroHudLayout.factory.forEach { drawFactory(c, it) }
            c.drawRect(hud, border)
            val clock24 = android.text.format.DateFormat.is24HourFormat(context)
            for (widget in shown()) {
                val style = MonjaroHudLayout.style(context, widget)
                val box = MonjaroHudLayout.box(widget, style)
                val r = rect(box)
                c.save()
                c.translate(r.left, r.top)
                c.scale(scale, scale)
                val flash = MonjaroHudWidgets.samplePhase(android.os.SystemClock.elapsedRealtime())
                HudWidgetPainter.draw(c, widget, box.width.toFloat(), box.height.toFloat(), MonjaroHudLayout.color(style),
                    value = HudWidgetPainter.value(widget, VehicleHudState(), sample = true, clock24 = clock24),
                    left = flash, right = flash, variant = style.variant)
                c.restore()
                if (widget == selected) {
                    c.drawRect(r, chosen)
                    c.drawRoundRect(handleRect(r), 6f, 6f, handle)
                } else {
                    c.drawRect(r, frame)
                }
            }
            // The turn signals animate on the canvas as on the windshield.
            if (MonjaroHudLayout.style(context, HudWidget.TURN_SIGNALS).shown && isAttachedToWindow) postInvalidateDelayed(33)
        }

        private val factoryFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 76, 86) }
        private val factoryLane = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 50, 58) }
        private val factoryLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = Color.rgb(70, 76, 86)
        }
        private val factoryText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(85, 92, 104); textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
        }

        /** One fixed element of the car's HUD, in grey: it cannot be selected or moved. */
        private fun drawFactory(c: Canvas, shape: FactoryHudShape) {
            val l = originX + shape.left * scale
            val t = originY + shape.top * scale
            val w = shape.width * scale
            val h = shape.height * scale
            val cx = l + w / 2
            factoryLine.strokeWidth = 3f * scale
            when (shape.element) {
                FactoryHudElement.SIDE_LANES -> {
                    // The two outer lane lines, converging into the distance.
                    c.drawLine(l, t + h, l + w * 0.38f, t, factoryLine)
                    c.drawLine(l + w, t + h, l + w * 0.62f, t, factoryLine)
                }
                FactoryHudElement.CENTRE_LANES -> {
                    // The car's own lane: a band narrowing ahead of the car.
                    val lane = android.graphics.Path().apply {
                        moveTo(l, t + h); lineTo(l + w * 0.27f, t); lineTo(l + w * 0.73f, t); lineTo(l + w, t + h); close()
                    }
                    c.drawPath(lane, factoryLane)
                }
                FactoryHudElement.CAR -> {
                    val body = RectF(l + w * 0.12f, t + h * 0.2f, l + w * 0.88f, t + h)
                    c.drawRoundRect(body, 8f * scale, 8f * scale, factoryFill)
                    c.drawRoundRect(RectF(l + w * 0.25f, t, l + w * 0.75f, t + h * 0.45f), 6f * scale, 6f * scale, factoryFill)
                }
                FactoryHudElement.SPEEDOMETER -> {
                    factoryText.textSize = h * 0.62f
                    c.drawText("88", cx, t + h * 0.62f, factoryText)
                    factoryText.textSize = h * 0.2f
                    c.drawText("km/h", cx, t + h * 0.92f, factoryText)
                }
                FactoryHudElement.SPEED_LIMIT -> c.drawCircle(cx, t + h / 2, w / 2, ghost)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    startX = event.x; startY = event.y
                    val current = selected
                    val currentRect = current?.let { rect(MonjaroHudLayout.box(it, MonjaroHudLayout.style(context, it))) }
                    val hit = shown().asReversed().firstOrNull { widget ->
                        rect(MonjaroHudLayout.box(widget, MonjaroHudLayout.style(context, widget))).contains(event.x, event.y)
                    }
                    when {
                        current != null && currentRect != null && handleRect(currentRect).contains(event.x, event.y) -> {
                            begin(current, Mode.RESIZE)
                        }
                        hit != null -> {
                            if (hit != selected) select(hit)
                            begin(hit, Mode.DRAG)
                        }
                        else -> { select(null); mode = Mode.NONE }
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    val widget = selected
                    if (widget != null && event.pointerCount == 2) {
                        begin(widget, Mode.PINCH)
                        startDistance = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
                    }
                }
                MotionEvent.ACTION_MOVE -> move(event)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (mode != Mode.NONE) onSelect()
                    mode = Mode.NONE
                }
                MotionEvent.ACTION_POINTER_UP -> mode = Mode.NONE
            }
            return true
        }

        private fun begin(widget: HudWidget, next: Mode) {
            mode = next
            val style = MonjaroHudLayout.style(context, widget)
            startStyle = style
            startBox = MonjaroHudLayout.box(widget, style)
        }

        private fun move(event: MotionEvent) {
            val widget = selected ?: return
            val style = startStyle ?: return
            val box = startBox ?: return
            val next = when (mode) {
                Mode.DRAG -> {
                    val dx = ((event.x - startX) / scale).roundToInt() / 2 * 2
                    val dy = ((event.y - startY) / scale).roundToInt() / 2 * 2
                    style.copy(x = box.x - MonjaroHudLayout.HUD_LEFT + dx, y = box.y - MonjaroHudLayout.HUD_TOP + dy)
                }
                Mode.RESIZE -> {
                    val width = box.width + (event.x - startX) / scale
                    style.copy(sizePercent = clampSize(widget, (style.sizePercent * width / box.width).roundToInt()))
                }
                Mode.PINCH -> {
                    if (event.pointerCount < 2 || startDistance <= 0f) return
                    val distance = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
                    style.copy(sizePercent = clampSize(widget, (style.sizePercent * distance / startDistance).roundToInt()))
                }
                Mode.NONE -> return
            }
            val fitted = fitted(widget, next)
            if (fitted != MonjaroHudLayout.style(context, widget)) update(widget, fitted)
        }
    }

    private companion object {
        val BACKGROUND = Color.rgb(11, 15, 20)
        val SURFACE = Color.rgb(36, 44, 58)
        val ACCENT = Color.rgb(62, 166, 255)
        val MUTED = Color.rgb(150, 160, 175)
        val SIGNAL_NAMES = intArrayOf(
            R.string.settings_hud_signal_arrow, R.string.settings_hud_signal_chevrons,
            R.string.settings_hud_signal_dots, R.string.settings_hud_signal_sweep,
        )
        val COLOR_NAMES = intArrayOf(
            R.string.settings_hud_color_white, R.string.settings_hud_color_green, R.string.settings_hud_color_cyan,
            R.string.settings_hud_color_yellow, R.string.settings_hud_color_amber, R.string.settings_hud_color_red,
        )
    }
}

private enum class Mode { NONE, DRAG, RESIZE, PINCH }
