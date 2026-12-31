package com.shilapi.xcertplay.vehicle

import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewConfiguration
import com.shilapi.xcertplay.WheelSiriKey
import com.shilapi.xcertplay.vehicle.api.WheelCommand
import java.lang.ref.WeakReference

/** Main-thread owner shared by PAL, the accessibility filter and the foreground window. */
internal class CamryVoiceKey(
    private val session: () -> Any?,
    private val enabled: () -> Boolean,
    private val calling: () -> Boolean,
    private val request: (Any) -> Boolean,
    private val report: (String) -> Unit,
) {
    private class Press(event: KeyEvent, token: Any?) {
        val device = event.deviceId
        val key = event.keyCode
        val scan = event.scanCode
        val down = event.downTime
        val owner = WeakReference(token)
        var claimed = false
        fun matches(event: KeyEvent) = event.deviceId == device && event.keyCode == key &&
            event.scanCode == scan && event.downTime == down
        fun matches(hold: WheelCommand.VoiceHold) =
            kotlin.math.abs(hold.downTime - down) <= ViewConfiguration.getTapTimeout()
    }

    private var pending: Press? = null
    private var cancelled: Press? = null
    private var lastOwner = WeakReference<Any>(null)
    private var lastHold: WheelCommand.VoiceHold? = null
    private var lastRequestAt = 0L

    fun onPal(token: Any, hold: WheelCommand.VoiceHold) {
        val ignored = when {
            session() !== token -> "session"
            !enabled() -> "setting"
            calling() -> "call"
            cancelled?.matches(hold) == true -> "cancelled"
            else -> null
        }
        if (ignored != null) {
            report("Siri: PAL hold ignored reason=$ignored")
            return
        }
        val press = pending?.takeIf { it.matches(hold) }
        if (press != null && press.owner.get() !== token) return
        if (press?.claimed == true) return
        if (dispatch(token, hold, "PAL")) press?.claimed = true
    }

    /** null continues normal DiPlay shortcuts. false passes the key to Android unchanged. */
    fun onAndroid(event: KeyEvent, assigned: Boolean): Boolean? {
        val down = event.action == KeyEvent.ACTION_DOWN
        if (!down && event.action != KeyEvent.ACTION_UP) return null
        val press = pending?.takeIf { it.matches(event) } ?: run {
            if (!assigned && event.keyCode != KeyEvent.KEYCODE_VOICE_ASSIST &&
                event.keyCode != KeyEvent.KEYCODE_ASSIST) return null
            if (!enabled()) return null
            // Never claim DOWN: it may be a short press owned by the native assistant.
            if (!down || event.repeatCount != 0 || event.isCanceled) return false
            Press(event, session()?.takeUnless { calling() }).also { pending = it }
        }
        if (!down) pending = null
        if (press.claimed) {
            if (!down) report("Siri: Android release consumed=true")
            return true
        }
        val token = press.owner.get()
        if (token == null || event.isCanceled || session() !== token || !enabled() || calling()) {
            press.owner.clear()
            cancelled = press
            return false
        }
        val duration = event.eventTime - press.down
        if (duration < 0 || (!event.isLongPress && duration < ViewConfiguration.getLongPressTimeout())) {
            if (!down) report("Siri: Android short durationMs=$duration consumed=false")
            return false
        }
        press.claimed = dispatch(token, WheelCommand.VoiceHold(press.down, event.eventTime), "Android")
        report("Siri: Android hold durationMs=$duration consumed=${press.claimed}")
        return press.claimed
    }

    private fun dispatch(token: Any, hold: WheelCommand.VoiceHold, source: String): Boolean {
        val now = SystemClock.uptimeMillis()
        val previous = lastHold
        // Compare the physical press intervals, with a receipt-time guard for different clocks.
        if (lastOwner.get() === token && previous != null &&
            ((hold.downTime < previous.eventTime && previous.downTime < hold.eventTime) ||
                now - lastRequestAt < WheelSiriKey.REPEAT_GAP_MILLIS)) {
            report("Siri: source=$source duplicate hold")
            return true
        }
        val queued = request(token)
        if (queued) {
            lastOwner = WeakReference(token)
            lastHold = hold
            lastRequestAt = now
        }
        report("Siri: source=$source hold queued=$queued")
        return queued
    }
}
