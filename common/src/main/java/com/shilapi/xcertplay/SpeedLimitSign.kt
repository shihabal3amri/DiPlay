package com.shilapi.xcertplay

import kotlin.math.abs

/**
 * Reads the speed limit from the sign that Waze and 2GIS draw at the top right of the CarPlay map,
 * so the KX11 HUD can draw its own badge with the number: never a copy of the screen.
 *
 * The sign is found by shape (a square red component), which keeps Waze's red speedometer digits
 * and red roads out. Its digits are matched against templates selected for the route app.
 * A reading counts only when every digit's best match together forms a valid limit
 * (5 to 160 km/h, in steps of 5); anything else shows no badge rather than a wrong one.
 */
internal object SpeedLimitSign {
    /** Where the sign can be, as fractions of the picture: from here to the right edge, from the top. */
    const val SEARCH_LEFT = 1600f / 1920f
    const val SEARCH_BOTTOM = 140f / 720f

    /** Share of the sign's width that is ring, not centre. */
    const val RING = 0.2f
    const val MAX_LIMIT = 160

    /** Bounds in the search region; [filled] is Waze's speeding sign: red disc, white digits. */
    data class Sign(val left: Int, val top: Int, val right: Int, val bottom: Int, val filled: Boolean)

    class Glyph(val width: Int, val height: Int, val ink: BooleanArray)

    /** A normalised glyph: [GLYPH_W]×[GLYPH_H] coverage and the glyph's width over height. */
    class Shape(val cells: FloatArray, val aspect: Float)

    const val GLYPH_W = 16
    const val GLYPH_H = 24

    fun red(pixel: Int): Boolean {
        val r = pixel shr 16 and 0xff
        val g = pixel shr 8 and 0xff
        val b = pixel and 0xff
        return r > 170 && g < 130 && b < 130 && r - g > 70
    }

    /**
     * The sign in the region, or null. [scale] is the picture height over 720. First by its white face
     * inside a red ring ([face]); then the largest square red component, for a sign drawn as a red disc.
     */
    fun find(pixels: IntArray, width: Int, height: Int, scale: Float): Sign? =
        face(pixels, width, height, scale) ?: redSign(pixels, width, height, scale)

    private fun white(pixel: Int): Boolean {
        val r = pixel shr 16 and 0xff
        val g = pixel shr 8 and 0xff
        val b = pixel and 0xff
        return minOf(r, g, b) > 190 && maxOf(r, g, b) - minOf(r, g, b) < 40
    }

    /**
     * A round white face with red around it: Waze's sign. Over the limit Waze turns its speedometer red
     * right against the sign, and the two red rings merge or the speedometer is the larger red shape; the
     * face is still its own. The box returned is the face grown by the ring, so [RING] lands on the face.
     */
    internal fun face(pixels: IntArray, width: Int, height: Int, scale: Float): Sign? {
        val mask = BooleanArray(pixels.size) { white(pixels[it]) }
        var best: Sign? = null
        var bestWidth = 0
        for (component in components(mask, width, height)) {
            if (component.size < 150 * scale * scale) continue
            val box = bounds(component, width)
            val w = box[2] - box[0] + 1
            val h = box[3] - box[1] + 1
            if (w < 18 * scale || w > 80 * scale || h * 5 < w * 4 || h * 4 > w * 5) continue
            // A disc covers about 0.79 of its box; digits take some of that. Map text and blocks do not fit.
            val fill = component.size / (w * h).toFloat()
            if (fill < 0.45f || fill > 0.9f) continue
            // The ring: red just outside the face on most of 16 rays. It is thin (about 4 px at 720 p),
            // so the best of a few distances counts.
            val cx = (box[0] + box[2]) / 2f
            val cy = (box[1] + box[3]) / 2f
            var ringRed = 0
            for (step in 1..6) {
                val reach = maxOf(w, h) / 2f + step * scale
                var hits = 0
                for (k in 0 until 16) {
                    val angle = k * Math.PI / 8
                    val x = (cx + reach * Math.cos(angle)).toInt()
                    val y = (cy + reach * Math.sin(angle)).toInt()
                    if (x !in 0 until width || y !in 0 until height) continue
                    if (red(pixels[y * width + x])) hits++
                }
                ringRed = maxOf(ringRed, hits)
            }
            if (ringRed < 10) continue
            if (w <= bestWidth) continue
            val grow = (w * RING / (1f - 2f * RING)).toInt() + 1
            bestWidth = w
            best = Sign(maxOf(0, box[0] - grow), maxOf(0, box[1] - grow), minOf(width - 1, box[2] + grow),
                minOf(height - 1, box[3] + grow), filled = false)
        }
        return best
    }

    /** The largest square red component in the region, or null. */
    private fun redSign(pixels: IntArray, width: Int, height: Int, scale: Float): Sign? {
        val redMask = BooleanArray(pixels.size) { red(pixels[it]) }
        var best: Sign? = null
        for (component in components(redMask, width, height)) {
            if (component.size < 60 * scale * scale) continue
            val box = bounds(component, width)
            val w = box[2] - box[0] + 1
            val h = box[3] - box[1] + 1
            if (w < 28 * scale || w > 110 * scale || h * 5 < w * 4 || h * 4 > w * 5) continue
            val filled = component.size > w * h * 0.6f
            if (best == null || w > best.right - best.left + 1) best = Sign(box[0], box[1], box[2], box[3], filled)
        }
        return best
    }

    /**
     * The digits inside the sign's centre, left to right: components that differ from the centre's
     * colour, at least a third of its height, and clear of its edge (which drops ring remnants).
     */
    fun glyphs(luma: IntArray, width: Int, height: Int): List<Glyph> {
        val sorted = luma.copyOf().also { it.sort() }
        val centre = sorted[sorted.size / 2]
        val ink = BooleanArray(luma.size) { abs(luma[it] - centre) > DIGIT_CONTRAST }
        return components(ink, width, height).mapNotNull { component ->
            val box = bounds(component, width)
            val w = box[2] - box[0] + 1
            val h = box[3] - box[1] + 1
            val touches = box[0] == 0 || box[1] == 0 || box[2] == width - 1 || box[3] == height - 1
            if (touches || h < height * 0.35f) return@mapNotNull null
            val mask = BooleanArray(w * h)
            for (i in component) mask[(i / width - box[1]) * w + i % width - box[0]] = true
            box[0] to Glyph(w, h, mask)
        }.sortedBy { it.first }.map { it.second }
    }

    /** Box-filtered coverage on a fixed grid, so a glyph compares the same at any size. */
    fun shape(glyph: Glyph): Shape {
        val cells = FloatArray(GLYPH_W * GLYPH_H)
        for (cy in 0 until GLYPH_H) for (cx in 0 until GLYPH_W) {
            val x0 = cx * glyph.width / GLYPH_W
            val x1 = maxOf(x0 + 1, (cx + 1) * glyph.width / GLYPH_W)
            val y0 = cy * glyph.height / GLYPH_H
            val y1 = maxOf(y0 + 1, (cy + 1) * glyph.height / GLYPH_H)
            var on = 0
            for (y in y0 until y1) for (x in x0 until x1) if (glyph.ink[y * glyph.width + x]) on++
            cells[cy * GLYPH_W + cx] = on.toFloat() / ((x1 - x0) * (y1 - y0))
        }
        return Shape(cells, glyph.width.toFloat() / glyph.height)
    }

    /**
     * The limit, or null unless the best match of every digit spells a valid limit and each digit is
     * within [maxDistance] of its template.
     */
    fun read(glyphs: List<Glyph>, templates: Map<Char, Shape>, maxDistance: Float = Float.MAX_VALUE): Int? {
        if (glyphs.isEmpty() || glyphs.size > 3 || templates.isEmpty()) return null
        val text = glyphs.map { glyph ->
            val shape = shape(glyph)
            val best = templates.minByOrNull { (_, template) -> distance(shape, template) }!!
            // A digit unlike every template: no reading rather than the nearest wrong digit.
            if (distance(shape, best.value) > maxDistance) return null
            best.key
        }.joinToString("")
        val value = text.toIntOrNull() ?: return null
        return value.takeIf { text[0] != '0' && it in 5..MAX_LIMIT && it % 5 == 0 }
    }

    /** A glyph as a template line: width over height, then each cell's coverage as 0-9. */
    fun describe(glyph: Glyph): String {
        val shape = shape(glyph)
        val cells = shape.cells.joinToString("") { (it * 9f + 0.5f).toInt().coerceIn(0, 9).toString() }
        return "aspect=${"%.2f".format(java.util.Locale.ROOT, shape.aspect)} cells=$cells"
    }

    internal fun distance(a: Shape, b: Shape): Float {
        var sum = 0f
        for (i in a.cells.indices) sum += abs(a.cells[i] - b.cells[i])
        return sum / a.cells.size + 0.5f * abs(a.aspect - b.aspect)
    }

    private const val DIGIT_CONTRAST = 90

    /** 4-connected components as lists of pixel indices. */
    internal fun components(mask: BooleanArray, width: Int, height: Int): List<IntArray> {
        val seen = BooleanArray(mask.size)
        val queue = IntArray(mask.size)
        val out = ArrayList<IntArray>()
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            seen[start] = true
            while (head < tail) {
                val i = queue[head++]
                val x = i % width
                val y = i / width
                if (x > 0 && mask[i - 1] && !seen[i - 1]) { seen[i - 1] = true; queue[tail++] = i - 1 }
                if (x < width - 1 && mask[i + 1] && !seen[i + 1]) { seen[i + 1] = true; queue[tail++] = i + 1 }
                if (y > 0 && mask[i - width] && !seen[i - width]) { seen[i - width] = true; queue[tail++] = i - width }
                if (y < height - 1 && mask[i + width] && !seen[i + width]) { seen[i + width] = true; queue[tail++] = i + width }
            }
            out += queue.copyOfRange(0, tail)
        }
        return out
    }

    /** left, top, right, bottom of a component. */
    private fun bounds(component: IntArray, width: Int): IntArray {
        var left = Int.MAX_VALUE; var top = Int.MAX_VALUE; var right = -1; var bottom = -1
        for (i in component) {
            val x = i % width; val y = i / width
            if (x < left) left = x; if (x > right) right = x
            if (y < top) top = y; if (y > bottom) bottom = y
        }
        return intArrayOf(left, top, right, bottom)
    }
}

/**
 * Which limit the HUD badge shows, so it neither flickers nor shows a wrong number:
 * - a new number shows after two frames in a row agree, and the old one stays until then;
 * - a sign that is there but does not read (or reads another number) keeps the old one for [holdMillis]:
 *   it may be a new limit;
 * - no sign at all (Waze hides it now and then, CarPlay is off the screen) keeps it for [missingHoldMillis];
 * - while the car is stopped the limit cannot change, so it stays;
 * - while the map's sign is red (speeding, often animated), it keeps it up to [speedingHoldMillis].
 */
internal class SpeedLimitHold(
    private val holdMillis: Long,
    private val missingHoldMillis: Long,
    private val speedingHoldMillis: Long,
) {
    var shown: Int? = null
        private set
    var filled = false
        private set
    private var pending: Int? = null
    private var readAt = 0L
    private var redAt = Long.MIN_VALUE / 2

    /**
     * [read] is this frame's number or null, [sign] whether a sign was found and [signFilled] its colour;
     * [stopped] whether the car stands still.
     */
    fun update(read: Int?, sign: Boolean, signFilled: Boolean, now: Long, stopped: Boolean = false): Int? {
        if (read != null && (read == shown || read == pending)) {
            shown = read
            readAt = now
        }
        pending = read
        if (shown == null) return null
        if (sign && signFilled) redAt = now
        if (stopped) readAt = now
        val red = now - redAt <= holdMillis
        val limit = when {
            red -> speedingHoldMillis
            sign -> holdMillis
            else -> missingHoldMillis
        }
        if (now - readAt > limit) {
            shown = null
            filled = false
            return null
        }
        if (sign) filled = signFilled
        return shown
    }

    fun clear() {
        shown = null
        pending = null
        filled = false
        redAt = Long.MIN_VALUE / 2
    }
}
