package com.shilapi.xcertplay.vehicle.adapters.pioneer

import com.shilapi.xcertplay.vehicle.adapters.pioneer.PalWheelKeys.Action.*
import com.shilapi.xcertplay.vehicle.adapters.pioneer.WheelPressRecognizer.Decision.*
import com.shilapi.xcertplay.vehicle.adapters.pioneer.PalWheelKeys.Button
import org.junit.Assert.assertEquals
import org.junit.Test

class WheelPressRecognizerTest {
    private val timeout = 600L
    private val presses = WheelPressRecognizer(timeout)

    private fun send(action: PalWheelKeys.Action, down: Long = 100L, duration: Long = 0L,
                     button: Button = Button.MEDIA_NEXT, active: Boolean = true) =
        presses.accept(PalWheelKeys.Event(if (button == Button.MEDIA_NEXT) 9 else 8,
            action.ordinal + 1, button, action, down, down + duration), active)

    @Test fun dispatchesOnlyOnceAcrossRepeatedDownUpAndClick() {
        assertEquals(PRESSED, send(DOWN))
        assertEquals(DUPLICATE, send(DOWN, duration = 40))
        assertEquals(SHORT, send(UP, duration = timeout - 1))
        assertEquals(DUPLICATE, send(UP, duration = timeout))
        assertEquals(DUPLICATE, send(CLICK, duration = timeout + 1))
    }

    @Test fun explicitLongPressCancelsEvenWhenTimingWouldLookShort() {
        assertEquals(PRESSED, send(DOWN))
        assertEquals(LONG, send(LONG_PRESS, duration = 200))
        assertEquals(DUPLICATE, send(DOWN, duration = 210))
        assertEquals(DUPLICATE, send(UP, duration = 220))
        assertEquals(DUPLICATE, send(CLICK, duration = 230))
    }

    @Test fun durationAloneRejectsLongReleaseAndLongClickAtBoundary() {
        send(DOWN)
        assertEquals(LONG, send(UP, duration = timeout))
        assertEquals(LONG, send(CLICK, down = 800, duration = timeout + 1))
    }

    @Test fun clickOnlyAndRapidDistinctPressesAreNotDebouncedTogether() {
        assertEquals(SHORT, send(CLICK, duration = 10))
        assertEquals(DUPLICATE, send(CLICK, duration = 20))
        assertEquals(PRESSED, send(DOWN, down = 125))
        assertEquals(SHORT, send(CLICK, down = 125, duration = 15))
        assertEquals(DUPLICATE, send(UP, down = 125, duration = 20))
    }

    @Test fun handlesInterleavedKeysAndRejectsStaleOrMalformedEvents() {
        assertEquals(UNPAIRED, send(UP))
        assertEquals(PRESSED, send(DOWN))
        assertEquals(PRESSED, send(DOWN, button = Button.MEDIA_PREVIOUS))
        assertEquals(STALE, send(UP, down = 90))
        assertEquals(INVALID, send(CLICK, duration = -1))
        assertEquals(LONG, send(LONG_PRESS, button = Button.MEDIA_PREVIOUS))
        assertEquals(SHORT, send(UP, duration = 100))
        assertEquals(DUPLICATE, send(UP, button = Button.MEDIA_PREVIOUS))
    }

    @Test fun noPressSurvivesSessionOrServiceReplacement() {
        send(DOWN)
        presses.cancel()
        assertEquals(DUPLICATE, send(UP))
        assertEquals(DUPLICATE, send(CLICK))
        assertEquals(INACTIVE, send(DOWN, down = 200, active = false))
        assertEquals(DUPLICATE, send(CLICK, down = 200))
        assertEquals(SHORT, send(CLICK, down = 300))
    }
}
