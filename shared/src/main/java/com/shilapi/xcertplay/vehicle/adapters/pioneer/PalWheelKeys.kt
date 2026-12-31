package com.shilapi.xcertplay.vehicle.adapters.pioneer

import com.shilapi.xcertplay.vehicle.api.MediaCommand
import com.shilapi.xcertplay.vehicle.api.WheelCommand

/** Bind the SDK contract once. The vendor keeps CLICK and LONG_PRESS package-private. */
internal class PalWheelKeys(type: Class<*>) {
    private fun Class<*>.constant(name: String) =
        getDeclaredField(name).apply { isAccessible = true }.getInt(null)

    private val wheel = type.constant("SOURCE_STEERING_WHEEL")
    enum class Button { MEDIA_PREVIOUS, MEDIA_NEXT, ASSISTANT, MESSAGING }
    private val buttons = Button.entries.associateBy { type.constant("KEY_CODE_${it.name}") }
    private val actions = Action.values().associateBy { type.constant("ACTION_${it.name}") }
    private val source = type.getMethod("getSource")
    private val key = type.getMethod("getKeyCode")
    private val action = type.getMethod("getAction")
    private val down = type.getMethod("getDownTime")
    private val time = type.getMethod("getEventTime")

    val keyCodes get() = buttons.keys

    enum class Action { DOWN, UP, LONG_PRESS, CLICK }

    data class Event(
        val keyCode: Int,
        val actionCode: Int,
        val button: Button,
        val action: Action,
        val downTime: Long,
        val eventTime: Long,
    ) {
        val durationMs get() = eventTime - downTime

        fun commandFor(decision: WheelPressRecognizer.Decision): WheelCommand? = when (button) {
            Button.MEDIA_PREVIOUS, Button.MEDIA_NEXT -> if (decision == WheelPressRecognizer.Decision.SHORT) {
                WheelCommand.Track(if (button == Button.MEDIA_NEXT) MediaCommand.NEXT else MediaCommand.PREVIOUS)
            } else null
            Button.ASSISTANT, Button.MESSAGING -> if (decision == WheelPressRecognizer.Decision.LONG) {
                WheelCommand.VoiceHold(downTime, eventTime)
            } else null
        }
    }

    fun decode(raw: Any): Event? {
        if (source.invoke(raw) != wheel) return null
        val code = key.invoke(raw) as Int
        val kind = action.invoke(raw) as Int
        return Event(code, kind, buttons[code] ?: return null, actions[kind] ?: return null,
            down.invoke(raw) as Long, time.invoke(raw) as Long)
    }
}

/** Serialized by the adapter. State is bounded by the SDK button set. */
internal class WheelPressRecognizer(private val longPressMs: Long) {
    enum class Decision { PRESSED, SHORT, LONG, DUPLICATE, STALE, INVALID, UNPAIRED, INACTIVE }

    private class Press {
        var downTime = -1L
        var pending = false
    }

    private val presses = mutableMapOf<PalWheelKeys.Button, Press>()

    fun cancel() {
        // Retain the last timestamp to reject a late CLICK for a cancelled press.
        presses.values.forEach { it.pending = false }
    }

    fun accept(event: PalWheelKeys.Event, active: Boolean): Decision {
        if (event.downTime < 0 || event.eventTime < event.downTime) return Decision.INVALID
        val press = presses.getOrPut(event.button) { Press() }
        if (event.downTime < press.downTime) return Decision.STALE
        val same = event.downTime == press.downTime
        if (same && !press.pending) return Decision.DUPLICATE
        if (!same && event.action == PalWheelKeys.Action.UP) return Decision.UNPAIRED

        press.downTime = event.downTime
        press.pending = false
        if (!active) return Decision.INACTIVE
        // PAL can collapse both CLICK and LONG_PRESS to UP on the media-key path.
        if (event.action == PalWheelKeys.Action.LONG_PRESS || event.durationMs >= longPressMs) {
            return Decision.LONG
        }
        if (event.action == PalWheelKeys.Action.DOWN) {
            press.pending = true
            return if (same) Decision.DUPLICATE else Decision.PRESSED
        }
        return Decision.SHORT
    }
}
