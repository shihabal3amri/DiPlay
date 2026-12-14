package com.shilapi.xcertplay

import kotlin.math.abs

/**
 * Finds the parts of CarPlay's turn card that the KX11 HUD redraws for Waze, which sends the car no
 * turn data: the maneuver arrow, the distance, the road (or exit) and the lane strip.
 *
 * Works on luminance only and measures everything against the card's own background, so the result
 * is the same for the dark and the light card. The HUD draws each part in white, without the card.
 */
internal object WazeCardReader {
    /** Inclusive pixel bounds inside the card. */
    data class Box(val top: Int, val bottom: Int, val left: Int, val right: Int)

    data class Card(
        val background: Int, val arrow: Box, val distance: Box, val road: Box?, val lanes: Box?,
        /** The next maneuver's small arrow in the "and then" row below the divider. */
        val then: Box? = null,
    )

    /** A pixel counts as content once it differs this much from the card background. */
    const val CONTENT_DIFFERENCE = 30
    private const val CONTENT_FULL = 150

    /** Road text keeps only strong contrast, so exit badges keep their text and lose their fill. */
    const val TEXT_DIFFERENCE = 120
    private const val TEXT_FULL = 80
    private const val SOLID = 0.35f
    private const val DIVIDER_DIFFERENCE = 12

    fun luma(pixel: Int): Int = ((pixel shr 16 and 0xff) * 3 + (pixel shr 8 and 0xff) * 6 + (pixel and 0xff)) / 10

    /** Opacity of a content pixel when drawn white on the HUD; 0 for card background. */
    fun alpha(luma: Int, background: Int): Float =
        ((abs(luma - background) - CONTENT_DIFFERENCE).toFloat() / CONTENT_FULL).coerceIn(0f, 1f)

    fun textAlpha(luma: Int, background: Int): Float =
        ((abs(luma - background) - TEXT_DIFFERENCE).toFloat() / TEXT_FULL).coerceIn(0f, 1f)

    /**
     * Reads a card of [width]×[height] luminance values. [scale] is the picture height over 720, the
     * KX11 centre screen the gaps were measured on. Null when the card has no maneuver arrow
     * ("Proceed to route", or something that is not a turn card).
     */
    fun read(luma: IntArray, width: Int, height: Int, background: Int, scale: Float): Card? {
        val solid = BooleanArray(width * height) { alpha(luma[it], background) > SOLID }
        val rowGap = (5 * scale).toInt().coerceAtLeast(2)
        val columnGap = (12 * scale).toInt().coerceAtLeast(4)
        val dividerHeight = (3 * scale).toInt().coerceAtLeast(2)

        val rows = runs(height, rowGap) { y -> (0 until width).any { solid[y * width + it] } }
        var divider: IntRange? = null
        val parts = rows.filter { row ->
            val wide = (0 until width).count { x -> row.any { solid[it * width + x] } } > width * 0.8f
            val isDivider = row.last - row.first + 1 <= dividerHeight && wide
            if (isDivider && divider == null) divider = row
            !isDivider
        }
        val main = parts.firstOrNull() ?: return null
        // The "and then" divider is a faint full-width line (luma about 40-58 on the black card), too
        // faint to count as content: find it as the first row below the maneuver that differs a little
        // from the background across nearly the whole card.
        if (divider == null) {
            for (y in main.last + 1 until height) {
                val marked = (0 until width).count { abs(luma[y * width + it] - background) > DIVIDER_DIFFERENCE }
                if (marked > width * 0.9f) {
                    divider = y..y
                    break
                }
            }
        }
        val blocks = runs(width, columnGap) { x -> main.any { solid[it * width + x] } }
        if (blocks.size < 2 || blocks[0].first > width * 0.25f) return null
        val arrow = Box(main.first, main.last, blocks[0].first, blocks[0].last)
        val distance = Box(main.first, main.last, blocks[1].first, blocks.last().last)

        var road: Box? = null
        var lanes: Box? = null
        var then: Box? = null
        for (row in parts.drop(1)) {
            val afterDivider = divider?.let { row.first > it.last } == true
            if (afterDivider) {
                // "and then" text on the left, the next arrow on the right.
                val icons = runs(width, columnGap) { x -> row.any { solid[it * width + x] } }
                if (then == null && icons.size >= 2) then = Box(row.first, row.last, icons.last().first, icons.last().last)
                continue
            }
            val columns = (0 until width).filter { x -> row.any { solid[it * width + x] } }
            if (columns.isEmpty()) continue
            val box = Box(row.first, row.last, columns.first(), columns.last())
            when {
                // Lanes are centred; text starts at the card's left padding.
                columns.first() > width * 0.2f -> if (lanes == null) lanes = box
                road == null -> road = box
            }
        }
        return Card(background, arrow, distance, road, lanes, then)
    }

    /** Runs of indices where [present] holds, merged across gaps of at most [gap]. */
    internal fun runs(size: Int, gap: Int, present: (Int) -> Boolean): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var start = -1
        var last = -1
        for (i in 0 until size) {
            if (!present(i)) continue
            if (start >= 0 && i - last > gap + 1) {
                out += start..last
                start = -1
            }
            if (start < 0) start = i
            last = i
        }
        if (start >= 0) out += start..last
        return out
    }
}
