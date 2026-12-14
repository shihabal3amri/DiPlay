package com.shihab.diplay.passenger

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View

/**
 * The full-screen CarPlay "Now Playing" page for the KX11 passenger screen ([PassengerActivity]):
 * the playing app's name, its place in the queue, the cover, title, artist, album, progress and previous /
 * play-pause / next, or the current CarPlay call with answer and end. Icons and numbers only, so it needs
 * no translation. No shuffle or repeat: CarPlay has no remote button for them.
 */
@SuppressLint("ViewConstructor")
internal class PassengerNowPlayingView(context: Context) : View(context) {
    interface Actions {
        fun previous()
        fun playPause()
        fun next()
        fun answer()
        fun endCall()
    }

    var actions: Actions? = null
    /** Whether a CarPlay session runs; without one the page shows only a dimmed note. */
    var session = false
        set(value) { field = value; invalidate() }
    var card: Card? = null
        set(value) {
            // The iPhone's own report replaces the guess made at the tap.
            if ((value as? Card.Music)?.playing != (field as? Card.Music)?.playing) expectedPlaying = null
            field = value; invalidate()
        }
    var album: String? = null
        set(value) { field = value; invalidate() }
    /** The app that plays, as the iPhone names it ("Spotify"). */
    var appName: String? = null
        set(value) { field = value; invalidate() }
    /** The track's place in the queue, counted from 0, and the queue's length. */
    var queueIndex: Long? = null
        set(value) { field = value; invalidate() }
    var queueCount: Long? = null
        set(value) { field = value; invalidate() }
    /** The CarPlay cover; owned by the shared cache, only drawn here. */
    var artwork: Bitmap? = null
        set(value) { field = value; invalidate() }

    private val background = Paint().apply { color = Color.rgb(10, 12, 16) }
    private val scrim = Paint().apply { color = Color.argb(215, 10, 12, 16) }
    private val buttonFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 255, 255) }
    private val playFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val green = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 194, 106) }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(229, 72, 77) }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val darkIcon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(10, 12, 16); style = Paint.Style.FILL }
    private val handset = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(40, 255, 255, 255) }
    private val progressTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 255, 255, 255) }
    private val progressFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; isFakeBoldText = true }
    private val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 255, 255, 255) }
    private val albumPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 255, 255, 255) }
    private val timePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255) }
    private val sourcePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 255, 255, 255) }


    private enum class Button { PREVIOUS, PLAY_PAUSE, NEXT, ANSWER, END }
    private val buttons = LinkedHashMap<Button, RectF>()
    /** The button under the finger, drawn pressed until the finger lifts. */
    private var pressed: Button? = null
    /** Play or pause as tapped, shown until the iPhone reports the change or [EXPECT_MS] pass. */
    private var expectedPlaying: Boolean? = null
    private var expectedAt = 0L
    private val pressedRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 255, 255, 255) }
    private val rect = RectF()
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val current = card
        val art = artwork?.takeUnless { it.isRecycled }?.takeIf { current is Card.Music }

        // The cover fills the page behind a dark scrim, as on the iPhone's Now Playing screen.
        canvas.drawRect(0f, 0f, w, h, background)
        if (art != null) {
            val scale = maxOf(w / art.width, h / art.height)
            val bw = art.width * scale
            val bh = art.height * scale
            rect.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2)
            canvas.drawBitmap(art, null, rect, null)
            canvas.drawRect(0f, 0f, w, h, scrim)
        }

        val margin = h * 0.12f
        val side = minOf(h - 2 * margin, w * 0.42f)
        val top = (h - side) / 2
        rect.set(margin, top, margin + side, top + side)
        val corner = side * 0.06f
        when {
            current is Card.Music && art != null -> {
                canvas.save()
                path.reset(); path.addRoundRect(rect, corner, corner, Path.Direction.CW)
                canvas.clipPath(path)
                canvas.drawBitmap(art, null, rect, null)
                canvas.restore()
            }
            current != null && current.isCall -> {
                canvas.drawRoundRect(rect, corner, corner, green)
                drawHandset(canvas, rect.centerX(), rect.centerY(), side * 0.32f, -45f)
            }
            else -> {
                canvas.drawRoundRect(rect, corner, corner, placeholder)
                drawNote(canvas, rect)
            }
        }

        buttons.clear()
        if (!session) return
        val left = margin * 2 + side
        val right = w - margin
        val column = (right - left).coerceAtLeast(0f)
        titlePaint.textSize = side * 0.11f
        artistPaint.textSize = side * 0.075f
        albumPaint.textSize = side * 0.06f
        timePaint.textSize = side * 0.05f
        sourcePaint.textSize = side * 0.05f

        val (title, subtitle, third) = lines(current)
        if (current is Card.Music) drawSource(canvas, left, right, top + side * 0.05f)
        drawLine(canvas, title, titlePaint, left, top + side * 0.19f, column)
        drawLine(canvas, subtitle, artistPaint, left, top + side * 0.31f, column)
        drawLine(canvas, third, albumPaint, left, top + side * 0.41f, column)
        if (current is Card.Music) drawProgress(canvas, current, left, right, top + side * 0.55f)

        val controlsY = top + side * 0.83f
        val centerX = left + column / 2
        val big = side * 0.11f
        val small = side * 0.085f
        val spacing = side * 0.33f
        when (current) {
            is Card.IncomingCall -> {
                place(Button.END, centerX - spacing / 2, controlsY, big)
                place(Button.ANSWER, centerX + spacing / 2, controlsY, big)
            }
            is Card.OutgoingCall, is Card.InCall -> place(Button.END, centerX, controlsY, big)
            else -> {
                place(Button.PREVIOUS, centerX - spacing, controlsY, small)
                place(Button.PLAY_PAUSE, centerX, controlsY, big)
                place(Button.NEXT, centerX + spacing, controlsY, small)
            }
        }
        for ((button, area) in buttons) drawButton(canvas, button, area, current)
    }

    /** The app's name on the left and "3 / 12" on the right, above the title. */
    private fun drawSource(canvas: Canvas, left: Float, right: Float, baseline: Float) {
        val index = queueIndex
        val count = queueCount
        val queue = if (index != null && count != null && count > 1 && index in 0 until count) "${index + 1} / $count" else ""
        val queueWidth = if (queue.isEmpty()) 0f else sourcePaint.measureText(queue)
        if (queue.isNotEmpty()) canvas.drawText(queue, right - queueWidth, baseline, sourcePaint)
        val name = appName.orEmpty()
        val room = right - left - (if (queue.isEmpty()) 0f else queueWidth + sourcePaint.textSize)
        drawLine(canvas, name, sourcePaint, left, baseline, room)
    }

    private fun place(button: Button, cx: Float, cy: Float, radius: Float) {
        buttons[button] = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
    }

    private fun drawLine(canvas: Canvas, text: String, paint: TextPaint, x: Float, baseline: Float, width: Float) {
        if (text.isEmpty() || width <= 0f) return
        val fitted = TextUtils.ellipsize(text, paint, width, TextUtils.TruncateAt.END)
        canvas.drawText(fitted, 0, fitted.length, x, baseline, paint)
    }

    private fun lines(card: Card?): Triple<String, String, String> = when (card) {
        null -> Triple("", "", "")
        is Card.IncomingCall -> Triple(card.name, "…", "")
        is Card.OutgoingCall -> Triple(card.name, "…", "")
        // CarPlayCallState stamps the connect time with the wall clock.
        is Card.InCall -> Triple(card.name,
            card.activeSinceMillis?.let { Card.duration(System.currentTimeMillis() - it) } ?: "", "")
        is Card.Music -> Triple(card.title.ifBlank { card.artist },
            if (card.title.isBlank()) "" else card.artist, album.orEmpty())
    }

    private fun drawProgress(canvas: Canvas, music: Card.Music, left: Float, right: Float, barTop: Float) {
        val position = music.position(SystemClock.elapsedRealtime()) ?: return
        val duration = music.durationMillis?.takeIf { it > 0L }
        val bar = (height * 0.008f).coerceAtLeast(4f)
        if (duration != null && right > left) {
            rect.set(left, barTop, right, barTop + bar)
            canvas.drawRoundRect(rect, bar / 2, bar / 2, progressTrack)
            rect.right = left + (right - left) * (position.toFloat() / duration).coerceIn(0f, 1f)
            canvas.drawRoundRect(rect, bar / 2, bar / 2, progressFill)
        }
        val baseline = barTop + bar + timePaint.textSize * 1.4f
        canvas.drawText(Card.duration(position), left, baseline, timePaint)
        if (duration != null) {
            val label = "-" + Card.duration(duration - position)
            canvas.drawText(label, right - timePaint.measureText(label), baseline, timePaint)
        }
    }

    private fun drawButton(canvas: Canvas, button: Button, area: RectF, card: Card?) {
        val cx = area.centerX()
        val cy = area.centerY()
        val r = area.width() / 2
        if (button == pressed) canvas.drawCircle(cx, cy, r * 1.22f, pressedRing)
        when (button) {
            Button.ANSWER -> { canvas.drawCircle(cx, cy, r, green); drawHandset(canvas, cx, cy, r, -45f) }
            Button.END -> { canvas.drawCircle(cx, cy, r, red); drawHandset(canvas, cx, cy, r, 135f) }
            Button.PREVIOUS, Button.NEXT -> {
                canvas.drawCircle(cx, cy, r, buttonFill)
                val s = r * 0.42f
                val dir = if (button == Button.NEXT) 1 else -1
                path.reset()
                path.moveTo(cx - dir * s, cy - s); path.lineTo(cx + dir * s * 0.6f, cy); path.lineTo(cx - dir * s, cy + s); path.close()
                canvas.drawPath(path, icon)
                rect.set(cx + dir * s * 0.6f - s * 0.12f, cy - s, cx + dir * s * 0.6f + s * 0.12f, cy + s)
                rect.sort(); canvas.drawRect(rect, icon)
            }
            Button.PLAY_PAUSE -> {
                canvas.drawCircle(cx, cy, r, playFill)
                val s = r * 0.42f
                if (shownPlaying(card)) {
                    canvas.drawRect(cx - s * 0.75f, cy - s, cx - s * 0.25f, cy + s, darkIcon)
                    canvas.drawRect(cx + s * 0.25f, cy - s, cx + s * 0.75f, cy + s, darkIcon)
                } else {
                    path.reset()
                    path.moveTo(cx - s * 0.6f, cy - s); path.lineTo(cx + s, cy); path.lineTo(cx - s * 0.6f, cy + s); path.close()
                    canvas.drawPath(path, darkIcon)
                }
            }
        }
    }

    /** A telephone handset: a curved grip with two pads, rotated by [degrees]. */
    private fun drawHandset(canvas: Canvas, cx: Float, cy: Float, r: Float, degrees: Float) {
        canvas.save()
        canvas.rotate(degrees, cx, cy)
        val s = r * 0.5f
        handset.strokeWidth = s * 0.34f
        val area = RectF(cx - s, cy - s, cx + s, cy + s)
        canvas.drawArc(area, 200f, 140f, false, handset)
        canvas.drawCircle(cx - s * 0.86f, cy - s * 0.2f, s * 0.3f, icon)
        canvas.drawCircle(cx + s * 0.86f, cy - s * 0.2f, s * 0.3f, icon)
        canvas.restore()
    }

    private fun drawNote(canvas: Canvas, area: RectF) {
        val s = area.width() * 0.16f
        val cx = area.centerX()
        val cy = area.centerY()
        val paint = if (session) icon else placeholder
        canvas.drawCircle(cx - s * 0.4f, cy + s * 0.7f, s * 0.45f, paint)
        canvas.drawRect(cx - s * 0.02f, cy - s, cx + s * 0.16f, cy + s * 0.7f, paint)
        canvas.drawRect(cx - s * 0.02f, cy - s, cx + s * 0.8f, cy - s * 0.7f, paint)
    }

    private fun shownPlaying(card: Card?): Boolean {
        val expected = expectedPlaying
        if (expected != null && SystemClock.elapsedRealtime() - expectedAt < EXPECT_MS) return expected
        return (card as? Card.Music)?.playing == true
    }

    private fun buttonAt(x: Float, y: Float): Button? = buttons.entries.firstOrNull { (_, area) ->
        // A finger-sized target around each round button.
        val slop = area.width() * 0.4f
        x in area.left - slop..area.right + slop && y in area.top - slop..area.bottom + slop
    }?.key

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = buttonAt(event.x, event.y)
                if (pressed != null) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val held = pressed ?: return true
                if (buttonAt(event.x, event.y) != held) { pressed = null; invalidate() }
            }
            MotionEvent.ACTION_CANCEL -> if (pressed != null) { pressed = null; invalidate() }
            MotionEvent.ACTION_UP -> {
                val hit = pressed ?: return true
                pressed = null
                playSoundEffect(SoundEffectConstants.CLICK)
                if (hit == Button.PLAY_PAUSE) {
                    expectedPlaying = !shownPlaying(card)
                    expectedAt = SystemClock.elapsedRealtime()
                }
                invalidate()
                val actions = actions ?: return true
                when (hit) {
                    Button.PREVIOUS -> actions.previous()
                    Button.PLAY_PAUSE -> actions.playPause()
                    Button.NEXT -> actions.next()
                    Button.ANSWER -> actions.answer()
                    Button.END -> actions.endCall()
                }
            }
        }
        return true
    }

    private companion object {
        const val EXPECT_MS = 3_000L
    }
}
