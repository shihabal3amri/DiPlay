package com.shilapi.xcertplay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface

/**
 * Draws a Waze alert on the HUD from [WazeAlertReader]'s boxes: an icon and the distance in the
 * widget's colour, on black (no light on the windshield). The distance is drawn as text when
 * [WazeDistance] reads it, else copied from the picture.
 *
 * Red light cameras, speed cameras and speed bumps get DiPlay's own icons, drawn as shapes at the size
 * they are shown, so they stay sharp at any widget size and tell apart at a glance: a traffic light, a
 * blue camera with a gauge, a yellow bump sign. Other alerts keep Waze's icon, copied from the picture.
 */
internal object WazeAlertPainter {
    private const val ICON_SHARE = 0.92f
    private const val TEXT_SHARE = 0.55f
    private const val GAP_SHARE = 0.15f
    /** Below this difference from the card a pixel is the card itself; at [FULL] it is fully drawn. */
    private const val FLOOR = 20
    private const val FULL = 100
    /** DiPlay's icons are designed on a 96-unit square and scaled as shapes, never as pixels. */
    private const val UNIT = 96f

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /** An icon that draws itself into a box of its aspect ratio. */
    private abstract class Art(val aspect: Float) {
        abstract fun draw(canvas: Canvas, box: RectF)

        class Copied(val bitmap: Bitmap) : Art(bitmap.width / bitmap.height.toFloat()) {
            override fun draw(canvas: Canvas, box: RectF) = canvas.drawBitmap(bitmap, null, box, bitmapPaint)
        }

        class Drawn(val shapes: (Canvas) -> Unit) : Art(1f) {
            override fun draw(canvas: Canvas, box: RectF) {
                canvas.save()
                canvas.translate(box.left, box.top)
                canvas.scale(box.width() / UNIT, box.height() / UNIT)
                shapes(canvas)
                canvas.restore()
            }
        }
    }

    /**
     * Draws [alert], read from [pixels] ([stride] wide), fitted into [width]×[height]. [distance] is the
     * distance read as text ("270 m"), drawn in DiPlay's font; without it only the icon shows.
     */
    fun draw(canvas: Canvas, width: Float, height: Float, pixels: IntArray, stride: Int,
             alert: WazeAlertReader.Alert, distance: String?, color: Int) {
        val icon = when (WazeAlertReader.type(pixels, stride, alert.icon)) {
            WazeAlertReader.Type.RED_LIGHT_CAMERA -> Art.Drawn(::redLightCamera)
            WazeAlertReader.Type.SPEED_CAMERA -> Art.Drawn(::speedCamera)
            WazeAlertReader.Type.SPEED_BUMP -> Art.Drawn(::speedBump)
            WazeAlertReader.Type.OTHER -> shape(pixels, stride, alert.icon, alert.background, tint = null)?.let(Art::Copied)
        } ?: return
        // No distance read: the icon alone. Once Waze drops the distance it shows the street name or a
        // title there, and a copied name in the distance's place reads as the distance.
        layout(canvas, width, height, icon, distance?.let { text(it, color) })
        (icon as? Art.Copied)?.bitmap?.recycle()
    }

    /** A speed-bump alert 230 m ahead, for placing the widget in the editor. */
    fun sample(canvas: Canvas, width: Float, height: Float, color: Int) =
        layout(canvas, width, height, Art.Drawn(::speedBump), text("230 m", color))

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 100f
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }
    private val textBounds = android.graphics.Rect()

    /** [label] as glyph outlines scaled to the box, so it stays sharp at any size. */
    private fun text(label: String, color: Int): Art {
        textPaint.getTextBounds(label, 0, label.length, textBounds)
        val left = textBounds.left
        val top = textBounds.top
        val inkHeight = textBounds.height().coerceAtLeast(1)
        return object : Art(textBounds.width() / inkHeight.toFloat()) {
            override fun draw(canvas: Canvas, box: RectF) {
                textPaint.color = color
                canvas.save()
                val k = box.height() / inkHeight
                canvas.translate(box.left, box.top)
                canvas.scale(k, k)
                canvas.drawText(label, -left.toFloat(), -top.toFloat(), textPaint)
                canvas.restore()
            }
        }
    }

    /**
     * Icon on the left at nearly the full height, the text after it. A long text (a title such as
     * "Red light camera" when Waze gives no distance) shrinks to fit [width]; the icon keeps its size.
     */
    private fun layout(canvas: Canvas, width: Float, height: Float, icon: Art, text: Art?) {
        val iconHeight = minOf(height * ICON_SHARE, width / icon.aspect)
        val iconWidth = iconHeight * icon.aspect
        val iconTop = (height - iconHeight) / 2
        icon.draw(canvas, RectF(0f, iconTop, iconWidth, iconTop + iconHeight))
        if (text == null) return
        val left = iconWidth + height * GAP_SHARE
        val room = width - left
        if (room <= 0f) return
        val textHeight = minOf(height * TEXT_SHARE, room / text.aspect)
        val top = (height - textHeight) / 2
        text.draw(canvas, RectF(left, top, left + textHeight * text.aspect, top + textHeight))
    }

    /** A traffic light with its red lamp lit, and a small white camera at its foot. */
    internal fun redLightCamera(c: Canvas) {
        val body = RectF(10f, 3f, 60f, 93f)
        fill.color = Color.rgb(38, 38, 38)
        c.drawRoundRect(body, 15f, 15f, fill)
        line.color = Color.WHITE
        line.strokeWidth = 5f
        c.drawRoundRect(body, 15f, 15f, line)
        fill.color = Color.rgb(255, 45, 45)
        c.drawCircle(35f, 24f, 13f, fill)
        fill.color = Color.argb(110, 255, 176, 0)
        c.drawCircle(35f, 49f, 11f, fill)
        fill.color = Color.argb(110, 0, 210, 90)
        c.drawCircle(35f, 73f, 11f, fill)
        // The camera, outlined in black so it stands apart from the light it overlaps.
        val camera = RectF(50f, 60f, 94f, 90f)
        fill.color = Color.BLACK
        c.drawRoundRect(RectF(camera.left - 4, camera.top - 11, camera.right + 2, camera.bottom + 4), 8f, 8f, fill)
        fill.color = Color.WHITE
        c.drawRoundRect(camera, 6f, 6f, fill)
        c.drawRoundRect(RectF(camera.left + 6, camera.top - 7, camera.left + 18, camera.top + 2), 2f, 2f, fill)
        fill.color = Color.rgb(25, 25, 25)
        c.drawCircle(camera.centerX() + 3, camera.centerY(), 10f, fill)
        fill.color = Color.WHITE
        c.drawCircle(camera.centerX() + 3, camera.centerY(), 3.5f, fill)
    }

    /** A blue camera on its pole, with a speedometer gauge at its foot. */
    internal fun speedCamera(c: Canvas) {
        fill.color = Color.WHITE
        c.drawRect(30f, 62f, 38f, 84f, fill)
        c.drawRoundRect(RectF(18f, 82f, 50f, 90f), 3f, 3f, fill)
        val body = RectF(6f, 18f, 72f, 64f)
        fill.color = Color.rgb(40, 185, 255)
        c.drawRoundRect(body, 10f, 10f, fill)
        line.color = Color.WHITE
        line.strokeWidth = 4f
        c.drawRoundRect(body, 10f, 10f, line)
        fill.color = Color.WHITE
        c.drawCircle(50f, 41f, 14f, fill)
        fill.color = Color.rgb(12, 45, 95)
        c.drawCircle(50f, 41f, 8f, fill)
        // The gauge: a dial with its needle well over to the right.
        fill.color = Color.rgb(20, 20, 20)
        c.drawCircle(73f, 72f, 21f, fill)
        c.drawCircle(73f, 72f, 21f, line)
        c.drawArc(RectF(60f, 59f, 86f, 85f), 150f, 240f, false, line)
        line.color = Color.rgb(255, 200, 0)
        c.drawLine(73f, 72f, 82f, 63f, line)
        fill.color = Color.WHITE
        c.drawCircle(73f, 72f, 3f, fill)
    }

    /** A yellow diamond warning sign with a black bump on its road line. */
    internal fun speedBump(c: Canvas) {
        val outer = Path().apply { moveTo(48f, 2f); lineTo(94f, 48f); lineTo(48f, 94f); lineTo(2f, 48f); close() }
        fill.color = Color.WHITE
        c.drawPath(outer, fill)
        val inner = Path().apply { moveTo(48f, 9f); lineTo(87f, 48f); lineTo(48f, 87f); lineTo(9f, 48f); close() }
        fill.color = Color.rgb(252, 190, 20)
        c.drawPath(inner, fill)
        fill.color = Color.BLACK
        c.drawArc(RectF(31f, 36f, 65f, 66f), 180f, 180f, true, fill)
        c.drawRoundRect(RectF(22f, 50f, 74f, 56f), 2f, 2f, fill)
    }

    /**
     * The part of [box] that differs from [background], trimmed: in its own colours, or in [tint] for
     * text. Null when nothing differs.
     */
    private fun shape(pixels: IntArray, stride: Int, box: WazeAlertReader.Box, background: Int, tint: Int?): Bitmap? {
        val w = box.width
        val h = box.height
        if (w <= 0 || h <= 0) return null
        val colors = IntArray(w * h)
        var top = h; var bottom = -1; var left = w; var right = -1
        for (i in colors.indices) {
            val x = i % w
            val y = i / w
            val p = pixels[(box.top + y) * stride + box.left + x]
            val alpha = ((WazeAlertReader.difference(p, background) - FLOOR) * 255 / (FULL - FLOOR)).coerceIn(0, 255)
            if (alpha == 0) continue
            colors[i] = (alpha shl 24) or ((tint ?: p) and 0xffffff)
            if (y < top) top = y; if (y > bottom) bottom = y
            if (x < left) left = x; if (x > right) right = x
        }
        if (bottom < 0) return null
        val tw = right - left + 1
        val th = bottom - top + 1
        val trimmed = IntArray(tw * th) { colors[(top + it / tw) * w + left + it % tw] }
        return Bitmap.createBitmap(trimmed, tw, th, Bitmap.Config.ARGB_8888)
    }
}
