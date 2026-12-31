package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import java.util.concurrent.atomic.AtomicInteger

/** Runs entirely on the HOTSPOT lane. Callback threads only notify a request-local atomic. */
class EarlyApStartup(
    private val journal: Journal,
    private val sample: () -> Sample,
    private val mode: () -> Int,
    private val clock: () -> Long,
    private val pause: (Long) -> Unit,
    private val checkCurrent: () -> Unit,
    private val gate: () -> Gate,
    private val start: ((Int) -> Unit) -> Unit,
    private val phase: (String) -> Unit,
    private val timeoutMs: Long = 60_000,
    private val startAllowed: () -> Boolean = { true },
) {
    data class Sample(val ap: Int, val sta: Int)
    interface Journal {
        fun hasPending(): Boolean
        fun markPending()
        fun clear()
    }
    interface Gate : AutoCloseable { fun arm(): Boolean }
    class Failed(message: String) : IllegalStateException(message)
    class Unknown(message: String, cause: Throwable? = null) :
        IllegalStateException("EARLY_AP_COMPLETION_UNKNOWN $message", cause)

    fun run(directFiveGhz: Boolean) {
        phase("enter")
        if (journal.hasPending()) throw Unknown("boot_pending_no_replay")
        checkCurrent()
        if (mode() != 2) throw Failed("EARLY_AP_DEFERRED_POLICY OEM mode must be 2; no takeover")
        val deadline = clock() + timeoutMs
        var native: Gate? = null
        var dirty = false
        var invoked = false
        var terminal = false
        var unknown = false
        var mayStart = !directFiveGhz
        val callback = AtomicInteger(Int.MIN_VALUE)
        var callbackCode = Int.MIN_VALUE
        fun checkStartAllowed() {
            if (!invoked && !startAllowed()) throw Failed("EARLY_AP_USER_DISABLED")
        }
        fun waitNext() {
            checkCurrent()
            if (clock() >= deadline) throw Failed("AP readiness timed out")
            pause(minOf(25, (deadline - clock()).coerceAtLeast(1)))
        }
        fun pending() {
            checkStartAllowed()
            // A failed durable write must never fall through to invocation.
            dirty = true
            journal.markPending()
            checkStartAllowed()
        }
        try {
            var state = sample()
            phase("initial_state ap=${state.ap} sta=${state.sta} coldStart=${state.ap == 11}")
            while (state.ap == 10) { waitNext(); state = sample() }
            if (state.ap == 13) {
                phase("reuse_existing")
            } else {
                if (state.ap == 14) throw Failed("AP failed before request")
                if (state.ap == 12) {
                    phase("follow_existing")
                } else {
                    if (state.ap != 11) throw Failed("Unsupported AP state=${state.ap}")
                    if (state.sta != 1) throw Failed("EARLY_AP_DEFERRED_STA_ACTIVE state=${state.sta}; no takeover")
                    if (directFiveGhz) {
                        pending() // Also recover conservatively if root dies while tracing.
                        checkStartAllowed()
                        native = gate()
                        val armed = native.arm()
                        checkStartAllowed()
                        mayStart = armed
                        if (armed) phase("gate_armed")
                        state = sample()
                        if (!armed && state.ap !in setOf(12, 13))
                            throw Failed("First-select gate not ARMED; no early START")
                    }
                    // Read STA first, then recheck AP immediately before committing a request.
                    state = sample()
                    if (state.ap == 11 && state.sta != 1) throw Failed("EARLY_AP_DEFERRED_STA_ACTIVE state=${state.sta}; no takeover")
                    checkCurrent()
                    state = sample()
                    when (state.ap) {
                        13 -> phase("reuse_existing")
                        12 -> phase("follow_existing")
                        11 -> {
                            if (!mayStart) throw Failed("First-select gate not ARMED; no early START")
                            if (state.sta != 1) throw Failed("EARLY_AP_DEFERRED_STA_ACTIVE changed=${state.sta}; no takeover")
                            pending()
                            checkCurrent()
                            // Durable IO can take time: read STA then AP again after fsync.
                            state = sample()
                            when (state.ap) {
                                13 -> phase("reuse_existing")
                                12 -> phase("follow_existing")
                                11 -> {
                                    if (state.sta != 1) throw Failed("EARLY_AP_DEFERRED_STA_ACTIVE beforeInvocation=${state.sta}; no takeover")
                                    phase("start_requested initialApState=11 coldStart=true")
                                    checkStartAllowed()
                                    invoked = true // Binder can throw after accepting the request.
                                    start { code -> callback.compareAndSet(Int.MIN_VALUE, code) }
                                    phase("start_returned")
                                }
                                else -> throw Failed("AP changed after journal state=${state.ap}; no START")
                            }
                        }
                        else -> throw Failed("AP changed state=${state.ap}; no START")
                    }
                }
                var enablingLogged = false
                while (true) {
                    checkCurrent()
                    val notified = callback.get()
                    if (notified != Int.MIN_VALUE && callbackCode == Int.MIN_VALUE) {
                        callbackCode = notified
                        phase("tether_callback code=$notified")
                    }
                    state = sample()
                    if (state.ap == 13 || state.ap == 14) {
                        terminal = true
                        if (state.ap == 14) throw Failed("AP failed; callback=$callbackCode")
                        // 0 is an acceptance signal, never AP readiness. Preserve raw OEM codes.
                        if (callbackCode != Int.MIN_VALUE && callbackCode != 0)
                            throw Failed("Tether callback rejected code=$callbackCode; AP terminal")
                        phase("ap_enabled")
                        break
                    }
                    if (state.ap == 12 && !enablingLogged) { phase("ap_enabling"); enablingLogged = true }
                    waitNext()
                }
            }
        } catch (failure: Throwable) {
            if (failure is Unknown) { unknown = true; throw failure }
            if (invoked && !terminal) {
                unknown = true
                throw Unknown("request_may_have_started", failure)
            }
            throw failure
        } finally {
            try { native?.close() }
            catch (failure: Throwable) {
                unknown = true
                throw Unknown("FIRST_SELECT_GATE_UNKNOWN cleanup_unconfirmed", failure)
            } finally {
                if (dirty && !unknown) {
                    try { journal.clear() }
                    catch (failure: Throwable) {
                        // A failed completion fsync must not publish a reusable journal.
                        try { journal.markPending() } catch (persistFailure: Throwable) { failure.addSuppressed(persistFailure) }
                        throw Unknown("journal_completion_unconfirmed", failure)
                    }
                }
            }
        }
        phase("complete")
    }
}
