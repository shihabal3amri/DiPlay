package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import java.io.IOException
import java.io.InterruptedIOException

internal enum class WirelessModule {
    ROOT,
    AP,
    BLUETOOTH,
    SESSION,
}

internal enum class WirelessModuleState {
    PENDING,
    STARTING,
    READY,
    FAILED,
}

internal data class WirelessModuleSnapshot(
    val module: WirelessModule,
    val state: WirelessModuleState,
    val attempts: Int,
)

/**
 * Owns module readiness and retries for one wireless connection attempt.
 * A reset callback must release only that module's resources.
 */
internal class WirelessModuleCoordinator(
    private val isCancelled: () -> Boolean,
    private val log: (String) -> Unit,
) {
    private val states = WirelessModule.entries.associateWith {
        WirelessModuleState.PENDING
    }.toMutableMap()
    private val attempts = WirelessModule.entries.associateWith { 0 }.toMutableMap()

    @Synchronized
    fun isReady(module: WirelessModule): Boolean = states[module] == WirelessModuleState.READY

    @Synchronized
    fun snapshot(): List<WirelessModuleSnapshot> = WirelessModule.entries.map {
        WirelessModuleSnapshot(it, states.getValue(it), attempts.getValue(it))
    }

    @Synchronized
    fun markReady(module: WirelessModule) {
        states[module] = WirelessModuleState.READY
    }

    @Synchronized
    fun markFailed(module: WirelessModule) {
        states[module] = WirelessModuleState.FAILED
    }

    fun <T> ensure(
        module: WirelessModule,
        maxAttempts: Int,
        delayMillis: Long = 0,
        reset: () -> Unit = {},
        shouldRetry: (Throwable) -> Boolean = { true },
        operation: () -> T,
    ): T {
        require(maxAttempts >= 1)
        var lastFailure: Throwable? = null
        repeat(maxAttempts) { index ->
            if (isCancelled()) throw InterruptedIOException("Wireless $module cancelled")
            setState(module, WirelessModuleState.STARTING)
            recordAttempt(module)
            try {
                val result = operation()
                setState(module, WirelessModuleState.READY)
                log("WIRELESS_MODULE module=$module state=ready attempts=${attempts.getValue(module)}")
                return result
            } catch (failure: Throwable) {
                lastFailure = failure
                setState(module, WirelessModuleState.FAILED)
                log(
                    "WIRELESS_MODULE module=$module state=failed attempt=${index + 1}/$maxAttempts " +
                        "error=${failure.javaClass.simpleName}:${failure.message}",
                )
                if (failure is Error) throw failure
                val canRetry = index + 1 < maxAttempts &&
                    !isCancelled() &&
                    !Thread.currentThread().isInterrupted &&
                    shouldRetry(failure)
                if (!canRetry) throw failure
                runCatching(reset).onFailure { resetFailure ->
                    log(
                        "WIRELESS_MODULE module=$module reset_failed " +
                            "error=${resetFailure.javaClass.simpleName}:${resetFailure.message}",
                    )
                    failure.addSuppressed(resetFailure)
                    throw failure
                }
                if (delayMillis > 0) Thread.sleep(delayMillis)
            }
        }
        throw checkNotNull(lastFailure)
    }

    @Synchronized
    private fun setState(module: WirelessModule, state: WirelessModuleState) {
        states[module] = state
    }

    @Synchronized
    private fun recordAttempt(module: WirelessModule) {
        attempts[module] = attempts.getValue(module) + 1
    }
}

/**
 * Reuses [WirelessStartupFailure.retryable] instead of maintaining a second error taxonomy.
 * Non-IO failures are treated as programming/configuration errors and are not retried.
 */
internal fun Throwable.isRetryableWirelessFailure(): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (current is WirelessStartupException) return current.reason.retryable
        current = current.cause
    }
    return this is IOException
}
