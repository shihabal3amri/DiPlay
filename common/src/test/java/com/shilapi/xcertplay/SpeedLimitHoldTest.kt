package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedLimitHoldTest {
    private val hold = SpeedLimitHold(holdMillis = 4_000L, missingHoldMillis = 20_000L, speedingHoldMillis = 60_000L)

    @Test fun aNumberShowsAfterTwoFramesAgree() {
        assertNull(hold.update(80, sign = true, signFilled = false, now = 0))
        assertEquals(80, hold.update(80, sign = true, signFilled = false, now = 1_000))
    }

    @Test fun aMissedFrameKeepsTheBadge() {
        hold.update(80, true, false, 0); hold.update(80, true, false, 1_000)
        assertEquals(80, hold.update(null, sign = false, signFilled = false, now = 2_000))
        assertEquals(80, hold.update(null, sign = true, signFilled = false, now = 4_000))
        assertEquals(80, hold.update(null, sign = false, signFilled = false, now = 21_000))
        assertNull(hold.update(null, sign = false, signFilled = false, now = 21_001))
    }

    @Test fun aSingleMisreadNeitherShowsNorHides() {
        hold.update(80, true, false, 0); hold.update(80, true, false, 1_000)
        assertEquals(80, hold.update(60, true, false, 2_000))
        assertEquals(80, hold.update(80, true, false, 3_000))
    }

    @Test fun aNewLimitReplacesTheOldAfterTwoFrames() {
        hold.update(80, true, false, 0); hold.update(80, true, false, 1_000)
        assertEquals(80, hold.update(100, true, false, 2_000))
        assertEquals(100, hold.update(100, true, false, 3_000))
    }

    /** Waze's red speeding sign is animated and often unreadable: the badge stays, in red. */
    @Test fun speedingKeepsTheLimitInRed() {
        hold.update(80, true, false, 0); hold.update(80, true, false, 1_000)
        assertEquals(80, hold.update(null, sign = true, signFilled = true, now = 2_000))
        assertTrue(hold.filled)
        assertEquals(80, hold.update(null, sign = true, signFilled = true, now = 40_000))
        // A frame without the sign in the middle of the animation keeps it too.
        assertEquals(80, hold.update(null, sign = false, signFilled = false, now = 41_000))
        assertEquals(80, hold.update(null, sign = true, signFilled = true, now = 42_000))
    }

    /** A white sign it cannot read may be a new limit: the old number goes after the short hold. */
    @Test fun unreadableWhiteSignDropsAfterTheShortHold() {
        hold.update(80, true, false, 0); hold.update(80, true, false, 1_000)
        assertNull(hold.update(null, sign = true, signFilled = false, now = 5_001))
    }

    @Test fun speedingHoldEnds() {
        hold.update(80, true, false, 0); hold.update(80, true, false, 1_000)
        assertNull(hold.update(null, sign = true, signFilled = true, now = 61_001))
    }

    @Test fun aStoppedCarKeepsTheLimitWhileWazeHidesItsSign() {
        hold.update(80, true, false, 0); hold.update(80, true, false, 1_000)
        assertEquals(80, hold.update(null, sign = false, signFilled = false, now = 120_000, stopped = true))
        // Moving again, the no-sign hold counts from the last stopped frame.
        assertEquals(80, hold.update(null, sign = false, signFilled = false, now = 139_000))
        assertNull(hold.update(null, sign = false, signFilled = false, now = 140_001))
    }

    @Test fun anUnreadableSignStillDropsTheLimitOnceMoving() {
        hold.update(80, true, false, 0); hold.update(80, true, false, 1_000)
        assertEquals(80, hold.update(null, sign = true, signFilled = false, now = 4_000))
        assertNull(hold.update(null, sign = true, signFilled = false, now = 5_001))
    }
}
