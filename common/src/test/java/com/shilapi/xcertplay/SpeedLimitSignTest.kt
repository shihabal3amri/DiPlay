package com.shilapi.xcertplay

import com.shilapi.xcertplay.SpeedLimitSign.Glyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.imageio.ImageIO

class SpeedLimitSignTest {
    private val red = 0xffe02020.toInt()
    private val white = 0xffffffff.toInt()
    private val map = 0xff2a3448.toInt()
    private val width = 320
    private val height = 140

    private fun region(): IntArray = IntArray(width * height) { map }

    private fun disc(pixels: IntArray, left: Int, top: Int, size: Int, ring: Int?, centre: Int) {
        val c = size / 2f
        for (y in top until top + size) for (x in left until left + size) {
            val d = kotlin.math.hypot(x - left - c + 0.5f, y - top - c + 0.5f)
            if (d <= c) pixels[y * width + x] = if (ring == null || d > c - ring) red else centre
        }
    }

    @Test fun ringSignIsFound() {
        val pixels = region().also { disc(it, 150, 30, 52, 7, white) }
        val sign = SpeedLimitSign.find(pixels, width, height, 1f)!!
        // Found by its white face: the box is centred on the sign, sized so the ring inset lands on the face.
        assertEquals(176f, (sign.left + sign.right) / 2f, 1.5f)
        assertEquals(56f, (sign.top + sign.bottom) / 2f, 1.5f)
        assertFalse(sign.filled)
    }

    @Test fun signTouchingARedSpeedometerIsStillFound() {
        // Over the limit Waze's speedometer turns red right against the sign; the red shapes merge.
        val pixels = region().also { disc(it, 150, 30, 52, 4, white); disc(it, 196, 20, 80, null, red) }
        val sign = SpeedLimitSign.find(pixels, width, height, 1f)!!
        assertEquals(176f, (sign.left + sign.right) / 2f, 1.5f)
        assertFalse(sign.filled)
    }

    @Test fun speedingSignIsAFilledDisc() {
        val pixels = region().also { disc(it, 150, 30, 52, null, white) }
        assertTrue(SpeedLimitSign.find(pixels, width, height, 1f)!!.filled)
    }

    @Test fun redSpeedometerDigitsAndRoadsAreNotSigns() {
        val pixels = region()
        for (y in 40..90) for (x in 250..262) pixels[y * width + x] = red   // a tall "1"
        for (y in 120..125) for (x in 0 until width) pixels[y * width + x] = red // a red road
        assertNull(SpeedLimitSign.find(pixels, width, height, 1f))
    }

    @Test fun largestSquareWinsOverASmallerOne() {
        val pixels = region().also { disc(it, 20, 20, 40, 6, white); disc(it, 150, 30, 60, 8, white) }
        val sign = SpeedLimitSign.find(pixels, width, height, 1f)!!
        assertEquals(180f, (sign.left + sign.right) / 2f, 1.5f)
    }

    // Distinct stand-in digit shapes: the reader only needs the sign's digits to match their templates.
    private fun glyph(pattern: String): Glyph {
        val rows = pattern.trim().lines().map { it.trim() }
        return Glyph(rows[0].length, rows.size, BooleanArray(rows[0].length * rows.size) { rows[it / rows[0].length][it % rows[0].length] == '#' })
    }
    private val zero = glyph("""
        ####
        #..#
        #..#
        #..#
        ####""")
    private val four = glyph("""
        #..#
        #..#
        ####
        ...#
        ...#""")
    private val six = glyph("""
        ####
        #...
        ####
        #..#
        ####""")
    private val seven = glyph("""
        ####
        ...#
        ..#.
        .#..
        .#..""")
    private val templates = mapOf('0' to zero, '4' to four, '6' to six, '7' to seven)
        .mapValues { SpeedLimitSign.shape(it.value) }

    @Test fun readsAValidLimit() {
        assertEquals(40, SpeedLimitSign.read(listOf(four, zero), templates))
        assertEquals(60, SpeedLimitSign.read(listOf(six, zero), templates))
    }

    @Test fun anInvalidReadingShowsNoBadge() {
        assertNull(SpeedLimitSign.read(listOf(four, seven), templates)) // 47 is not a limit
        assertNull(SpeedLimitSign.read(listOf(zero, four), templates))  // leading zero
        assertNull(SpeedLimitSign.read(listOf(seven, seven, zero), templates)) // 770 is above 160
        assertNull(SpeedLimitSign.read(emptyList(), templates))
    }

    @Test fun digitsAreFoundInsideTheCentreAndInOrder() {
        // Centre 30×30: white, with two dark digits; a dark arc touching the edge is ring, not digit.
        val w = 30
        val h = 30
        val luma = IntArray(w * h) { 255 }
        for (y in 6..23) { for (x in 5..11) luma[y * w + x] = 0; for (x in 16..23) luma[y * w + x] = 0 }
        for (y in 0..10) luma[y * w] = 0
        val glyphs = SpeedLimitSign.glyphs(luma, w, h)
        assertEquals(2, glyphs.size)
        assertEquals(7, glyphs[0].width)
        assertEquals(8, glyphs[1].width)
    }

    @Test fun wazeDigitsCoverEveryDigit() {
        assertEquals(('0'..'9').toSet(), WazeDigits.templates.keys)
        WazeDigits.templates.values.forEach { assertEquals(SpeedLimitSign.GLYPH_W * SpeedLimitSign.GLYPH_H, it.cells.size) }
    }

    /** Each Waze template, drawn as a 48×72 glyph and read back, gives its own digit (including 160). */
    @Test fun wazeDigitsReadEveryLimitUpTo160() {
        for (limit in 5..SpeedLimitSign.MAX_LIMIT step 5) {
            val glyphs = limit.toString().map { digit -> wazeGlyph(digit) }
            assertEquals(limit, SpeedLimitSign.read(glyphs, WazeDigits.templates))
        }
    }

    @Test fun readsTheCapturedWazeSixtySign() {
        val stream = javaClass.getResourceAsStream("/2gis-speed-limit-60.png")!!
        val image = stream.use(ImageIO::read)
        val pixels = IntArray(image.width * image.height)
        image.getRGB(0, 0, image.width, image.height, pixels, 0, image.width)
        val sign = SpeedLimitSign.find(pixels, image.width, image.height, 1f)!!
        val inset = ((sign.right - sign.left + 1) * SpeedLimitSign.RING).toInt()
        val x0 = sign.left + inset
        val y0 = sign.top + inset
        val width = sign.right - inset - x0 + 1
        val height = sign.bottom - inset - y0 + 1
        val luma = IntArray(width * height) { i ->
            WazeCardReader.luma(pixels[(y0 + i / width) * image.width + x0 + i % width])
        }
        val digits = WazeDigits.forRoute("2GIS")!!
        assertEquals(60, SpeedLimitSign.read(SpeedLimitSign.glyphs(luma, width, height), digits.templates, digits.maxDistance))
    }

    @Test fun twoGisTemplateDoesNotChangeWaze() {
        assertTrue(WazeDigits.forRoute("Waze")!!.templates === WazeDigits.templates)
        assertTrue(WazeDigits.forRoute("2GIS") === WazeDigits.twoGis)
        assertNull(WazeDigits.forRoute(""))
    }

    /** A 2GIS digit with no template of its own (here Waze's 5 at 2GIS's width) shows no badge, not 60. */
    @Test fun twoGisDigitWithoutTemplateIsNotRead() {
        val five = wideGlyph(WazeDigits.templates.getValue('5'))
        val zero = wideGlyph(WazeDigits.twoGisSpeedLimitTemplates.getValue('0'))
        val digits = WazeDigits.twoGis
        assertNull(SpeedLimitSign.read(listOf(five, zero), digits.templates, digits.maxDistance))
        val six = wideGlyph(WazeDigits.twoGisSpeedLimitTemplates.getValue('6'))
        assertEquals(60, SpeedLimitSign.read(listOf(six, zero), digits.templates, digits.maxDistance))
    }

    private fun wideGlyph(template: SpeedLimitSign.Shape): Glyph {
        val height = 72
        val width = (0.74f * height).toInt()
        return Glyph(width, height, BooleanArray(width * height) { i ->
            val cx = (i % width) * SpeedLimitSign.GLYPH_W / width
            val cy = (i / width) * SpeedLimitSign.GLYPH_H / height
            template.cells[cy * SpeedLimitSign.GLYPH_W + cx] >= 0.5f
        })
    }

    private fun wazeGlyph(digit: Char): Glyph {
        val template = WazeDigits.templates.getValue(digit)
        val height = 72
        val width = (template.aspect * height).toInt()
        return Glyph(width, height, BooleanArray(width * height) { i ->
            val cx = (i % width) * SpeedLimitSign.GLYPH_W / width
            val cy = (i / width) * SpeedLimitSign.GLYPH_H / height
            template.cells[cy * SpeedLimitSign.GLYPH_W + cx] >= 0.5f
        })
    }
}
