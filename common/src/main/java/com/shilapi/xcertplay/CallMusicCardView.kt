package com.shilapi.xcertplay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import com.shilapi.xcertplay.hud.CallMusicCard

/**
 * DiPlay's call/music card, drawn on a Canvas like the cluster views. Icons only, so it needs no
 * translation: a green handset answers, a red one declines or ends, and the usual previous, play/pause
 * and next symbols control music. Without [touchable] (the cluster) it shows no buttons.
 */
@SuppressLint("ViewConstructor")
internal class CallMusicCardView(context: Context, private val touchable: Boolean,
                                 private val expanded: Boolean = false) : View(context) {
    interface Actions {
        fun previous()
        fun playPause()
        fun next()
        fun answer()
        fun endCall()
        fun open()
    }

    var actions: Actions? = null
    var card: CallMusicCard? = null
        set(value) { field = value; updateTicker(); invalidate() }
    /** The CarPlay cover; owned by the shared cache, only drawn here. */
    var artwork: Bitmap? = null
        set(value) { field = value; invalidate() }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 24, 27, 34) }
    private val buttonFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 255, 255, 255) }
    private val green = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 194, 106) }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(229, 72, 77) }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val handset = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val placeholder = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 255, 255) }
    private val progressTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(75, 255, 255, 255) }
    private val progressFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(52, 211, 153) }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = dp(if (expanded) 26f else 20f); isFakeBoldText = true
    }
    private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(185, 255, 255, 255); textSize = dp(if (expanded) 18f else 16f)
    }
    private val timePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(170, 255, 255, 255); textSize = dp(14f)
    }

    private enum class Button { PREVIOUS, PLAY_PAUSE, NEXT, ANSWER, END }
    private val buttons = LinkedHashMap<Button, RectF>()
    private val rect = RectF()
    private val path = Path()

    // A call timer or passenger playback position counts every second while visible.
    private val ticker = object : Runnable {
        override fun run() { invalidate(); postDelayed(this, 1_000L) }
    }

    private fun updateTicker() {
        removeCallbacks(ticker)
        val live = card is CallMusicCard.InCall ||
            (expanded && (card as? CallMusicCard.Music)?.let { it.playing && it.elapsedMillis != null } == true)
        if (live && isAttachedToWindow) postDelayed(ticker, 1_000L)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); updateTicker() }
    override fun onDetachedFromWindow() { removeCallbacks(ticker); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val current = card ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = h * 0.22f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, background)

        val pad = h * 0.14f
        val side = h - 2 * pad
        // Leading image: the cover for music, a handset badge for a call.
        rect.set(pad, pad, pad + side, pad + side)
        val art = artwork?.takeUnless { it.isRecycled }
        if (current is CallMusicCard.Music && art != null) {
            canvas.save()
            path.reset(); path.addRoundRect(rect, side * 0.16f, side * 0.16f, Path.Direction.CW)
            canvas.clipPath(path)
            canvas.drawBitmap(art, null, rect, null)
            canvas.restore()
        } else {
            canvas.drawRoundRect(rect, side * 0.16f, side * 0.16f, if (current.isCall) green else placeholder)
            if (current.isCall) drawHandset(canvas, rect.centerX(), rect.centerY(), side * 0.5f, -45f)
            else drawNote(canvas, rect)
        }

        layoutButtons(current, w, h, pad)
        val textStart = pad * 2 + side
        val textEnd = (buttons.values.minOfOrNull { it.left } ?: w) - pad
        val available = (textEnd - textStart).coerceAtLeast(0f)
        val (title, subtitle) = lines(current)
        val titleText = TextUtils.ellipsize(title, titlePaint, available, TextUtils.TruncateAt.END)
        val subtitleText = TextUtils.ellipsize(subtitle, subtitlePaint, available, TextUtils.TruncateAt.END)
        if (expanded) {
            canvas.drawText(titleText, 0, titleText.length, textStart, h * 0.42f, titlePaint)
            canvas.drawText(subtitleText, 0, subtitleText.length, textStart, h * 0.62f, subtitlePaint)
            if (current is CallMusicCard.Music) drawPlaybackProgress(canvas, current, textStart, textEnd, h)
        } else {
            val block = titlePaint.textSize + subtitlePaint.textSize * 1.3f
            val top = (h - block) / 2 - titlePaint.ascent() * 0.1f
            canvas.drawText(titleText, 0, titleText.length, textStart, top + titlePaint.textSize, titlePaint)
            canvas.drawText(subtitleText, 0, subtitleText.length, textStart, top + titlePaint.textSize + subtitlePaint.textSize * 1.3f, subtitlePaint)
        }

        for ((button, area) in buttons) drawButton(canvas, button, area, current)
    }

    private fun drawPlaybackProgress(canvas: Canvas, music: CallMusicCard.Music,
                                     left: Float, right: Float, height: Float) {
        val position = music.position(android.os.SystemClock.elapsedRealtime()) ?: return
        val duration = music.durationMillis?.takeIf { it > 0L }
        val label = CallMusicCard.duration(position) +
            (duration?.let { " / " + CallMusicCard.duration(it) } ?: "")
        canvas.drawText(label, left, height * 0.78f, timePaint)
        if (duration != null && right > left) {
            val barTop = height * 0.86f
            val barBottom = barTop + dp(4f)
            rect.set(left, barTop, right, barBottom)
            canvas.drawRoundRect(rect, dp(2f), dp(2f), progressTrack)
            rect.right = left + (right - left) * (position.toFloat() / duration).coerceIn(0f, 1f)
            canvas.drawRoundRect(rect, dp(2f), dp(2f), progressFill)
        }
    }

    private fun lines(card: CallMusicCard): Pair<String, String> = when (card) {
        is CallMusicCard.IncomingCall -> card.name to "…"
        is CallMusicCard.OutgoingCall -> card.name to "…"
        // CarPlayCallState stamps the connect time with the wall clock.
        is CallMusicCard.InCall -> card.name to (card.activeSinceMillis
            ?.let { CallMusicCard.duration(System.currentTimeMillis() - it) } ?: "")
        is CallMusicCard.Music -> card.title.ifBlank { card.artist } to (if (card.title.isBlank()) "" else card.artist)
    }

    private fun layoutButtons(card: CallMusicCard, w: Float, h: Float, pad: Float) {
        buttons.clear()
        if (!touchable) return
        val size = h - 2 * pad
        val gap = pad * 0.8f
        val order = when (card) {
            is CallMusicCard.IncomingCall -> listOf(Button.END, Button.ANSWER)
            is CallMusicCard.OutgoingCall, is CallMusicCard.InCall -> listOf(Button.END)
            is CallMusicCard.Music -> listOf(Button.PREVIOUS, Button.PLAY_PAUSE, Button.NEXT)
        }
        var right = w - pad
        for (button in order.asReversed()) {
            buttons[button] = RectF(right - size, pad, right, pad + size)
            right -= size + gap
        }
    }

    private fun drawButton(canvas: Canvas, button: Button, area: RectF, card: CallMusicCard) {
        val cx = area.centerX()
        val cy = area.centerY()
        val r = area.width() / 2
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
                canvas.drawCircle(cx, cy, r, buttonFill)
                val s = r * 0.42f
                val playing = (card as? CallMusicCard.Music)?.playing == true
                if (playing) {
                    canvas.drawRect(cx - s * 0.75f, cy - s, cx - s * 0.25f, cy + s, icon)
                    canvas.drawRect(cx + s * 0.25f, cy - s, cx + s * 0.75f, cy + s, icon)
                } else {
                    path.reset()
                    path.moveTo(cx - s * 0.6f, cy - s); path.lineTo(cx + s, cy); path.lineTo(cx - s * 0.6f, cy + s); path.close()
                    canvas.drawPath(path, icon)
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
        rect.set(cx - s, cy - s, cx + s, cy + s)
        canvas.drawArc(rect, 200f, 140f, false, handset)
        canvas.drawCircle(cx - s * 0.86f, cy - s * 0.2f, s * 0.3f, icon)
        canvas.drawCircle(cx + s * 0.86f, cy - s * 0.2f, s * 0.3f, icon)
        canvas.restore()
    }

    private fun drawNote(canvas: Canvas, area: RectF) {
        val s = area.width() * 0.22f
        val cx = area.centerX()
        val cy = area.centerY()
        canvas.drawCircle(cx - s * 0.4f, cy + s * 0.7f, s * 0.45f, icon)
        canvas.drawRect(cx - s * 0.02f, cy - s, cx + s * 0.16f, cy + s * 0.7f, icon)
        canvas.drawRect(cx - s * 0.02f, cy - s, cx + s * 0.8f, cy - s * 0.7f, icon)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!touchable) return false
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        val hit = buttons.entries.firstOrNull { it.value.contains(event.x, event.y) }?.key
        val actions = actions ?: return true
        when (hit) {
            Button.PREVIOUS -> actions.previous()
            Button.PLAY_PAUSE -> actions.playPause()
            Button.NEXT -> actions.next()
            Button.ANSWER -> actions.answer()
            Button.END -> actions.endCall()
            null -> actions.open()
        }
        return true
    }
}
