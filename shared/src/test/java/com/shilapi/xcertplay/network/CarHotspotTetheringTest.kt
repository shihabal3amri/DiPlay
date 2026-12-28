package com.shilapi.xcertplay.network

import android.os.ResultReceiver
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.shilapi.xcertplay.network.CarHotspotTethering.Result

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CarHotspotTetheringTest {
    @Test fun startFailuresNameTheUnderlyingCause() {
        assertEquals("NoSuchFieldException: mService", CarHotspotTethering.describe(NoSuchFieldException("mService")))
        assertEquals("InvocationTargetException caused by SecurityException: uid 10123",
            CarHotspotTethering.describe(InvocationTargetException(SecurityException("uid 10123"))))
    }

    @Test fun existingHotspotNeedsNoGrantOrStartCall() {
        assertEquals(Result.READY, enable(canWrite = false, state = { true }))
    }

    @Test fun missingPermissionDoesNotTouchTheHotspot() {
        assertEquals(Result.PERMISSION_REQUIRED, enable(canWrite = false))
    }

    @Test fun unreadableStateIsUnsupportedWithoutStartingBlindly() {
        assertEquals(Result.UNSUPPORTED, enable(state = { null }))
    }

    @Test fun successfulRequestStillWaitsForActualHotspotState() {
        assertEquals(Result.TIMED_OUT, enable(start = { it.send(0, null) }))
    }

    @Test fun actualEnabledStateCompletesStartup() {
        var on = false
        assertEquals(Result.READY, enable(state = { on }, start = { on = true }))
    }

    @Test fun asynchronousEnabledStateIsObserved() {
        val on = AtomicBoolean(false)
        var completion: Thread? = null
        val result = CarHotspotTethering.enable(1_000, { false }, { true }, { on.get() }) {
            completion = thread { on.set(true) }
        }
        completion!!.join(1_000)
        assertEquals(Result.READY, result)
    }

    @Test fun platformRejectionIsReported() {
        assertEquals(Result.FAILED, enable(start = { it.send(1, null) }))
    }

    @Test fun missingBinderMethodIsUnsupported() {
        assertEquals(Result.UNSUPPORTED, enable(start = { throw NoSuchMethodException() }))
    }

    @Test fun binderPermissionFailureIsReportedSeparately() {
        assertEquals(Result.PERMISSION_REQUIRED,
            enable(start = { throw InvocationTargetException(SecurityException()) }))
    }

    @Test fun otherBinderFailureIsNotReportedAsPermissionReady() {
        assertEquals(Result.FAILED,
            enable(start = { throw InvocationTargetException(IllegalStateException()) }))
    }

    @Test fun missingBinderMethodFallsBackToAdb() {
        var on = false
        val result = CarHotspotTethering.enable(
            1_000, { false }, { true }, { on },
            startFallback = { on = true; true },
            start = { throw NoSuchMethodException() },
        )
        assertEquals(Result.READY, result)
    }

    @Test fun securityExceptionFallsBackToAdb() {
        var on = false
        val result = CarHotspotTethering.enable(
            1_000, { false }, { true }, { on },
            startFallback = { on = true; true },
            start = { throw InvocationTargetException(SecurityException()) },
        )
        assertEquals(Result.READY, result)
    }

    @Test fun failedAdbFallbackReportsOriginalDiagnostic() {
        val result = CarHotspotTethering.enable(
            20, { false }, { true }, { false },
            startFallback = { false },
            start = { throw NoSuchMethodException() },
        )
        assertEquals(Result.UNSUPPORTED, result)
    }

    @Test fun cancellationDuringReflectionFailureDoesNotStartTheFallback() {
        var cancelled = false
        var fallbackCalls = 0
        val result = CarHotspotTethering.enable(1_000, { cancelled }, { true }, { false },
            startFallback = { fallbackCalls++; true },
            start = { cancelled = true; throw SecurityException() })
        assertEquals(Result.CANCELLED, result)
        assertEquals(0, fallbackCalls)
    }

    @Test fun anExpiredReflectionAttemptDoesNotGetAnotherAdbBudget() {
        var fallbackCalls = 0
        val result = CarHotspotTethering.enable(20, { false }, { true }, { false },
            startFallback = { fallbackCalls++; true },
            start = { Thread.sleep(30); throw NoSuchMethodException() })
        assertEquals(Result.TIMED_OUT, result)
        assertEquals(0, fallbackCalls)
    }

    @Test fun unknownAppStateCanUseAFallbackWhichIndependentlyObservesTheAp() {
        var observed: Boolean? = null
        val result = CarHotspotTethering.enable(1_000, { false }, { true }, { observed },
            startFallback = { observed = true; true }, start = { fail("Do not invoke reflection with unknown state") })
        assertEquals(Result.READY, result)
    }

    @Test fun acceptingAFallbackRequestDoesNotInventObservableReadiness() {
        val result = CarHotspotTethering.enable(20, { false }, { true }, { null },
            startFallback = { true }, start = { fail("Do not start blindly") })
        assertEquals(Result.TIMED_OUT, result)
    }

    @Test fun anAdbEnabledObservationCannotMaskALaterPlatformOffState() {
        val observed = AtomicReference<Boolean?>()
        val state = CarHotspotTethering.stateWithAdbObservation({ false }, observed)
        val result = CarHotspotTethering.enable(20, { false }, { true }, state,
            startFallback = { observed.set(true); true }, start = { throw NoSuchMethodException() })
        assertEquals(Result.TIMED_OUT, result)
    }

    @Test fun anAdbEnabledObservationAllowsHiddenPlatformStatusToCompleteStartup() {
        val observed = AtomicReference<Boolean?>()
        val state = CarHotspotTethering.stateWithAdbObservation({ null }, observed)
        val result = CarHotspotTethering.enable(1_000, { false }, { true }, state,
            startFallback = { observed.set(true); true }, start = { fail("Do not start blindly") })
        assertEquals(Result.READY, result)
    }

    @Test fun aFallbackExceptionPreservesTheOriginalPermissionDiagnostic() {
        val result = CarHotspotTethering.enable(1_000, { false }, { true }, { false },
            startFallback = { throw IllegalStateException("ADB unavailable") }, start = { throw SecurityException() })
        assertEquals(Result.PERMISSION_REQUIRED, result)
    }

    @Test fun cancellationWhileReadingEnabledStateCannotReportReady() {
        var cancelled = false
        assertEquals(Result.CANCELLED, enable(cancelled = { cancelled }, state = {
            cancelled = true
            true
        }))
    }

    @Test fun anExpiredStatusReadCannotReportReadyOrStartAnything() {
        val result = CarHotspotTethering.enable(20, { false }, { true }, {
            Thread.sleep(30)
            true
        }, startFallback = { fail("No fallback after expiry"); false },
            start = { fail("No reflection after expiry") })
        assertEquals(Result.TIMED_OUT, result)
    }

    @Test fun anInterruptedFallbackPreservesCancellation() {
        try {
            val result = CarHotspotTethering.enable(1_000, { false }, { true }, { null },
                startFallback = { throw InterruptedException() }, start = { fail("Do not start blindly") })
            assertEquals(Result.CANCELLED, result)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test fun cancelledRequestDoesNotStartTheHotspot() {
        assertEquals(Result.CANCELLED, enable(cancelled = { true }))
    }

    @Test fun cancellationDuringStartupStopsWaitingWithoutAnotherRequest() {
        var cancelled = false
        var calls = 0
        assertEquals(Result.CANCELLED, enable(cancelled = { cancelled }, start = {
            calls++
            cancelled = true
        }))
        assertEquals(1, calls)
    }

    @Test fun concurrentRequestsShareOneStartAndRecheckStateAfterWaiting() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val on = AtomicBoolean(false)
        val calls = AtomicInteger(0)
        var first: Result? = null
        var second: Result? = null
        val one = thread {
            first = CarHotspotTethering.enable(1_000, { false }, { true }, { on.get() }) {
                calls.incrementAndGet()
                entered.countDown()
                check(release.await(2, TimeUnit.SECONDS))
                on.set(true)
            }
        }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val two = thread {
            second = CarHotspotTethering.enable(1_000, { false }, { true }, { on.get() }) {
                calls.incrementAndGet()
            }
        }
        release.countDown()
        one.join(2_000); two.join(2_000)
        assertFalse(one.isAlive); assertFalse(two.isAlive)
        assertEquals(Result.READY, first); assertEquals(Result.READY, second)
        assertEquals(1, calls.get())
    }

    @Test fun restartWaitsForDisabledNotJustNotEnabledThenStartsAgain() {
        val enabled = AtomicBoolean(true)
        val disabled = AtomicBoolean(false)
        val events = mutableListOf<String>()
        val result = CarHotspotTethering.restart(
            timeoutMillis = 1_500,
            isCancelled = { false },
            canWrite = { true },
            isEnabled = { enabled.get() },
            isDisabled = { disabled.get() },
            stop = {
                events += "stop"
                // Simulates WIFI_AP_STATE_DISABLING: isEnabled is false, isDisabled is still false.
                enabled.set(false)
                thread {
                    Thread.sleep(60)
                    events += "disabled"
                    disabled.set(true)
                }
            },
            start = {
                assertTrue("start must wait until isDisabled is true", disabled.get())
                events += "start"
                disabled.set(false)
                enabled.set(true)
            },
            stopTimeoutMillis = 1_000,
            settleMillis = 20,
        )
        assertEquals(Result.READY, result)
        assertEquals(listOf("stop", "disabled", "start"), events)
    }

    @Test fun restartSkipsStopWhenAlreadyDisabled() {
        var stopped = 0
        var started = 0
        val on = AtomicBoolean(false)
        val result = CarHotspotTethering.restart(
            timeoutMillis = 1_000,
            isCancelled = { false },
            canWrite = { true },
            isEnabled = { on.get() },
            isDisabled = { !on.get() },
            stop = { stopped++ },
            start = { started++; on.set(true) },
            settleMillis = 0,
        )
        assertEquals(Result.READY, result)
        assertEquals(0, stopped)
        assertEquals(1, started)
    }

    @Test fun restartRequiresWritePermissionWithoutStopping() {
        var stopped = 0
        val result = CarHotspotTethering.restart(
            timeoutMillis = 1_000,
            isCancelled = { false },
            canWrite = { false },
            isEnabled = { true },
            isDisabled = { false },
            stop = { stopped++ },
            start = { fail("Unexpected start") },
            settleMillis = 0,
        )
        assertEquals(Result.PERMISSION_REQUIRED, result)
        assertEquals(0, stopped)
    }

    @Test fun restartTimesOutWithoutStartingIfApNeverReachesDisabled() {
        var started = 0
        val result = CarHotspotTethering.restart(
            timeoutMillis = 200,
            isCancelled = { false },
            canWrite = { true },
            isEnabled = { false },
            isDisabled = { false },
            stop = {},
            start = { started++ },
            stopTimeoutMillis = 60,
            settleMillis = 0,
        )
        assertEquals(Result.TIMED_OUT, result)
        assertEquals(0, started)
    }

    @Test fun restartFallsBackToAdbWhenReflectionStopAndStartFail() {
        var on = true
        var stopFallbacks = 0
        var startFallbacks = 0
        val result = CarHotspotTethering.restart(
            timeoutMillis = 1_000,
            isCancelled = { false },
            canWrite = { true },
            isEnabled = { on },
            isDisabled = { !on },
            stopFallback = { stopFallbacks++; on = false; true },
            startFallback = { startFallbacks++; on = true; true },
            stop = { throw SecurityException("no stop") },
            start = { throw NoSuchMethodException("no start") },
            settleMillis = 0,
        )
        assertEquals(Result.READY, result)
        assertEquals(1, stopFallbacks)
        assertEquals(1, startFallbacks)
    }

    @Test fun restartReturnsUnsupportedWhenStateIsUnreadableAndNoFallbackRecovers() {
        val result = CarHotspotTethering.restart(
            timeoutMillis = 1_000,
            isCancelled = { false },
            canWrite = { true },
            isEnabled = { null },
            isDisabled = { null },
            stopFallback = { false },
            stop = { fail("Must not call reflection stop with unreadable state") },
            start = { fail("Must not call reflection start") },
            settleMillis = 0,
        )
        assertEquals(Result.UNSUPPORTED, result)
    }

    @Test fun restartRespectsCancellationDuringStopWaitAndSettle() {
        var cancelled = false
        var started = 0
        assertEquals(Result.CANCELLED, CarHotspotTethering.restart(
            timeoutMillis = 1_000,
            isCancelled = { cancelled },
            canWrite = { true },
            isEnabled = { true },
            isDisabled = { cancelled = true; false },
            stop = {},
            start = { started++ },
            settleMillis = 0,
        ))
        assertEquals(0, started)

        cancelled = false
        assertEquals(Result.CANCELLED, CarHotspotTethering.restart(
            timeoutMillis = 1_000,
            isCancelled = { cancelled },
            canWrite = { true },
            isEnabled = { true },
            isDisabled = { false },
            stopFallback = { true },
            stop = { throw NoSuchMethodException() },
            start = { started++ },
            settleMillis = 200,
            log = { if ("starting again" in it) cancelled = true },
        ))
        assertEquals(0, started)
    }

    private fun enable(
        canWrite: Boolean = true,
        state: () -> Boolean? = { false },
        cancelled: () -> Boolean = { false },
        start: (ResultReceiver) -> Unit = { fail("Unexpected hotspot mutation") },
    ): Result = CarHotspotTethering.enable(20, cancelled, { canWrite }, state, start)
}
