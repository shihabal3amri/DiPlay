package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [WazeDistance]'s reading rules, with simple made-up glyphs as its font. How well Waze's real glyphs
 * match is checked on frames from drives, which stay private.
 */
class WazeDistanceTest {
    private val back = 0xff181820.toInt()
    private val ink = 0xffe0e0e0.toInt()

    /** Glyphs on a grid; '#' is ink. Digits are 16 rows high, m is 11. */
    private val glyphs = mapOf(
        '0' to listOf("##########", "#        #", "#        #", "#        #", "#        #", "#        #", "#        #", "#        #",
            "#        #", "#        #", "#        #", "#        #", "#        #", "#        #", "#        #", "##########"),
        '1' to listOf("   ####", "  #####", " ######", "#######", "   ####", "   ####", "   ####", "   ####", "   ####", "   ####",
            "   ####", "   ####", "   ####", "   ####", "   ####", "   ####"),
        '2' to listOf("##########", "##########", "        ##", "        ##", "       ## ", "      ##  ", "     ##   ", "    ##    ",
            "   ##     ", "  ##      ", " ##       ", "##        ", "##        ", "##        ", "##########", "##########"),
        '4' to listOf("##      ##", "##      ##", "##      ##", "##      ##", "##      ##", "##      ##", "##      ##", "##########",
            "##########", "        ##", "        ##", "        ##", "        ##", "        ##", "        ##", "        ##"),
        'k' to listOf("##        ", "##        ", "##        ", "##        ", "##     ## ", "##    ##  ", "##   ##   ", "##  ##    ",
            "## ##     ", "####      ", "## ##     ", "##  ##    ", "##   ##   ", "##    ##  ", "##     ## ", "##      ##"),
        'm' to listOf("##############", "##############", "##    ##    ##", "##    ##    ##", "##    ##    ##", "##    ##    ##",
            "##    ##    ##", "##    ##    ##", "##    ##    ##", "##    ##    ##", "##    ##    ##"),
        'I' to List(16) { "##" },
        'n' to listOf("#########", "#########", "##     ##", "##     ##", "##     ##", "##     ##", "##     ##", "##     ##",
            "##     ##", "##     ##", "##     ##"),
        '.' to listOf("###", "###", "###"),
    )

    private val font = WazeDistance.Font(
        "0124km".map { char ->
            val rows = glyphs.getValue(char)
            val mask = BooleanArray(rows.size * rows[0].length) { rows[it / rows[0].length][it % rows[0].length] == '#' }
            WazeDistance.Template(char, SpeedLimitSign.shape(SpeedLimitSign.Glyph(rows[0].length, rows.size, mask)))
        },
        maxDistance = 0.1f,
        minMargin = 0.03f,
    )

    /** [text] drawn 2 px per grid cell, glyphs bottom-aligned, 2 px apart; a space is 16 px. */
    private fun read(text: String, prefix: Boolean, unknown: Boolean = false): String? {
        val width = 400
        val height = 50
        val pixels = IntArray(width * height) { back }
        var x = 4
        for (char in text) {
            if (char == ' ') { x += 16; continue }
            val rows = if (unknown && char == '2') List(16) { "##########" } else glyphs.getValue(char)
            val top = 40 - rows.size * 2
            for ((r, row) in rows.withIndex()) for ((c, cell) in row.withIndex()) if (cell == '#') {
                for (dy in 0..1) for (dx in 0..1) pixels[(top + r * 2 + dy) * width + x + c * 2 + dx] = ink
            }
            x += rows[0].length * 2 + 2
        }
        return WazeDistance.read(pixels, width, WazeAlertReader.Box(0, 0, x + 3, height - 1), back, font, prefix)
    }

    @Test
    fun readsThePillsDistance() = assertEquals("210 m", read("210 m", prefix = false))

    @Test
    fun skipsTheCardsWordsBeforeTheNumber() = assertEquals("40 m", read("In 40 m", prefix = true))

    @Test
    fun readsKilometresWithADecimal() = assertEquals("1.4 km", read("1.4 km", prefix = false))

    @Test
    fun aGlyphUnlikeAnyKnownOneReadsNothing() = assertNull(read("120 m", prefix = false, unknown = true))

    @Test
    fun thePillHasNoWordsBeforeItsNumber() = assertNull(read("In 40 m", prefix = false))

    @Test
    fun metresHaveNoDecimalAndNoLeadingZero() {
        assertNull(read("1.4 m", prefix = false))
        assertNull(read("04 m", prefix = false))
    }

    @Test
    fun theUnitMustBeMetresOrKilometres() = assertNull(read("40 k", prefix = false))
}
