package com.shilapi.xcertplay

import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ExternalControllerKeysTest {
    private fun key(code: Int, deviceId: Int) = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, code, 0, 0, deviceId, 0)

    @Test fun physicalControllerRequiresTheSetting() {
        assertTrue(CarPlayRemoteKeys.fromExternalController(key(KeyEvent.KEYCODE_DPAD_RIGHT, 7), enabled = true))
        assertFalse(CarPlayRemoteKeys.fromExternalController(key(KeyEvent.KEYCODE_DPAD_RIGHT, 7), enabled = false))
    }

    @Test fun consoleKeyboardSharesTheExistingKnobRouteWhenEnabled() {
        fun console(code: Int, action: Int = KeyEvent.ACTION_DOWN) = KeyEvent(
            0L, 0L, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD,
        )
        for (code in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)) {
            assertFalse(CarPlayRemoteKeys.fromExternalController(console(code), false))
            assertTrue(CarPlayRemoteKeys.fromExternalController(console(code), true))
            assertTrue(CarPlayRemoteKeys.fromExternalController(console(code, KeyEvent.ACTION_UP), true))
        }
        for (code in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CALL)) {
            assertFalse(CarPlayRemoteKeys.fromExternalController(console(code), true))
        }
    }

    @Test fun virtualBackGoesThroughAndroidOnce() {
        assertFalse(CarPlayRemoteKeys.fromExternalController(
            key(KeyEvent.KEYCODE_BACK, KeyCharacterMap.VIRTUAL_KEYBOARD), enabled = true))
    }
}
