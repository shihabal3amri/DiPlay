package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class MonjaroHudLayoutTest {
    private fun style(x: Int, y: Int, size: Int = 100) = HudWidgetStyle(shown = true, x = x, y = y, sizePercent = size, color = 0)

    @Test fun defaultsKeepTheBadgeAndCardWhereTheyWere() {
        val badge = MonjaroHudLayout.box(HudWidget.SPEED_LIMIT, style(HudWidget.SPEED_LIMIT.defaultX, HudWidget.SPEED_LIMIT.defaultY))
        assertEquals(HudBox(528, 842, 64, 64), badge)
        val card = MonjaroHudLayout.box(HudWidget.NAV_CARD, style(0, 0))
        assertEquals(HudBox(0, 720, 400, 186), card)
    }

    @Test fun everyDefaultFitsTheHud() {
        HudWidget.entries.forEach { widget ->
            val box = MonjaroHudLayout.box(widget, style(widget.defaultX, widget.defaultY))
            assertEquals(widget.name, widget.defaultX, box.x - MonjaroHudLayout.HUD_LEFT)
            assertEquals(widget.name, widget.defaultY, box.y - MonjaroHudLayout.HUD_TOP)
        }
    }

    @Test fun aWidgetStaysWholeInsideTheHud() {
        val box = MonjaroHudLayout.box(HudWidget.FUEL, style(9_999, 9_999, size = 200))
        assertEquals(MonjaroHudLayout.HUD_LEFT + MonjaroHudLayout.HUD_WIDTH, box.x + box.width)
        assertEquals(MonjaroHudLayout.HUD_TOP + MonjaroHudLayout.HUD_HEIGHT, box.y + box.height)
        // The card is as tall as the HUD: it cannot grow past 100 %.
        assertEquals(186, MonjaroHudLayout.box(HudWidget.NAV_CARD, style(0, 0, size = 200)).height)
        assertEquals(100, MonjaroHudLayout.maxSize(HudWidget.NAV_CARD))
    }

    @Test fun valueWidgetsShowSamplesOnlyWhileEditing() {
        val empty = VehicleHudState()
        assertEquals(null, HudWidgetPainter.value(HudWidget.FUEL, empty, sample = false, clock24 = true))
        assertEquals("45.4 L", HudWidgetPainter.value(HudWidget.FUEL, empty, sample = true, clock24 = true))
        assertEquals("R", HudWidgetPainter.value(HudWidget.GEAR, empty.copy(gear = 'R'), sample = true, clock24 = true))
        val evening = java.util.Calendar.getInstance().apply { set(2026, 11, 11, 17, 43) }.time
        assertEquals("5:43 PM", HudWidgetPainter.clockText(evening, clock24 = false))
        assertEquals("17:43", HudWidgetPainter.clockText(evening, clock24 = true))
    }

    @Test fun aFlashPlaysOnceAndASteadyLampKeepsFlashing() {
        assertEquals(null, MonjaroHudWidgets.phase(false, 0, 500))
        assertEquals(0.5f, MonjaroHudWidgets.phase(true, 0, 200)!!, 0.001f)
        assertEquals(1f, MonjaroHudWidgets.phase(true, 0, 800)!!, 0.001f)
        // Steady on: blinked here, 400 ms lit in every 700 ms, the animation restarting each time.
        assertEquals(0.25f, MonjaroHudWidgets.phase(true, 0, 1_000)!!, 0.001f)
        assertEquals(null, MonjaroHudWidgets.phase(true, 0, 1_400))
        assertEquals(0.25f, MonjaroHudWidgets.phase(true, 0, 1_700)!!, 0.001f)
    }

    @Test fun chevronsLightFromTheInsideOut() {
        val early = (0 until 3).map { HudWidgetPainter.lamp(0.2f, it, 3) }
        assertTrue(early[0] > early[1] && early[1] >= early[2])
        assertEquals(listOf(1f, 1f, 1f), (0 until 3).map { HudWidgetPainter.lamp(0.8f, it, 3) })
    }

    /** Frames of each turn-signal style, for a look: build/screenshots/turn-signals.png. */
    @Test fun turnSignalStylesRender() {
        val frames = listOf(0f, 0.2f, 0.4f, 0.6f, 1f)
        val w = 270; val h = 44
        val bitmap = android.graphics.Bitmap.createBitmap(w * frames.size, h * TurnSignalStyle.entries.size,
            android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.BLACK)
        TurnSignalStyle.entries.forEach { style ->
            frames.forEachIndexed { i, progress ->
                canvas.save()
                canvas.translate((i * w).toFloat(), (style.ordinal * h).toFloat())
                HudWidgetPainter.draw(canvas, HudWidget.TURN_SIGNALS, w.toFloat(), h.toFloat(),
                    MonjaroHudLayout.colors[1], left = progress, right = progress, variant = style.ordinal)
                canvas.restore()
            }
        }
        val out = java.io.File("build/screenshots").apply { mkdirs() }
        java.io.File(out, "turn-signals.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun valuesReadLikeTheCluster() {
        assertEquals("45.4 L", HudWidgetPainter.fuelText(EcarxVehicleData.liters(45400f)))
        assertEquals("47.8 L", HudWidgetPainter.fuelText(EcarxVehicleData.liters(47.8f)))
        val white = android.graphics.Color.WHITE
        assertEquals(white, HudWidgetPainter.fuelColor(45.4f, white))
        assertEquals(white, HudWidgetPainter.fuelColor(null, white))
        assertEquals(HudWidgetPainter.FUEL_LOW_COLOR, HudWidgetPainter.fuelColor(12f, white))
        assertEquals(HudWidgetPainter.FUEL_EMPTY_COLOR, HudWidgetPainter.fuelColor(6f, white))
        assertEquals("12 346 km", HudWidgetPainter.distanceText(12_345.6f))
        assertEquals("540 km", HudWidgetPainter.distanceText(540f))
        assertEquals("1 800 rpm", HudWidgetPainter.rpmText(1_789f))
        assertEquals("-3°C", HudWidgetPainter.temperatureText(-3.2f))
    }

    /** DiPlay's alert icons at the default size and three times larger: shapes, so both are sharp. */
    @Test fun alertIconsRenderSharp() {
        val icons = listOf<(android.graphics.Canvas) -> Unit>(
            WazeAlertPainter::redLightCamera, WazeAlertPainter::speedCamera, WazeAlertPainter::speedBump)
        val sizes = listOf(44, 132)
        val bitmap = android.graphics.Bitmap.createBitmap(icons.size * 150 + 300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.BLACK)
        sizes.forEachIndexed { row, size ->
            icons.forEachIndexed { i, draw ->
                canvas.save()
                canvas.translate(i * 150f + 8f, row * 150f + 8f)
                canvas.scale(size / 96f, size / 96f)
                draw(canvas)
                canvas.restore()
            }
        }
        canvas.save()
        canvas.translate(icons.size * 150f, 160f)
        WazeAlertPainter.sample(canvas, 280f, 110f, android.graphics.Color.WHITE)
        canvas.restore()
        val out = java.io.File("build/screenshots").apply { mkdirs() }
        java.io.File(out, "alert-icons.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        // The red light camera's lit lamp is red; the speed camera's body is blue.
        assertEquals(android.graphics.Color.rgb(255, 45, 45), bitmap.getPixel(8 + 35 * 132 / 96, 158 + 24 * 132 / 96))
        assertEquals(android.graphics.Color.rgb(40, 185, 255), bitmap.getPixel(158 + 15 * 132 / 96, 158 + 30 * 132 / 96))
    }
}
