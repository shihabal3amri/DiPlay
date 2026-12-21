package com.shilapi.xcertplay

import com.shilapi.xcertplay.WazeCardReader.Box
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WazeCardReaderTest {
    private val width = 100
    private val height = 65

    private fun card(background: Int, ink: Int, vararg boxes: Box): IntArray {
        val luma = IntArray(width * height) { background }
        for (box in boxes) for (y in box.top..box.bottom) for (x in box.left..box.right) luma[y * width + x] = ink
        return luma
    }

    private val arrow = Box(5, 25, 5, 15)
    private val distance = Box(8, 22, 30, 60)
    private val road = Box(35, 40, 2, 50)
    private val lanes = Box(50, 58, 25, 45)

    @Test fun nightCardGivesArrowDistanceRoadAndLanes() {
        val read = WazeCardReader.read(card(0, 255, arrow, distance, road, lanes), width, height, 0, 1f)!!
        assertEquals(arrow, read.arrow)
        assertEquals(Box(5, 25, 30, 60), read.distance)
        assertEquals(road, read.road)
        assertEquals(lanes, read.lanes)
    }

    @Test fun lightDayCardReadsTheSame() {
        val read = WazeCardReader.read(card(240, 20, arrow, distance, road, lanes), width, height, 240, 1f)!!
        assertEquals(arrow, read.arrow)
        assertEquals(road, read.road)
        assertEquals(lanes, read.lanes)
    }

    @Test fun centredTextWithoutAnArrowIsNotATurn() {
        assertNull(WazeCardReader.read(card(0, 255, Box(10, 25, 30, 70)), width, height, 0, 1f))
    }

    @Test fun andThenRowGivesTheNextArrowNotLanesOrRoad() {
        val divider = Box(45, 45, 0, 99)
        val andThen = Box(55, 60, 2, 30)
        val next = Box(54, 61, 85, 92)
        val read = WazeCardReader.read(card(0, 255, arrow, distance, divider, andThen, next), width, height, 0, 1f)!!
        assertNull(read.lanes)
        assertNull(read.road)
        assertEquals(next, read.then)
    }

    @Test fun faintDividerLikeWazesIsFound() {
        val luma = card(0, 255, arrow, distance, Box(55, 60, 2, 30), Box(54, 61, 85, 92))
        for (x in 0 until width) luma[45 * width + x] = 50
        val read = WazeCardReader.read(luma, width, height, 0, 1f)!!
        assertEquals(Box(54, 61, 85, 92), read.then)
        assertNull(read.road)
    }

    @Test fun contrastNotColourDecidesOpacity() {
        assertEquals(0f, WazeCardReader.alpha(10, 0))
        assertEquals(1f, WazeCardReader.alpha(250, 0))
        assertEquals(1f, WazeCardReader.alpha(10, 240))
        // An exit badge fill (mid grey on black) is dropped from road text, its white letters are not.
        assertEquals(0f, WazeCardReader.textAlpha(110, 0))
        assertEquals(1f, WazeCardReader.textAlpha(250, 0))
    }
}
