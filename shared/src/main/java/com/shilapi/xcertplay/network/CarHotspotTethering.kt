package com.shilapi.xcertplay.network

import android.content.Context
import android.os.Bundle
import android.os.ResultReceiver
import android.provider.Settings
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Uses the car's saved hotspot configuration and never writes the saved configuration; writes happen
 *  once from the settings screen, after the driver confirms. Normal [enable] never stops a running
 *  hotspot; [restart] stops and restarts it only during automatic stuck-hotspot recovery. */
object CarHotspotTethering {
    private val startupLock = ReentrantLock()
    private const val STOP_WAIT_MILLIS = 4_000L
    private const val RESTART_SETTLE_MILLIS = 500L

    enum class Result(val diagnostic: String) {
        READY("Car hotspot is on"),
        PERMISSION_REQUIRED("Hotspot control permission is missing"),
        UNSUPPORTED("This firmware does not support automatic hotspot startup"),
        FAILED("The car could not start its hotspot"),
        TIMED_OUT("Timed out waiting for the car hotspot"),
        CANCELLED("Hotspot startup was cancelled"),
    }

    fun permitted(context: Context): Boolean = Settings.System.canWrite(context)

    /** Whether this Android version lets an app with [permitted] access start tethering itself, without ADB. */
    fun appStartSupported(): Boolean = PlatformTetheringStart.supported()

    /** Blocking; serialize startup and connection requests, checking cancellation after acquiring the lock. */
    fun enable(
        context: Context,
        isCancelled: () -> Boolean,
        timeoutMillis: Long = WirelessStartupPolicy.HOTSPOT_READY_MILLIS,
        log: (String) -> Unit,
    ): Result {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        val observedAdbState = AtomicReference<Boolean?>()
        return enableUntil(
            deadline,
            isCancelled,
            { permitted(context) },
            stateWithAdbObservation({ CarHotspotStatus.isEnabled(context) }, observedAdbState),
            startFallback = startAdb(context, deadline, isCancelled, observedAdbState, log),
            start = startReflection(context, log),
        ).also {
            if (it != Result.READY && it != Result.CANCELLED)
                log("car hotspot: Android state=${CarHotspotStatus.isEnabled(context) ?: "unknown"} writeSettings=${permitted(context)}")
            log("car hotspot auto-enable: ${it.diagnostic}")
        }
    }

    /** Blocking; stops a stuck hotspot, waits for it to stop, settles briefly, then starts it again. */
    fun restart(
        context: Context,
        isCancelled: () -> Boolean,
        timeoutMillis: Long = WirelessStartupPolicy.HOTSPOT_READY_MILLIS,
        log: (String) -> Unit,
    ): Result {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        val observedAdbState = AtomicReference<Boolean?>()
        val stopReflection: () -> Unit = {
            try {
                PlatformTetheringStart.stop(context, log)
            } catch (error: Exception) {
                log("car hotspot: Android stop request failed ${describe(error)}")
                throw error
            }
        }
        val stopAdb: () -> Boolean = {
            val remainingNanos = deadline - System.nanoTime()
            val stopBudgetMillis = minOf(STOP_WAIT_MILLIS, (remainingNanos / 2_000_000L).coerceAtLeast(1L))
            val stopDeadline = minOf(deadline, System.nanoTime() + stopBudgetMillis * 1_000_000L)
            withAdb(context, stopDeadline, isCancelled, log) { adb ->
                CarHotspotAdbFallback.stop(
                    stopDeadline, isCancelled,
                    state = { CarHotspotStatus.isEnabled(context) },
                    disabledState = { CarHotspotStatus.isDisabled(context) },
                    shell = adb::shell, log = log,
                    helper = shellTetheringStopHelper(context),
                )
            }
        }
        return restartUntil(
            deadline = deadline,
            isCancelled = isCancelled,
            canWrite = { permitted(context) },
            isEnabled = stateWithAdbObservation({ CarHotspotStatus.isEnabled(context) }, observedAdbState),
            isDisabled = { CarHotspotStatus.isDisabled(context) },
            stopFallback = stopAdb,
            startFallback = startAdb(context, deadline, isCancelled, observedAdbState, log),
            stop = stopReflection,
            start = startReflection(context, log),
            stopTimeoutMillis = STOP_WAIT_MILLIS,
            settleMillis = RESTART_SETTLE_MILLIS,
            log = log,
        ).also {
            if (it != Result.READY && it != Result.CANCELLED)
                log("car hotspot: Android state=${CarHotspotStatus.isEnabled(context) ?: "unknown"} writeSettings=${permitted(context)}")
            log("car hotspot restart: ${it.diagnostic}")
        }
    }

    private fun startReflection(context: Context, log: (String) -> Unit): (ResultReceiver) -> Unit = { receiver ->
        try {
            PlatformTetheringStart.start(context, receiver, log)
        } catch (error: Exception) {
            // #616: the report did not say which start path failed.
            log("car hotspot: Android start request failed ${describe(error)}")
            throw error
        }
    }

    private fun startAdb(
        context: Context,
        deadline: Long,
        isCancelled: () -> Boolean,
        observedAdbState: AtomicReference<Boolean?>,
        log: (String) -> Unit,
    ): () -> Boolean = {
        withAdb(context, deadline, isCancelled, log) { adb ->
            CarHotspotAdbFallback.start(deadline, isCancelled,
                state = { CarHotspotStatus.isEnabled(context) }, shell = adb::shell, log = log,
                helper = shellTetheringHelper(context))
                .also { if (it) observedAdbState.set(true) }
        }
    }

    private fun withAdb(
        context: Context,
        deadline: Long,
        isCancelled: () -> Boolean,
        log: (String) -> Unit,
        action: (LocalAdb) -> Boolean,
    ): Boolean {
        val client = AtomicReference<LocalAdb?>()
        return CarHotspotAdbFallback.bounded(deadline, isCancelled,
            abort = { client.get()?.cancelPendingOperations() }) {
            val adb = LocalAdb(AdbKeys.load(context))
            client.set(adb)
            adb.use {
                val access = if (isCancelled() || Thread.currentThread().isInterrupted || System.nanoTime() >= deadline) null
                    else adb.connect(mayAsk = false)
                if (access != null && access != LocalAdb.Access.READY) log("car hotspot: ADB access=$access")
                if (access != LocalAdb.Access.READY) false else action(adb)
            }
        }
    }

    /** The shell's own tethering call ([CarHotspotStartMain]), for firmware without a hotspot command. */
    private fun shellTetheringHelper(context: Context): String = CarHotspotStartMain.command(context.applicationInfo.sourceDir)

    private fun shellTetheringStopHelper(context: Context): String = CarHotspotStartMain.stopCommand(context.applicationInfo.sourceDir)

    internal fun describe(error: Throwable): String {
        val cause = (error as? InvocationTargetException)?.targetException ?: error
        val reason = cause.javaClass.simpleName + (cause.message?.let { ": ${it.take(100)}" } ?: "")
        return if (cause === error) reason else "${error.javaClass.simpleName} caused by $reason"
    }

    /** An ADB observation supplements hidden platform status, but never overrides a current off state. */
    internal fun stateWithAdbObservation(
        platformState: () -> Boolean?,
        observation: AtomicReference<Boolean?>,
    ): () -> Boolean? = { platformState() ?: observation.get() }

    internal fun enable(
        timeoutMillis: Long,
        isCancelled: () -> Boolean,
        canWrite: () -> Boolean,
        isEnabled: () -> Boolean?,
        start: (ResultReceiver) -> Unit,
    ): Result = enable(timeoutMillis, isCancelled, canWrite, isEnabled, null, start)

    internal fun enable(
        timeoutMillis: Long,
        isCancelled: () -> Boolean,
        canWrite: () -> Boolean,
        isEnabled: () -> Boolean?,
        startFallback: (() -> Boolean)?,
        start: (ResultReceiver) -> Unit,
    ): Result = enableUntil(System.nanoTime() + timeoutMillis * 1_000_000L,
        isCancelled, canWrite, isEnabled, startFallback, start)

    internal fun restart(
        timeoutMillis: Long,
        isCancelled: () -> Boolean,
        canWrite: () -> Boolean,
        isEnabled: () -> Boolean?,
        isDisabled: () -> Boolean?,
        stopFallback: (() -> Boolean)? = null,
        startFallback: (() -> Boolean)? = null,
        stop: () -> Unit,
        start: (ResultReceiver) -> Unit,
        stopTimeoutMillis: Long = STOP_WAIT_MILLIS,
        settleMillis: Long = RESTART_SETTLE_MILLIS,
        log: (String) -> Unit = {},
    ): Result = restartUntil(
        deadline = System.nanoTime() + timeoutMillis * 1_000_000L,
        isCancelled = isCancelled,
        canWrite = canWrite,
        isEnabled = isEnabled,
        isDisabled = isDisabled,
        stopFallback = stopFallback,
        startFallback = startFallback,
        stop = stop,
        start = start,
        stopTimeoutMillis = stopTimeoutMillis,
        settleMillis = settleMillis,
        log = log,
    )

    private fun stopped(deadline: Long, isCancelled: () -> Boolean): Result? = when {
        isCancelled() || Thread.currentThread().isInterrupted -> Result.CANCELLED
        System.nanoTime() >= deadline -> Result.TIMED_OUT
        else -> null
    }

    private fun acquireLock(deadline: Long, isCancelled: () -> Boolean): Result? {
        while (true) {
            stopped(deadline, isCancelled)?.let { return it }
            val remaining = (deadline - System.nanoTime()) / 1_000_000L
            if (remaining <= 0) return Result.TIMED_OUT
            try {
                if (startupLock.tryLock(minOf(250L, remaining), TimeUnit.MILLISECONDS)) return null
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return Result.CANCELLED
            }
        }
    }

    private fun isFallbackRecoverable(error: Exception): Boolean =
        (error is ReflectiveOperationException && error !is InvocationTargetException) ||
            error is SecurityException ||
            (error is InvocationTargetException && error.targetException is SecurityException)

    private fun errorResult(error: Exception): Result = when {
        error is InvocationTargetException ->
            if (error.targetException is SecurityException) Result.PERMISSION_REQUIRED else Result.FAILED
        error is ReflectiveOperationException -> Result.UNSUPPORTED
        error is SecurityException -> Result.PERMISSION_REQUIRED
        else -> Result.FAILED
    }

    private fun enableUntil(
        deadline: Long,
        isCancelled: () -> Boolean,
        canWrite: () -> Boolean,
        isEnabled: () -> Boolean?,
        startFallback: (() -> Boolean)?,
        start: (ResultReceiver) -> Unit,
    ): Result {
        acquireLock(deadline, isCancelled)?.let { return it }
        try {
            stopped(deadline, isCancelled)?.let { return it }
            val initialState = isEnabled()
            stopped(deadline, isCancelled)?.let { return it }
            if (initialState == true) return Result.READY
            val permission = canWrite()
            stopped(deadline, isCancelled)?.let { return it }
            if (!permission) return Result.PERMISSION_REQUIRED
            return startLocked(deadline, isCancelled, isEnabled, startFallback, start, initialState)
        } finally {
            startupLock.unlock()
        }
    }

    private fun restartUntil(
        deadline: Long,
        isCancelled: () -> Boolean,
        canWrite: () -> Boolean,
        isEnabled: () -> Boolean?,
        isDisabled: () -> Boolean?,
        stopFallback: (() -> Boolean)?,
        startFallback: (() -> Boolean)?,
        stop: () -> Unit,
        start: (ResultReceiver) -> Unit,
        stopTimeoutMillis: Long,
        settleMillis: Long,
        log: (String) -> Unit,
    ): Result {
        fun fallback(action: (() -> Boolean)?): Boolean {
            stopped(deadline, isCancelled)?.let { return false }
            return try { action?.invoke() == true } catch (error: Exception) {
                if (error is InterruptedException) Thread.currentThread().interrupt()
                false
            }
        }
        acquireLock(deadline, isCancelled)?.let { return it }
        try {
            stopped(deadline, isCancelled)?.let { return it }
            val permission = canWrite()
            stopped(deadline, isCancelled)?.let { return it }
            if (!permission) return Result.PERMISSION_REQUIRED
            val initialEnabled = isEnabled()
            stopped(deadline, isCancelled)?.let { return it }
            val initialDisabled = isDisabled()
            stopped(deadline, isCancelled)?.let { return it }
            if (initialDisabled != true) {
                var adbStopped = false
                if (initialEnabled == null && initialDisabled == null) {
                    if (!fallback(stopFallback)) return stopped(deadline, isCancelled) ?: Result.UNSUPPORTED
                    adbStopped = true
                } else {
                    try {
                        stopped(deadline, isCancelled)?.let { return it }
                        stop()
                    } catch (error: Exception) {
                        adbStopped = isFallbackRecoverable(error) && fallback(stopFallback)
                        if (!adbStopped) {
                            stopped(deadline, isCancelled)?.let { return it }
                            return errorResult(error)
                        }
                    }
                }
                if (!adbStopped) {
                    val remainingNanos = deadline - System.nanoTime()
                    if (remainingNanos <= 0) return Result.TIMED_OUT
                    val stopDeadline = System.nanoTime() + minOf(
                        stopTimeoutMillis * 1_000_000L,
                        (remainingNanos / 2).coerceAtLeast(1L),
                    )
                    while (true) {
                        stopped(deadline, isCancelled)?.let { return it }
                        val disabled = isDisabled()
                        stopped(deadline, isCancelled)?.let { return it }
                        if (disabled == true) break
                        val stopRemainingMillis = (stopDeadline - System.nanoTime()) / 1_000_000L
                        if (stopRemainingMillis <= 0) return Result.TIMED_OUT
                        try {
                            Thread.sleep(minOf(250L, stopRemainingMillis))
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return Result.CANCELLED
                        }
                    }
                }
                log("car hotspot restart: hotspot stopped; starting again")
                var settleRemaining = settleMillis
                while (settleRemaining > 0L) {
                    stopped(deadline, isCancelled)?.let { return it }
                    val chunk = minOf(100L, settleRemaining)
                    val remainingMillis = (deadline - System.nanoTime()) / 1_000_000L
                    if (remainingMillis <= 0) return Result.TIMED_OUT
                    try {
                        Thread.sleep(minOf(chunk, remainingMillis))
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return Result.CANCELLED
                    }
                    settleRemaining -= chunk
                }
            }
            stopped(deadline, isCancelled)?.let { return it }
            val afterStopState = isEnabled()
            stopped(deadline, isCancelled)?.let { return it }
            if (afterStopState == true) return Result.READY
            return startLocked(deadline, isCancelled, isEnabled, startFallback, start, afterStopState)
        } finally {
            startupLock.unlock()
        }
    }

    private fun startLocked(
        deadline: Long,
        isCancelled: () -> Boolean,
        isEnabled: () -> Boolean?,
        startFallback: (() -> Boolean)?,
        start: (ResultReceiver) -> Unit,
        initialState: Boolean?,
    ): Result {
        fun fallback(): Boolean {
            stopped(deadline, isCancelled)?.let { return false }
            return try { startFallback?.invoke() == true } catch (error: Exception) {
                if (error is InterruptedException) Thread.currentThread().interrupt()
                false
            }
        }
        val unknown = initialState == null
        if (unknown) {
            if (!fallback()) return stopped(deadline, isCancelled) ?: Result.UNSUPPORTED
        }
        val response = AtomicInteger(-1)
        try {
            stopped(deadline, isCancelled)?.let { return it }
            if (!unknown) {
                start(object : ResultReceiver(null) {
                    override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                        response.set(resultCode)
                    }
                })
            }
        } catch (error: Exception) {
            val adbRecovered = isFallbackRecoverable(error) && fallback()
            if (!adbRecovered) {
                stopped(deadline, isCancelled)?.let { return it }
                return errorResult(error)
            }
        }
        while (true) {
            stopped(deadline, isCancelled)?.let { return it }
            val enabled = isEnabled()
            stopped(deadline, isCancelled)?.let { return it }
            if (enabled == true) return Result.READY
            if (response.get() > 0) return Result.FAILED
            val remainingMillis = (deadline - System.nanoTime()) / 1_000_000L
            if (remainingMillis <= 0) return Result.TIMED_OUT
            try {
                Thread.sleep(minOf(250L, remainingMillis))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return Result.CANCELLED
            }
        }
    }
}
