package com.shilapi.xcertplay

/**
 * Finds the alert Waze shows on its CarPlay map, so the KX11 HUD can copy it: the alert's icon and its
 * distance. Waze shows an alert in one of two ways:
 *
 * - a card at the bottom left: icon, title ("Red light camera"), an optional distance ("In 270 m") and a
 *   blue Close button;
 * - a black pill under the car arrow: icon (a yellow diamond for a speed bump) and a distance ("230 m").
 *
 * Nothing is read as text: the HUD copies the pixels, so every alert type and language works. Sizes are
 * for a 720-pixel-high picture and scale with it. Measured on frames from a drive in Dec 2026.
 */
internal object WazeAlertReader {
    enum class Kind { CARD, PILL }

    /** Alerts the HUD draws with its own icon; anything else keeps Waze's icon. */
    enum class Type { RED_LIGHT_CAMERA, SPEED_CAMERA, SPEED_BUMP, OTHER }

    /** Inclusive pixel box, in the coordinates of the pixels passed in. */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left + 1
        val height get() = bottom - top + 1
    }

    /**
     * [background] is the card's or pill's colour; the HUD draws only what differs from it. [distance] is
     * true when [text] is the distance ("In 270 m", "230 m"), false when it is the card's title.
     */
    data class Alert(val kind: Kind, val icon: Box, val text: Box, val background: Int, val distance: Boolean = true)

    /** Where to look, as fractions of the picture: the card sits in the bottom left, the pill bottom centre. */
    const val CARD_RIGHT = 0.5f
    const val CARD_TOP = 0.35f
    const val PILL_LEFT = 0.35f
    const val PILL_RIGHT = 0.95f
    const val PILL_TOP = 0.75f

    private const val BUTTON_MIN_WIDTH = 200
    private const val BUTTON_MIN_HEIGHT = 50
    private const val CARD_MAX_CONTENT = 260
    private const val CARD_MAX_GAP = 45
    private const val ICON_MIN_HEIGHT = 40
    private const val TEXT_MIN_HEIGHT = 6
    const val CONTENT_DIFFERENCE = 40

    private const val PILL_BLACK = 18
    private const val PILL_MIN_BLACK = 120
    private const val PILL_ROW_BLACK = 60
    private const val PILL_MIN_HEIGHT = 55
    private const val PILL_MAX_HEIGHT = 90
    private const val ICON_MIN = 25
    private const val ICON_MAX = 70
    private const val ICON_MAX_INSET = 50
    private const val TEXT_LUMA = 150

    fun luma(pixel: Int): Int = WazeCardReader.luma(pixel)

    /** The largest difference of any colour channel: text and icons differ, the card's own shading does not. */
    fun difference(pixel: Int, background: Int): Int = maxOf(
        kotlin.math.abs((pixel shr 16 and 0xff) - (background shr 16 and 0xff)),
        kotlin.math.abs((pixel shr 8 and 0xff) - (background shr 8 and 0xff)),
        kotlin.math.abs((pixel and 0xff) - (background and 0xff)),
    )

    private fun isButtonBlue(p: Int): Boolean {
        val r = p shr 16 and 0xff; val g = p shr 8 and 0xff; val b = p and 0xff
        return b > 200 && r < 90 && g in 100..200
    }

    /**
     * Rows worth reading before a full scan, so a frame with no alert costs a few rows, not the region.
     * They are less than half the smallest Close button or pill apart, so every button or pill [card] or
     * [pill] can find covers at least two of them.
     */
    fun cardProbeStep(scale: Float): Int = maxOf(1, (BUTTON_MIN_HEIGHT * scale / 2).toInt() - 1)

    fun pillProbeStep(scale: Float): Int = maxOf(1, (PILL_MIN_HEIGHT * scale / 2).toInt() - 1)

    /** Whether [row] ([width] pixels) could be a row of the Close button. */
    fun buttonRow(row: IntArray, width: Int, scale: Float): Boolean {
        val minBlue = (BUTTON_MIN_WIDTH * scale).toInt()
        var count = 0
        for (x in 0 until width) if (isButtonBlue(row[x]) && ++count >= minBlue) return true
        return false
    }

    /** Whether [row] ([width] pixels) could be a row of an alert pill. */
    fun pillRow(row: IntArray, width: Int, scale: Float): Boolean {
        val minBlack = (PILL_ROW_BLACK * scale).toInt()
        var count = 0
        for (x in 0 until width) {
            val p = row[x]
            if (maxOf(p shr 16 and 0xff, p shr 8 and 0xff, p and 0xff) < PILL_BLACK && ++count >= minBlack) return true
        }
        return false
    }

    /**
     * The alert card in [pixels] ([width]×[height], the bottom-left part of the picture), or null.
     * [scale] is the picture height over 720.
     */
    fun card(pixels: IntArray, width: Int, height: Int, scale: Float): Alert? {
        val minBlue = (BUTTON_MIN_WIDTH * scale).toInt()
        // The Close button: the lowest block of rows that are mostly Waze blue.
        var buttonBottom = -1
        var buttonTop = -1
        for (y in height - 1 downTo 0) {
            var count = 0
            val row = y * width
            for (x in 0 until width) if (isButtonBlue(pixels[row + x])) count++
            if (count >= minBlue) {
                if (buttonBottom < 0) buttonBottom = y
                buttonTop = y
            } else if (buttonBottom >= 0) {
                break
            }
        }
        if (buttonBottom < 0 || buttonBottom - buttonTop + 1 < BUTTON_MIN_HEIGHT * scale) return null
        val middle = (buttonTop + buttonBottom) / 2
        var left = -1; var right = -1
        for (x in 0 until width) if (isButtonBlue(pixels[middle * width + x])) { if (left < 0) left = x; right = x }
        val inset = (30 * scale).toInt()
        if (right - left < 2 * inset) return null
        val backgroundY = buttonTop - (8 * scale).toInt()
        if (backgroundY < 0) return null
        val background = median(IntArray(right - left - 2 * inset) { pixels[backgroundY * width + left + inset + it] })

        // Content above the button, bottom up: the distance or title, the title, then the icon.
        val gapLimit = (CARD_MAX_GAP * scale).toInt()
        val stop = maxOf(0, buttonTop - (CARD_MAX_CONTENT * scale).toInt())
        val runs = ArrayList<IntRange>()
        var runEnd = -1
        var gap = 0
        for (y in buttonTop - (4 * scale).toInt().coerceAtLeast(1) downTo stop) {
            val ink = (left..right).any { difference(pixels[y * width + it], background) > CONTENT_DIFFERENCE }
            if (ink) {
                if (runEnd < 0) runEnd = y
                gap = 0
            } else if (runEnd >= 0) {
                runs += (y + 1)..runEnd
                runEnd = -1
            } else if (runs.isNotEmpty() && ++gap > gapLimit) {
                break
            }
        }
        val tall = runs.filter { it.last - it.first + 1 >= TEXT_MIN_HEIGHT * scale }
        val iconIndex = tall.indexOfFirst { it.last - it.first + 1 >= ICON_MIN_HEIGHT * scale }
        if (iconIndex !in 1..2) return null
        val textRun = tall[0]
        val iconRun = tall[iconIndex]
        val icon = columns(pixels, width, left, right, iconRun, background) ?: return null
        val text = columns(pixels, width, left, right, textRun, background) ?: return null
        return Alert(Kind.CARD, icon, text, background, distance = iconIndex == 2)
    }

    /**
     * The alert pill in [pixels] (the bottom-centre part of the picture), or null. Waze's road-name
     * label is the same black pill without a coloured icon, so it is not an alert.
     */
    fun pill(pixels: IntArray, width: Int, height: Int, scale: Float): Alert? {
        fun black(p: Int) = maxOf(p shr 16 and 0xff, p shr 8 and 0xff, p and 0xff) < PILL_BLACK
        // Blocks of rows with a long black stretch; the road-name label can be one too, so try each.
        // The icon and the distance cover part of the middle rows, so those need less black.
        val rowBlack = (PILL_ROW_BLACK * scale).toInt()
        val blocks = ArrayList<IntRange>()
        var top = -1; var bottom = -1
        for (y in 0..height) {
            var count = 0
            if (y < height) {
                val row = y * width
                for (x in 0 until width) if (black(pixels[row + x])) count++
            }
            if (count >= rowBlack) {
                if (top < 0) top = y
                bottom = y
            } else if (top >= 0 && (y == height || y - bottom > 2)) {
                blocks += top..bottom
                top = -1
            }
        }
        return blocks.asReversed().firstNotNullOfOrNull { pillIn(pixels, width, it.first, it.last, scale, ::black) }
    }

    private fun pillIn(pixels: IntArray, width: Int, top: Int, bottom: Int, scale: Float, black: (Int) -> Boolean): Alert? {
        val minBlack = (PILL_MIN_BLACK * scale).toInt()
        val pillHeight = bottom - top + 1
        if (pillHeight < PILL_MIN_HEIGHT * scale || pillHeight > PILL_MAX_HEIGHT * scale) return null
        // The pill's extent: the longest black run along a row just inside its top, above the icon and
        // text (which break up its middle rows). The rounded ends start a little further out.
        val edge = top + (6 * scale).toInt()
        var bestStart = -1; var bestLength = 0; var start = -1
        for (x in 0..width) {
            val isBlack = x < width && black(pixels[edge * width + x])
            if (isBlack && start < 0) start = x
            if (!isBlack && start >= 0) {
                if (x - start > bestLength) { bestLength = x - start; bestStart = start }
                start = -1
            }
        }
        if (bestLength < minBlack) return null
        val round = (12 * scale).toInt()
        val pill = Box(maxOf(0, bestStart - round), top, minOf(width - 1, bestStart + bestLength - 1 + round), bottom)
        // The icon: saturated colour near the pill's left end.
        var iLeft = Int.MAX_VALUE; var iRight = -1; var iTop = Int.MAX_VALUE; var iBottom = -1
        for (y in pill.top..pill.bottom) for (x in pill.left..pill.right) {
            val p = pixels[y * width + x]
            val r = p shr 16 and 0xff; val g = p shr 8 and 0xff; val b = p and 0xff
            val hi = maxOf(r, g, b); val lo = minOf(r, g, b)
            if (hi > 180 && hi - lo > 120) {
                if (x < iLeft) iLeft = x; if (x > iRight) iRight = x
                if (y < iTop) iTop = y; if (y > iBottom) iBottom = y
            }
        }
        if (iRight < 0) return null
        val iconWidth = iRight - iLeft + 1
        val iconHeight = iBottom - iTop + 1
        if (iconHeight < ICON_MIN * scale || iconHeight > ICON_MAX * scale || iconWidth > ICON_MAX * scale) return null
        if (iLeft - pill.left > ICON_MAX_INSET * scale) return null
        // The icon's white outline sits just outside its colour.
        val pad = (4 * scale).toInt().coerceAtLeast(1)
        val icon = Box(maxOf(pill.left, iLeft - pad), maxOf(pill.top, iTop - pad),
            minOf(pill.right, iRight + pad), minOf(pill.bottom, iBottom + pad))
        // The distance: light text right of the icon.
        var tLeft = Int.MAX_VALUE; var tRight = -1; var tTop = Int.MAX_VALUE; var tBottom = -1
        val textStart = icon.right + (6 * scale).toInt().coerceAtLeast(1)
        for (y in pill.top..pill.bottom) for (x in textStart..pill.right) {
            if (luma(pixels[y * width + x]) > TEXT_LUMA) {
                if (x < tLeft) tLeft = x; if (x > tRight) tRight = x
                if (y < tTop) tTop = y; if (y > tBottom) tBottom = y
            }
        }
        if (tRight < 0 || tRight - tLeft + 1 < 15 * scale) return null
        // Waze's distance ends inside the pill: black follows it (map text running past the pill does not).
        val after = tRight + pad
        if (after >= width || !black(pixels[((tTop + tBottom) / 2) * width + after])) return null
        return Alert(Kind.PILL, icon, Box(tLeft, tTop, tRight, tBottom), 0xff000000.toInt())
    }

    /**
     * What Waze's icon shows. Waze draws every camera as the same blue camera (light body, blue lens) with
     * a badge at its bottom right: a traffic light (red, amber, green lamps) for a red light camera, a
     * dark gauge for a speed camera. Other badges (a red cross) and other icons stay [Type.OTHER].
     */
    fun type(pixels: IntArray, stride: Int, icon: Box): Type {
        if (isSpeedBump(pixels, stride, icon)) return Type.SPEED_BUMP
        var light = 0; var lens = 0
        var badge = 0; var red = 0; var lamp = 0; var navy = 0
        val badgeLeft = icon.left + (icon.width * 0.55f).toInt()
        val badgeTop = icon.top + (icon.height * 0.55f).toInt()
        for (y in icon.top..icon.bottom) for (x in icon.left..icon.right) {
            val p = pixels[y * stride + x]
            val r = p shr 16 and 0xff; val g = p shr 8 and 0xff; val b = p and 0xff
            if (r > 140 && g > 190 && b > 220) light++
            if (r < 80 && g in 91..169 && b > 190) lens++
            if (x >= badgeLeft && y >= badgeTop) {
                badge++
                if (r > 190 && g < 100 && b < 100) red++
                if ((g > 150 && r < 140 && g - r > 40) || (r > 200 && g > 160 && b < 100)) lamp++
                if (r < 60 && g < 80 && b in 51..129) navy++
            }
        }
        val area = icon.width * icon.height
        if (area == 0 || badge == 0 || light * 10 < area || lens * 50 < area) return Type.OTHER
        val redShare = red.toFloat() / badge
        return when {
            redShare in 0.03f..0.25f && lamp * 200 >= badge -> Type.RED_LIGHT_CAMERA
            redShare < 0.01f && navy * 5 >= badge -> Type.SPEED_CAMERA
            else -> Type.OTHER
        }
    }

    /**
     * Waze's speed bump: a yellow diamond with a wide, low dark bump across its middle (other yellow
     * hazard signs have other glyphs and stay [Type.OTHER]).
     */
    private fun isSpeedBump(pixels: IntArray, stride: Int, icon: Box): Boolean {
        val w = icon.width
        val h = icon.height
        if (w < 8 || h < 8) return false
        var yellow = 0
        var inside = 0
        var dark = 0
        val darkInRow = IntArray(h)
        var darkLeft = w; var darkRight = -1
        for (y in 0 until h) for (x in 0 until w) {
            val p = pixels[(icon.top + y) * stride + icon.left + x]
            val r = p shr 16 and 0xff; val g = p shr 8 and 0xff; val b = p and 0xff
            if (r > 200 && g > 150 && b < 90) yellow++
            val diamond = kotlin.math.abs(x - (w - 1) / 2f) / (w / 2f) + kotlin.math.abs(y - (h - 1) / 2f) / (h / 2f)
            if (diamond < 0.62f) {
                inside++
                if (maxOf(r, g, b) < 90) {
                    dark++
                    darkInRow[y]++
                }
            }
        }
        if (yellow * 5 < w * h || inside == 0 || dark * 100 < inside * 15) return false
        val rows = (0 until h).filter { darkInRow[it] >= w * 0.1f }
        if (rows.isEmpty() || rows.last() - rows.first() + 1 > h * 0.3f) return false
        for (y in rows) for (x in 0 until w) {
            val p = pixels[(icon.top + y) * stride + icon.left + x]
            val diamond = kotlin.math.abs(x - (w - 1) / 2f) / (w / 2f) + kotlin.math.abs(y - (h - 1) / 2f) / (h / 2f)
            if (diamond < 0.62f && maxOf(p shr 16 and 0xff, p shr 8 and 0xff, p and 0xff) < 90) {
                if (x < darkLeft) darkLeft = x
                if (x > darkRight) darkRight = x
            }
        }
        return darkRight - darkLeft + 1 >= w * 0.45f
    }

    /** The columns of [run] that differ from [background], or null when none do. */
    private fun columns(pixels: IntArray, width: Int, left: Int, right: Int, run: IntRange, background: Int): Box? {
        var first = -1; var last = -1
        for (x in left..right) {
            if (run.any { difference(pixels[it * width + x], background) > CONTENT_DIFFERENCE }) {
                if (first < 0) first = x
                last = x
            }
        }
        return if (first < 0) null else Box(first, run.first, last, run.last)
    }

    /** Per-channel median, so a stray map pixel at the card's edge does not change the background. */
    private fun median(sample: IntArray): Int {
        fun channel(shift: Int) = sample.map { it shr shift and 0xff }.sorted()[sample.size / 2]
        return (0xff shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}
