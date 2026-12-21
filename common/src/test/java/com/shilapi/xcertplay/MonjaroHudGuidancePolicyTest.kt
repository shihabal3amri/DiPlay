package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonjaroHudGuidancePolicyTest {
    private fun allowed(sdk: Int = 28, fingerprint: String = MonjaroHudGuidancePolicy.FINGERPRINT,
                        product: String = "kx11_high", model: String = "KX11", displayId: Int = 2,
                        width: Int = 1920, height: Int = 1080, rotation: Int = 0,
                        overlayAllowed: Boolean = true) = MonjaroHudGuidancePolicy.previewAllowed(
        sdk, fingerprint, product, model, displayId, width, height, rotation, overlayAllowed)

    @Test fun previewOnlyOnCapturedCarDisplayWithPermission() {
        assertTrue(allowed())
        assertFalse(allowed(fingerprint = "another firmware"))
        assertFalse(allowed(displayId = 3))
        assertFalse(allowed(width = 1280))
        assertFalse(allowed(rotation = 1))
        assertFalse(allowed(overlayAllowed = false))
    }

    @Test fun liveHudShowsOnlyDuringAConnectedRouteAndPreviewStillExpires() {
        val show = MonjaroHudGuidancePolicy::showGuidance
        assertTrue(show(true, true, true, false))
        assertFalse(show(true, true, false, false))
        assertFalse(show(true, false, true, false))
        assertFalse(show(false, true, true, false))
        assertTrue(show(false, false, false, true))
    }

    @Test fun onlyWazeWithoutTurnDataCopiesTheTurnCard() {
        val copy = MonjaroHudGuidancePolicy::copyTurnCard
        assertTrue(copy(true, true, false, "Waze"))
        assertTrue(copy(true, true, false, " waze "))
        assertFalse(copy(true, true, true, "Waze"))
        assertFalse(copy(true, true, false, "2GIS"))
        assertFalse(copy(true, true, false, "Apple Maps"))
        assertFalse(copy(true, true, false, ""))
        assertFalse(copy(true, false, false, "Waze"))
        assertFalse(copy(false, true, false, "Waze"))
    }

    private val black = 0xff000000.toInt()
    private val map = 0xff2a3448.toInt()
    private val white = 0xffffffff.toInt()

    private fun column(vararg runs: Pair<Int, Int>): IntArray = runs.flatMap { (color, count) -> List(count) { color } }.toIntArray()
    private fun rows(left: IntArray, right: IntArray = left, reference: Int = black) =
        MonjaroHudGuidancePolicy.cardRows(left, right, reference, maxGap = 15, maxTop = 48, minHeight = 30)

    @Test fun cardRowsFollowTheCardWithLanesAndThenRow() {
        // card, divider gap, "and then" row, map below
        val left = column(map to 14, black to 100, white to 4, black to 40, map to 200)
        assertEquals(14..157, rows(left))
    }

    @Test fun cardRowsStopAtTheMap() {
        val left = column(map to 14, black to 60, map to 300)
        assertEquals(14..73, rows(left))
    }

    @Test fun textAtOneColumnIsBridgedByTheOther() {
        val left = column(map to 10, black to 20, white to 40, black to 20, map to 100)
        val right = column(map to 10, black to 80, map to 100)
        assertEquals(10..89, rows(left, right))
    }

    @Test fun noCardWithoutBlackNearTheTop() {
        assertNull(rows(column(map to 300)))
        assertNull(rows(column(map to 80, black to 60, map to 100)))
        assertNull(rows(column(map to 10, black to 10, map to 100)))
    }

    @Test fun lightDayCardIsFoundByItsOwnColour() {
        val day = 0xfff2f2f2.toInt()
        val left = column(map to 14, day to 100, black to 10, day to 40, map to 200)
        assertEquals(14..163, rows(left, reference = day))
        assertNull(rows(left, reference = black))
    }

    @Test fun referenceNeedsTheSameColourInBothColumns() {
        assertEquals(black, MonjaroHudGuidancePolicy.cardReference(black, 0xff050505.toInt()))
        assertNull(MonjaroHudGuidancePolicy.cardReference(black, map))
    }

    @Test fun turnCardColumnsStayInsideTheCard() {
        val p = MonjaroHudGuidancePolicy
        assertTrue(p.CARD_LEFT < p.CARD_SCAN_LEFT && p.CARD_SCAN_LEFT < p.CARD_SCAN_RIGHT && p.CARD_SCAN_RIGHT < p.CARD_RIGHT)
        assertTrue(p.CARD_RIGHT <= 1f && p.CARD_SCAN_BOTTOM <= 1f)
    }
}
