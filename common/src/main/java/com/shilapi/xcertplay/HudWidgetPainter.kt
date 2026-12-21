package com.shilapi.xcertplay

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Draws one HUD widget into a box: the same drawing on the windshield and on the editor's canvas.
 * Values come from the car; while editing, a missing value is replaced by a sample.
 */
internal object HudWidgetPainter {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    /** Fuel left, litres with one decimal ("45.4 L"). */
    fun fuelText(liters: Float): String = String.format(Locale.US, "%.1f L", liters)

    /** The KX11's fuel tank, litres. */
    private const val TANK_LITERS = 62f
    const val FUEL_LOW_COLOR = 0xFFFFB300.toInt()
    const val FUEL_EMPTY_COLOR = 0xFFFF3B30.toInt()

    /**
     * The fuel widget's colour for [liters] left: the driver's colour above a quarter of the tank, amber
     * below a quarter (15.5 L), red below an eighth (7.75 L, about where the car's low-fuel lamp comes on).
     */
    fun fuelColor(liters: Float?, base: Int): Int {
        val share = (liters ?: return base) / TANK_LITERS
        return when {
            share < 0.125f -> FUEL_EMPTY_COLOR
            share < 0.25f -> FUEL_LOW_COLOR
            else -> base
        }
    }

    fun distanceText(km: Float): String = groups(km.roundToInt()) + " km"

    fun rpmText(rpm: Float): String = groups((rpm / 50f).roundToInt() * 50) + " rpm"

    fun temperatureText(celsius: Float): String = "${celsius.roundToInt()}°C"

    private fun groups(value: Int): String = String.format(Locale.US, "%,d", value).replace(',', ' ')

    /** "17:43" on a 24-hour car, "5:43 PM" on a 12-hour one. */
    internal fun clockText(time: Date, clock24: Boolean): String =
        SimpleDateFormat(if (clock24) "HH:mm" else "h:mm a", Locale.US).format(time)

    /** The text a value widget shows now, or null when the car has not given it and this is not a sample. */
    fun value(widget: HudWidget, state: VehicleHudState, sample: Boolean, clock24: Boolean): String? = when (widget) {
        HudWidget.FUEL -> state.fuelLiters?.let(::fuelText) ?: "45.4 L".takeIf { sample }
        HudWidget.RANGE -> state.rangeKm?.let(::distanceText) ?: "540 km".takeIf { sample }
        HudWidget.ODOMETER -> state.odometerKm?.let(::distanceText) ?: "12 345 km".takeIf { sample }
        HudWidget.GEAR -> state.gear?.toString() ?: "D".takeIf { sample }
        HudWidget.OUTSIDE_TEMP -> state.outsideCelsius?.let(::temperatureText) ?: "24°C".takeIf { sample }
        HudWidget.RPM -> state.rpm?.let(::rpmText) ?: "1 800 rpm".takeIf { sample }
        HudWidget.CLOCK -> clockText(Date(), clock24)
        else -> null
    }

    /**
     * Draws [widget] in a [width]×[height] box at the canvas origin. [left] and [right] are the turn
     * signals' progress through the current lamp flash (0 to 1), or null while that lamp is off;
     * [variant] is their [TurnSignalStyle]. [value] is a value widget's text.
     */
    fun draw(canvas: Canvas, widget: HudWidget, width: Float, height: Float, color: Int,
             value: String? = null, left: Float? = null, right: Float? = null, variant: Int = 0) {
        when (widget) {
            HudWidget.TURN_SIGNALS -> {
                val style = TurnSignalStyle.entries.getOrElse(variant) { TurnSignalStyle.ARROW }
                left?.let { signal(canvas, style, width, height, color, it, mirrored = false) }
                right?.let { signal(canvas, style, width, height, color, it, mirrored = true) }
            }
            HudWidget.NAV_CARD -> sampleCard(canvas, width, height, color)
            HudWidget.SPEED_LIMIT -> sampleBadge(canvas, width, height)
            HudWidget.WAZE_ALERT -> WazeAlertPainter.sample(canvas, width, height, color)
            HudWidget.LANES -> lanes(canvas, width, height, color, sampleLanes)
            HudWidget.FUEL -> value?.let { fuel(canvas, it, width, height, color) }
            HudWidget.CLOCK -> value?.let { clock(canvas, it, width, height, color) }
            else -> value?.let { valueText(canvas, it, width, height, color) }
        }
    }

    /** How wide one side's signal is for [style], at height [h]. */
    fun signalWidth(style: TurnSignalStyle, h: Float): Float = when (style) {
        TurnSignalStyle.ARROW, TurnSignalStyle.SWEEP -> h * 1.1f
        TurnSignalStyle.CHEVRONS -> h * 1.75f
        TurnSignalStyle.DOTS -> h * 1.9f
    }

    /**
     * One side's signal, pointing left; the right one is its mirror image at the widget's right end.
     * Animated styles light from the inside out over the first part of each flash.
     */
    private fun signal(canvas: Canvas, style: TurnSignalStyle, width: Float, h: Float, color: Int, progress: Float,
                       mirrored: Boolean) {
        canvas.save()
        if (mirrored) {
            canvas.translate(width, 0f)
            canvas.scale(-1f, 1f)
        }
        val w = signalWidth(style, h)
        when (style) {
            TurnSignalStyle.ARROW -> arrow(canvas, width, h, color, left = true)
            TurnSignalStyle.SWEEP -> {
                // The arrow fills from its inner end to its tip.
                val reveal = (progress / SWEEP_SHARE).coerceIn(0f, 1f)
                canvas.save()
                canvas.clipRect(w * (1f - reveal), 0f, w, h)
                arrow(canvas, width, h, color, left = true)
                canvas.restore()
            }
            TurnSignalStyle.CHEVRONS -> {
                val count = 3
                val step = w / count
                for (i in 0 until count) {
                    // i = 0 is the innermost chevron; each lights a little after the one inside it.
                    val alpha = lamp(progress, i, count)
                    val x = w - (i + 1) * step
                    chevron(canvas, x, step, h, color, alpha)
                }
            }
            TurnSignalStyle.DOTS -> {
                val count = 4
                val step = w / count
                val r = minOf(step * 0.36f, h * 0.24f)
                for (i in 0 until count) {
                    val alpha = lamp(progress, i, count)
                    val cx = w - (i + 0.5f) * step
                    glow.style = Paint.Style.FILL
                    glow.color = color
                    glow.alpha = (alpha * GLOW_ALPHA).toInt()
                    canvas.drawCircle(cx, h / 2, r * 1.6f, glow)
                    paint.color = color
                    paint.alpha = (alpha * 255).toInt()
                    canvas.drawCircle(cx, h / 2, r, paint)
                }
                paint.alpha = 255
            }
        }
        canvas.restore()
    }

    /** Brightness of part [i] of [count] at [progress]: a faint outline until it lights, then full. */
    internal fun lamp(progress: Float, i: Int, count: Int): Float {
        val start = SWEEP_SHARE * i / count
        val rise = SWEEP_SHARE / count
        return (UNLIT + (1f - UNLIT) * ((progress - start) / rise).coerceIn(0f, 1f))
    }

    private fun chevron(canvas: Canvas, x: Float, step: Float, h: Float, color: Int, alpha: Float) {
        path.reset()
        val tip = x + step * 0.12f
        val back = x + step * 0.82f
        path.moveTo(back, h * 0.08f)
        path.lineTo(tip, h / 2)
        path.lineTo(back, h * 0.92f)
        glow.style = Paint.Style.STROKE
        glow.color = color
        glow.alpha = (alpha * GLOW_ALPHA).toInt()
        glow.strokeWidth = h * 0.34f
        canvas.drawPath(path, glow)
        stroke.color = color
        stroke.alpha = (alpha * 255).toInt()
        stroke.strokeWidth = h * 0.18f
        canvas.drawPath(path, stroke)
        stroke.alpha = 255
    }

    /** Share of a flash over which the animation plays; the rest holds every part lit. */
    private const val SWEEP_SHARE = 0.75f
    private const val UNLIT = 0.12f
    private const val GLOW_ALPHA = 70
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun arrow(canvas: Canvas, width: Float, h: Float, color: Int, left: Boolean) {
        val w = h * 1.1f
        val x0 = if (left) 0f else width - w
        path.reset()
        if (left) {
            path.moveTo(x0, h / 2)
            path.lineTo(x0 + w * 0.5f, 0f)
            path.lineTo(x0 + w * 0.5f, h * 0.28f)
            path.lineTo(x0 + w, h * 0.28f)
            path.lineTo(x0 + w, h * 0.72f)
            path.lineTo(x0 + w * 0.5f, h * 0.72f)
            path.lineTo(x0 + w * 0.5f, h)
        } else {
            path.moveTo(x0 + w, h / 2)
            path.lineTo(x0 + w * 0.5f, 0f)
            path.lineTo(x0 + w * 0.5f, h * 0.28f)
            path.lineTo(x0, h * 0.28f)
            path.lineTo(x0, h * 0.72f)
            path.lineTo(x0 + w * 0.5f, h * 0.72f)
            path.lineTo(x0 + w * 0.5f, h)
        }
        path.close()
        paint.color = color
        canvas.drawPath(path, paint)
    }

    private fun valueText(canvas: Canvas, value: String, width: Float, height: Float, color: Int, left: Float = 0f) {
        text.color = color
        text.textAlign = Paint.Align.LEFT
        text.textSize = height * 0.82f
        val fit = (width - left) / text.measureText(value)
        if (fit < 1f) text.textSize *= fit
        canvas.drawText(value, left, height * 0.8f, text)
    }

    /** The time, with AM or PM at three-quarter size after it, so the digits stay as large as the other widgets. */
    private fun clock(canvas: Canvas, value: String, width: Float, height: Float, color: Int) {
        val time = value.substringBefore(' ')
        val suffix = value.substringAfter(' ', "")
        if (suffix.isEmpty()) return valueText(canvas, value, width, height, color)
        text.color = color
        text.textAlign = Paint.Align.LEFT
        text.textSize = height * 0.82f
        val gap = text.textSize * 0.12f
        val timeWidth = text.measureText(time)
        val small = text.textSize * 0.75f
        text.textSize = small
        val suffixWidth = text.measureText(suffix)
        val fit = (width / (timeWidth + gap + suffixWidth)).coerceAtMost(1f)
        text.textSize = height * 0.82f * fit
        canvas.drawText(time, 0f, height * 0.8f, text)
        text.textSize = small * fit
        canvas.drawText(suffix, (timeWidth + gap) * fit, height * 0.8f, text)
    }

    /** A fuel pump, then the litres, so the number reads as fuel. */
    private fun fuel(canvas: Canvas, value: String, width: Float, height: Float, color: Int) {
        val s = height * 0.74f
        val top = (height - s) / 2
        stroke.color = color
        stroke.strokeWidth = s * 0.11f
        // The pump: an outlined body with a filled window at the top.
        canvas.drawRoundRect(s * 0.06f, top + s * 0.06f, s * 0.56f, top + s * 0.97f, s * 0.07f, s * 0.07f, stroke)
        paint.color = color
        canvas.drawRect(s * 0.17f, top + s * 0.17f, s * 0.45f, top + s * 0.4f, paint)
        // The hose: out of the body's side, down, and back to the nozzle hook.
        path.reset()
        path.moveTo(s * 0.56f, top + s * 0.3f)
        path.lineTo(s * 0.72f, top + s * 0.3f)
        path.lineTo(s * 0.84f, top + s * 0.44f)
        path.lineTo(s * 0.84f, top + s * 0.8f)
        path.quadTo(s * 0.84f, top + s * 0.9f, s * 0.75f, top + s * 0.9f)
        path.quadTo(s * 0.66f, top + s * 0.9f, s * 0.66f, top + s * 0.8f)
        path.lineTo(s * 0.66f, top + s * 0.58f)
        canvas.drawPath(path, stroke)
        valueText(canvas, value, width, height, color, left = s * 0.84f + s * 0.06f + height * 0.18f)
    }

    /** The turn card's sample: a turn arrow, a distance and a road, scaled to the card. */
    fun sampleCard(canvas: Canvas, width: Float, height: Float, color: Int) {
        val k = height / HudWidget.NAV_CARD.baseHeight
        canvas.save()
        canvas.scale(k, k)
        stroke.color = color
        // The live card's layout (MonjaroHudGuidancePreview's GUIDE_*): arrow left, distance and road beside it.
        stroke.strokeWidth = 12f
        path.reset()
        path.moveTo(40f, 100f); path.lineTo(40f, 50f); path.lineTo(80f, 50f)
        canvas.drawPath(path, stroke)
        paint.color = color
        path.reset()
        path.moveTo(80f, 26f); path.lineTo(106f, 50f); path.lineTo(80f, 74f); path.close()
        canvas.drawPath(path, paint)
        text.color = color
        text.textAlign = Paint.Align.LEFT
        text.textSize = 33f
        canvas.drawText("250 m", 125f, 62f, text)
        text.textSize = 19f
        canvas.drawText("Sample road", 125f, 91f, text)
        text.textSize = 17f
        canvas.drawText("then", 125f, 124f, text)
        // The next maneuver: a small left turn.
        val x = 125f + text.measureText("then") + 14f
        stroke.strokeWidth = 4f
        path.reset()
        path.moveTo(x + 14f, 128f); path.lineTo(x + 14f, 112f); path.lineTo(x + 6f, 112f)
        canvas.drawPath(path, stroke)
        path.reset()
        path.moveTo(x + 6f, 105f); path.lineTo(x - 2f, 112f); path.lineTo(x + 6f, 119f); path.close()
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    /** Three lanes, the right one turning right and recommended: for placing the lane widget. */
    val sampleLanes = listOf(
        com.shilapi.xcertplay.iap2.message.LaneGuidanceLane(0, 1, 0, null),
        com.shilapi.xcertplay.iap2.message.LaneGuidanceLane(1, 2, 0, null),
        com.shilapi.xcertplay.iap2.message.LaneGuidanceLane(2, 2, 45, null),
    )

    /**
     * The lane strip as shapes, centred in [width]×[height]: one arrow per lane, bent by its angle; the
     * lanes to take in [color], the others dimmed.
     */
    fun lanes(canvas: Canvas, width: Float, height: Float, color: Int,
              lanes: List<com.shilapi.xcertplay.iap2.message.LaneGuidanceLane>) {
        val shown = lanes.take(MAX_LANES)
        if (shown.isEmpty()) return
        val cell = minOf(width / shown.size, height * 0.9f)
        val left = (width - cell * shown.size) / 2
        val dim = Color.argb(140, Color.red(color), Color.green(color), Color.blue(color))
        stroke.strokeWidth = maxOf(2f, height * 0.09f)
        shown.forEachIndexed { i, lane ->
            stroke.color = if (lane.recommended) color else dim
            val cx = left + cell * (i + 0.5f)
            val bend = (lane.highlightAngle ?: lane.angle).coerceIn(-90, 90) / 90f * cell * 0.32f
            val bottom = height * 0.94f
            val knee = height * 0.5f
            val tip = height * 0.12f
            val head = height * 0.2f
            path.reset()
            path.moveTo(cx, bottom); path.lineTo(cx, knee); path.lineTo(cx + bend, tip)
            canvas.drawPath(path, stroke)
            // The arrowhead, turned along the last segment.
            val angle = kotlin.math.atan2((tip - knee).toDouble(), bend.toDouble())
            for (side in listOf(-1, 1)) {
                val a = angle + Math.PI + side * Math.PI / 5
                canvas.drawLine(cx + bend, tip, cx + bend + (head * kotlin.math.cos(a)).toFloat(),
                    tip + (head * kotlin.math.sin(a)).toFloat(), stroke)
            }
        }
    }

    private const val MAX_LANES = 7

    /** DiPlay's speed-limit badge with a sample limit. */
    fun sampleBadge(canvas: Canvas, width: Float, height: Float) {
        val r = minOf(width, height) / 2f
        val cx = width / 2f
        val cy = height / 2f
        val ring = r * 6f / 32f
        paint.color = Color.WHITE
        canvas.drawCircle(cx, cy, r - ring - 1f, paint)
        stroke.color = Color.rgb(230, 30, 30)
        stroke.strokeWidth = ring
        canvas.drawCircle(cx, cy, r - ring / 2 - 1f, stroke)
        text.color = Color.BLACK
        text.textAlign = Paint.Align.CENTER
        text.textSize = r * 30f / 32f
        val bounds = android.graphics.Rect()
        text.getTextBounds("80", 0, 2, bounds)
        canvas.drawText("80", cx, cy - bounds.exactCenterY(), text)
    }
}
