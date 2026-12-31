package com.shilapi.xcertplay.vehicle.adapters.pioneer

import com.shilapi.xcertplay.vehicle.api.MediaCommand
import com.shilapi.xcertplay.vehicle.api.WheelCommand
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** Runs with the packaged SDK (-PdiplayVerifyPal=true); plain source checks omit vendor bytes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25], manifest = Config.NONE)
class PalWheelSdkTest {
    @Test fun decodesActualCabinEventsIncludingTheSdkCompatibilityCallback() {
        val type = try {
            Class.forName("com.tencent.tai.pal.input.CabinKeyEvent")
        } catch (_: ClassNotFoundException) { null }
        assumeNotNull(type)
        val keys = PalWheelKeys(requireNotNull(type))
        val constructor = type.constructors.single { it.parameterCount == 5 }
        fun raw(source: Int, action: Int, key: Int, down: Long, time: Long) =
            constructor.newInstance(source, action, key, down, time)

        assertEquals(setOf(6, 7, 8, 9), keys.keyCodes)
        assertNull(keys.decode(raw(2, 4, 9, 10, 60)))
        for (key in listOf(10, 11)) assertNull(keys.decode(raw(1, 4, key, 10, 60)))
        assertNull(keys.decode(raw(2, 3, 6, 10, 600)))
        assertNull(keys.decode(raw(1, 99, 9, 10, 60)))
        val presses = WheelPressRecognizer(500)
        val commands = mutableListOf<MediaCommand>()
        fun receive(event: Any) {
            val decoded = requireNotNull(keys.decode(event))
            val decision = presses.accept(decoded, active = true)
            val command = decoded.commandFor(decision) ?: return
            commands.add((command as WheelCommand.Track).command)
        }
        fun voice(action: Int, key: Int, down: Long, end: Long): WheelCommand? {
            val event = requireNotNull(keys.decode(raw(1, action, key, down, end)))
            return event.commandFor(presses.accept(event, active = true))
        }
        for (key in keys.keyCodes.intersect(setOf(6, 7))) {
            assertNull(voice(4, key, 100, 150))
            assertNull(voice(1, key, 200, 200))
            assertNull(voice(2, key, 200, 300))
            assertEquals(WheelCommand.VoiceHold(400, 850), voice(3, key, 400, 850))
            assertNull(voice(2, key, 400, 960))
            assertNull(voice(1, key, 1000, 1000))
            assertEquals(WheelCommand.VoiceHold(1000, 1500), voice(2, key, 1000, 1500))
        }
        val listener = Class.forName("com.tencent.tai.pal.client.c\$a")
        val callback = Proxy.newProxyInstance(listener.classLoader, arrayOf(listener)) { _, method, args ->
            assertEquals("b", method.name)
            val raw = args!!.single()
            assertEquals(PalWheelKeys.Action.UP, keys.decode(raw)?.action)
            receive(raw)
            null
        }
        val compat = Class.forName("com.tencent.tai.pal.input.e").declaredMethods.single { it.parameterCount == 6 }

        receive(raw(1, 1, 8, 100, 100))
        assertTrue(commands.isEmpty())
        compat.invoke(null, callback, 1, 4, 8, 100L, 190L)
        receive(raw(1, 2, 8, 100, 190))
        assertEquals(listOf(MediaCommand.PREVIOUS), commands)
        receive(raw(1, 1, 9, 300, 300))
        compat.invoke(null, callback, 1, 3, 9, 300L, 900L)
        receive(raw(1, 2, 9, 300, 1100))
        assertEquals(listOf(MediaCommand.PREVIOUS), commands)
        receive(raw(1, 4, 9, 1200, 1300))
        assertEquals(listOf(MediaCommand.PREVIOUS, MediaCommand.NEXT), commands)
    }
}
