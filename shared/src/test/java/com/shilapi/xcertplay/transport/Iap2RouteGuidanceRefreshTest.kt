package com.shilapi.xcertplay.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2RouteGuidanceRefreshTest {
    @Test
    fun retriesAtBoundedIntervalsUntilExhausted() {
        var now = 0L
        val refresh = Iap2RouteGuidanceRefresh(
            retryIntervalMillis = 2_500,
            maxRetries = 3,
            nowNanos = { now },
        )

        assertEquals(2_500L, refresh.pollTimeoutMillis())
        assertNull(refresh.retryIfDue())

        now = 2_499L * 1_000_000L
        assertNull(refresh.retryIfDue())
        assertEquals(1L, refresh.pollTimeoutMillis())

        now = 2_500L * 1_000_000L
        assertEquals(1, refresh.retryIfDue())
        assertNull(refresh.retryIfDue())
        assertEquals(2_500L, refresh.pollTimeoutMillis())

        now = 5_000L * 1_000_000L
        assertEquals(2, refresh.retryIfDue())
        now = 7_500L * 1_000_000L
        assertEquals(3, refresh.retryIfDue())
        assertNull(refresh.retryIfDue())
        assertNull(refresh.pollTimeoutMillis())
    }

    @Test
    fun firstRouteGuidanceMessageConfirmsAndStopsRetries() {
        var now = 0L
        val refresh = Iap2RouteGuidanceRefresh(
            retryIntervalMillis = 2_500,
            maxRetries = 4,
            nowNanos = { now },
        )

        assertFalse(refresh.onReceivedMessage(0x5001))
        assertFalse(refresh.confirmed)
        assertTrue(refresh.onReceivedMessage(0x5201))
        assertTrue(refresh.confirmed)
        assertFalse(refresh.onReceivedMessage(0x5202))
        now = 10_000L * 1_000_000L
        assertNull(refresh.retryIfDue())
        assertNull(refresh.pollTimeoutMillis())
    }

    @Test
    fun laneGuidanceMessageAlsoConfirmsSubscription() {
        val refresh = Iap2RouteGuidanceRefresh(nowNanos = { 0L })

        assertTrue(refresh.onReceivedMessage(0x5204))
        assertTrue(refresh.confirmed)
    }
}
