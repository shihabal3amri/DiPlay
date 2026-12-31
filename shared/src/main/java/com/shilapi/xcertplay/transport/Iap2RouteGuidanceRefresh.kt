package com.shilapi.xcertplay.transport

/**
 * Bounded StartRouteGuidanceUpdates (0x5200) re-subscription.
 *
 * iAP2 has no explicit acknowledgement for 0x5200: the only observable confirmation is receiving
 * 0x5201, 0x5202 or 0x5204. A subscription sent during wireless bring-up can be lost or ignored
 * by some iPhone versions, leaving HUD updates silent for the whole session. Retry a small number
 * of times until any route guidance update arrives, then stop.
 */
internal class Iap2RouteGuidanceRefresh(
    private val retryIntervalMillis: Long = RETRY_INTERVAL_MILLIS,
    private val maxRetries: Int = MAX_RETRIES,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    init {
        require(retryIntervalMillis > 0) { "retryIntervalMillis must be positive" }
        require(retryIntervalMillis <= Long.MAX_VALUE / NANOS_PER_MILLISECOND) {
            "retryIntervalMillis is too large"
        }
        require(maxRetries >= 0) { "maxRetries must not be negative" }
    }

    private var nextRetryAtNanos = safeAdd(nowNanos(), retryIntervalMillis * NANOS_PER_MILLISECOND)
    private var retries = 0

    var confirmed: Boolean = false
        private set

    /** Returns the 1-based retry number when a retry is due; null once confirmed or exhausted. */
    fun retryIfDue(): Int? {
        if (confirmed || retries >= maxRetries) return null
        val now = nowNanos()
        if (now < nextRetryAtNanos) return null
        retries++
        nextRetryAtNanos = safeAdd(now, retryIntervalMillis * NANOS_PER_MILLISECOND)
        return retries
    }

    /** Milliseconds until the next retry, or null once confirmed or exhausted. */
    fun pollTimeoutMillis(): Long? {
        if (confirmed || retries >= maxRetries) return null
        val remainingNanos = nextRetryAtNanos - nowNanos()
        if (remainingNanos <= 0L) return 0L
        return remainingNanos / NANOS_PER_MILLISECOND +
            if (remainingNanos % NANOS_PER_MILLISECOND == 0L) 0L else 1L
    }

    /** Marks the subscription confirmed on the first route guidance update and reports that transition once. */
    fun onReceivedMessage(messageId: Int): Boolean {
        if (confirmed || messageId !in ROUTE_GUIDANCE_MESSAGE_IDS) return false
        confirmed = true
        return true
    }

    companion object {
        /** 5 retries after the initial bring-up subscription. */
        const val MAX_RETRIES = 5
        const val RETRY_INTERVAL_MILLIS = 2_500L
        private const val NANOS_PER_MILLISECOND = 1_000_000L
        private val ROUTE_GUIDANCE_MESSAGE_IDS = intArrayOf(0x5201, 0x5202, 0x5204)

        private fun safeAdd(a: Long, b: Long): Long =
            if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
    }
}
