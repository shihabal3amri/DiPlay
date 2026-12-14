package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Synthetic Waze alerts laid out like the real ones (measured on frames from a drive, Dec 2026). */
class WazeAlertReaderTest {
    private val map = rgb(38, 46, 59)

    private fun rgb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r shl 16) or (g shl 8) or b

    private class Picture(val width: Int, val height: Int, fill: Int) {
        val pixels = IntArray(width * height) { fill }
        fun rect(left: Int, top: Int, right: Int, bottom: Int, color: Int) {
            for (y in top..bottom) for (x in left..right) pixels[y * width + x] = color
        }
    }

    /** The card region (bottom left, from 35 % down): card, icon, title, distance and Close button. */
    private fun card(distance: Boolean): Picture = Picture(960, 468, map).apply {
        rect(128, 100, 640, 450, rgb(24, 24, 28))
        rect(161, 166, 209, 220, rgb(120, 200, 255))
        rect(168, 254, 460, 291, rgb(255, 255, 255))
        if (distance) rect(159, 300, 271, 321, rgb(150, 150, 150))
        rect(152, 348, 618, 433, rgb(10, 132, 255))
    }

    @Test
    fun readsTheCardsIconAndDistance() {
        val picture = card(distance = true)
        val alert = WazeAlertReader.card(picture.pixels, picture.width, picture.height, 1f)
        assertNotNull(alert)
        assertEquals(WazeAlertReader.Kind.CARD, alert!!.kind)
        assertEquals(WazeAlertReader.Box(161, 166, 209, 220), alert.icon)
        assertEquals(WazeAlertReader.Box(159, 300, 271, 321), alert.text)
    }

    @Test
    fun withoutADistanceTheCardGivesItsTitle() {
        val picture = card(distance = false)
        val alert = WazeAlertReader.card(picture.pixels, picture.width, picture.height, 1f)!!
        assertEquals(WazeAlertReader.Box(168, 254, 460, 291), alert.text)
    }

    @Test
    fun noButtonNoCard() {
        val picture = card(distance = true).apply { rect(152, 348, 618, 433, rgb(24, 24, 28)) }
        assertNull(WazeAlertReader.card(picture.pixels, picture.width, picture.height, 1f))
    }

    /** The pill region (bottom centre): a black pill under the car arrow. */
    private fun pill(icon: Boolean): Picture = Picture(1152, 180, map).apply {
        rect(478, 95, 660, 169, rgb(0, 0, 0))
        if (icon) rect(505, 110, 545, 152, rgb(250, 190, 20))
        rect(565, 124, 638, 140, rgb(235, 235, 235))
    }

    @Test
    fun readsThePillsIconAndDistance() {
        val picture = pill(icon = true)
        val alert = WazeAlertReader.pill(picture.pixels, picture.width, picture.height, 1f)!!
        assertEquals(WazeAlertReader.Kind.PILL, alert.kind)
        assertEquals(WazeAlertReader.Box(501, 106, 549, 156), alert.icon)
        assertEquals(WazeAlertReader.Box(565, 124, 638, 140), alert.text)
    }

    @Test
    fun theRoadNameLabelIsNotAnAlert() {
        val picture = pill(icon = false)
        assertNull(WazeAlertReader.pill(picture.pixels, picture.width, picture.height, 1f))
    }

    @Test
    fun aPlainMapHasNoAlert() {
        val picture = Picture(1152, 180, map)
        assertNull(WazeAlertReader.pill(picture.pixels, picture.width, picture.height, 1f))
        val region = Picture(960, 468, map)
        assertNull(WazeAlertReader.card(region.pixels, region.width, region.height, 1f))
    }

    /** Waze's camera: light blue body, blue lens, and a badge at the bottom right. */
    private fun cameraIcon(badge: Picture.() -> Unit): Picture = Picture(50, 56, rgb(24, 24, 28)).apply {
        rect(2, 6, 40, 40, rgb(190, 225, 250))
        rect(12, 14, 26, 28, rgb(30, 130, 240))
        badge()
    }

    private fun type(icon: Picture) =
        WazeAlertReader.type(icon.pixels, icon.width, WazeAlertReader.Box(0, 0, icon.width - 1, icon.height - 1))

    @Test
    fun tellsRedLightAndSpeedCamerasApart() {
        val redLight = cameraIcon {
            rect(32, 32, 46, 54, rgb(10, 10, 10))
            rect(36, 34, 42, 39, rgb(240, 60, 60))
            rect(36, 42, 42, 45, rgb(250, 200, 40))
            rect(36, 48, 42, 51, rgb(60, 200, 90))
        }
        assertEquals(WazeAlertReader.Type.RED_LIGHT_CAMERA, type(redLight))
        val speed = cameraIcon {
            rect(30, 31, 49, 55, rgb(20, 45, 90))
            rect(34, 36, 45, 38, rgb(255, 255, 255))
        }
        assertEquals(WazeAlertReader.Type.SPEED_CAMERA, type(speed))
        val crossed = cameraIcon { rect(30, 31, 49, 55, rgb(230, 50, 50)) }
        assertEquals(WazeAlertReader.Type.OTHER, type(crossed))
        val plainYellow = Picture(50, 50, rgb(0, 0, 0)).apply { rect(5, 5, 45, 45, rgb(250, 190, 20)) }
        assertEquals(WazeAlertReader.Type.OTHER, type(plainYellow))
    }

    /** A yellow diamond on black with [glyph] drawn in black inside it. */
    private fun diamond(glyph: Picture.() -> Unit): Picture = Picture(50, 51, rgb(0, 0, 0)).apply {
        for (y in 0 until 51) for (x in 0 until 50) {
            if (kotlin.math.abs(x - 24.5f) / 25f + kotlin.math.abs(y - 25f) / 25.5f < 0.9f) pixels[y * 50 + x] = rgb(250, 190, 20)
        }
        glyph()
    }

    @Test
    fun recognisesTheSpeedBumpSign() {
        val bump = diamond { rect(10, 19, 40, 26, rgb(0, 0, 0)); rect(18, 16, 32, 19, rgb(0, 0, 0)) }
        assertEquals(WazeAlertReader.Type.SPEED_BUMP, type(bump))
        // A tall glyph (an exclamation mark, say) is another hazard.
        val tall = diamond { rect(22, 10, 28, 40, rgb(0, 0, 0)) }
        assertEquals(WazeAlertReader.Type.OTHER, type(tall))
    }

    /** What the HUD's probe sees: rows [step] apart, as in MonjaroHudGuidancePreview. */
    private fun probed(picture: Picture, step: Int, test: (IntArray) -> Boolean): Boolean {
        var y = step / 2
        while (y < picture.height) {
            if (test(picture.pixels.copyOfRange(y * picture.width, (y + 1) * picture.width))) return true
            y += step
        }
        return false
    }

    @Test
    fun probeRowsFindEveryButtonAndPillTheReaderFinds() {
        val r = WazeAlertReader
        val card = card(distance = true)
        assertEquals(true, probed(card, r.cardProbeStep(1f)) { r.buttonRow(it, card.width, 1f) })
        val pill = pill(icon = true)
        assertEquals(true, probed(pill, r.pillProbeStep(1f)) { r.pillRow(it, pill.width, 1f) })
        // The smallest button and pill the reader takes still cover a probe row.
        val thin = Picture(960, 468, map).apply { rect(152, 7, 618, 56, rgb(10, 132, 255)) }
        assertEquals(true, probed(thin, r.cardProbeStep(1f)) { r.buttonRow(it, thin.width, 1f) })
        val plain = Picture(1152, 180, map)
        assertEquals(false, probed(plain, r.pillProbeStep(1f)) { r.pillRow(it, plain.width, 1f) })
    }
}
