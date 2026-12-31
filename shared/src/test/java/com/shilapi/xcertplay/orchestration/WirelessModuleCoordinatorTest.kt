package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessModuleCoordinatorTest {
    private fun coordinator(cancelled: () -> Boolean = { false }) =
        WirelessModuleCoordinator(isCancelled = cancelled, log = {})

    @Test
    fun transientFailureIsRetriedAndModuleBecomesReady() {
        val coordinator = coordinator()
        var attempts = 0
        val result = coordinator.ensure(WirelessModule.AP, maxAttempts = 3) {
            attempts += 1
            if (attempts < 3) throw IOException("not ready")
            "hotspot"
        }
        assertEquals("hotspot", result)
        assertEquals(3, attempts)
        assertTrue(coordinator.isReady(WirelessModule.AP))
        assertEquals(3, coordinator.snapshot().single { it.module == WirelessModule.AP }.attempts)
    }

    @Test
    fun resetRunsBetweenAttemptsOnly() {
        val coordinator = coordinator()
        var attempts = 0
        var resets = 0
        coordinator.ensure(WirelessModule.BLUETOOTH, maxAttempts = 3, reset = { resets += 1 }) {
            attempts += 1
            if (attempts < 3) throw IOException("not ready")
        }
        assertEquals(3, attempts)
        assertEquals(2, resets)
    }

    @Test
    fun callerCancellationStopsWithoutReset() {
        val cancelled = AtomicBoolean(false)
        val coordinator = coordinator { cancelled.get() }
        var attempts = 0
        var resets = 0
        val failure = assertThrows(IOException::class.java) {
            coordinator.ensure(WirelessModule.AP, maxAttempts = 3, reset = { resets += 1 }) {
                attempts += 1
                cancelled.set(true)
                throw IOException("cancelled")
            }
        }
        assertEquals("cancelled", failure.message)
        assertEquals(1, attempts)
        assertEquals(0, resets)
    }

    @Test
    fun alreadyCancelledCallerDoesNotStartOperation() {
        val coordinator = coordinator { true }
        var attempts = 0
        assertThrows(InterruptedIOException::class.java) {
            coordinator.ensure(WirelessModule.AP, maxAttempts = 3) { attempts += 1 }
        }
        assertEquals(0, attempts)
    }

    @Test
    fun interruptedIoAloneIsNotTreatedAsCancellation() {
        val coordinator = coordinator()
        var attempts = 0
        val result = coordinator.ensure(WirelessModule.BLUETOOTH, maxAttempts = 2) {
            attempts += 1
            if (attempts == 1) throw InterruptedIOException("transient timeout")
            "ready"
        }
        assertEquals("ready", result)
        assertEquals(2, attempts)
    }

    @Test
    fun nonRetryableStartupFailureStopsImmediately() {
        val coordinator = coordinator()
        val failure = WirelessStartupException(
            WirelessStartupFailure.BLUETOOTH_NOT_CONNECTED,
            "connect the phone",
        )
        var attempts = 0
        var resets = 0
        val thrown = assertThrows(WirelessStartupException::class.java) {
            coordinator.ensure(
                WirelessModule.BLUETOOTH,
                maxAttempts = 3,
                reset = { resets += 1 },
                shouldRetry = { it.isRetryableWirelessFailure() },
            ) {
                attempts += 1
                throw failure
            }
        }
        assertSame(failure, thrown)
        assertEquals(1, attempts)
        assertEquals(0, resets)
    }

    @Test
    fun wrappedNonRetryableStartupFailureStopsImmediately() {
        val failure = IOException(
            "hotspot",
            WirelessStartupException(WirelessStartupFailure.HOTSPOT_CONFIGURATION, "hotspot is off"),
        )
        assertFalse(failure.isRetryableWirelessFailure())
    }

    @Test
    fun ordinaryIoFailureIsRetryable() {
        assertTrue(IOException("io").isRetryableWirelessFailure())
        assertTrue(
            WirelessStartupException(WirelessStartupFailure.HOTSPOT_NOT_READY, "not ready")
                .isRetryableWirelessFailure(),
        )
        assertFalse(IllegalStateException("bug").isRetryableWirelessFailure())
    }

    @Test
    fun errorIsNeverRetriedOrReset() {
        val coordinator = coordinator()
        val failure = AssertionError("boom")
        var attempts = 0
        var resets = 0
        val thrown = assertThrows(AssertionError::class.java) {
            coordinator.ensure(WirelessModule.AP, maxAttempts = 3, reset = { resets += 1 }) {
                attempts += 1
                throw failure
            }
        }
        assertSame(failure, thrown)
        assertEquals(1, attempts)
        assertEquals(0, resets)
        assertEquals(
            WirelessModuleState.FAILED,
            coordinator.snapshot().single { it.module == WirelessModule.AP }.state,
        )
    }

    @Test
    fun resetFailureIsSuppressedOnOriginalFailure() {
        val coordinator = coordinator()
        val failure = IOException("start failed")
        val resetFailure = IllegalStateException("reset failed")
        var attempts = 0
        val thrown = assertThrows(IOException::class.java) {
            coordinator.ensure(
                WirelessModule.AP,
                maxAttempts = 2,
                reset = { throw resetFailure },
            ) {
                attempts += 1
                throw failure
            }
        }
        assertSame(failure, thrown)
        assertEquals(1, attempts)
        assertArrayEquals(arrayOf(resetFailure), thrown.suppressed)
    }
}
