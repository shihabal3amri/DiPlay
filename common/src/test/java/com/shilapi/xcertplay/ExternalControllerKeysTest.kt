package com.shilapi.xcertplay

import android.view.KeyCharacterMap
import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.AirPlayKnobState
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.orchestration.CarPlayController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ExternalControllerKeysTest {
    private fun key(code: Int, deviceId: Int) = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, code, 0, 0, deviceId, 0)

    @Test fun onlyAPhysicalDeviceDrivesTheKnobWhenTheSettingIsOn() {
        assertTrue(CarPlayRemoteKeys.fromExternalController(key(KeyEvent.KEYCODE_DPAD_RIGHT, 7), enabled = true))
        assertFalse(CarPlayRemoteKeys.fromExternalController(key(KeyEvent.KEYCODE_DPAD_RIGHT, 7), enabled = false))
    }

    @Test fun theNavigationBarBackKeepsLeavingCarPlay() {
        assertFalse(CarPlayRemoteKeys.fromExternalController(
            key(KeyEvent.KEYCODE_BACK, KeyCharacterMap.VIRTUAL_KEYBOARD), enabled = true))
    }

    @Test fun backDuringProjectionSendsOneCarPlayBackEvenIfDeliveryFails() {
        val host = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        val controller = mock(CarPlayController::class.java)
        ReflectionHelpers.setField(host, "activeAirPlaySession", mock(AirPlaySession::class.java))
        ReflectionHelpers.setField(host, "controller", controller)
        host.handleHostBack()
        verify(controller).sendKnob(AirPlayKnobState(back = true), true)
        assertNull(shadowOf(host).nextStartedActivity)
        assertFalse(host.isFinishing)
    }

    @Test fun backOutsideProjectionStillOpensDiPlay() {
        val host = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        host.handleHostBack()
        assertEquals(DiPlayActivity::class.java.name, shadowOf(host).nextStartedActivity.component?.className)
    }
}
