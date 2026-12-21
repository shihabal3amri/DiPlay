package com.shilapi.xcertplay.hud

import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.hud.EcarxWheelKeyPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EcarxWheelKeyPolicyTest {
    private val ringing = CarPlayCallCard(CarPlayCallCard.Phase.RINGING, "Alex")
    private val active = CarPlayCallCard(CarPlayCallCard.Phase.ACTIVE, "Alex", activeSinceMillis = 1L)
    private val dialing = CarPlayCallCard(CarPlayCallCard.Phase.DIALING, "Alex")

    private fun press(keyCode: Int, call: CarPlayCallCard? = null, session: Boolean = true, carBluetoothAudio: Boolean = false) =
        EcarxWheelKeyPolicy.onMediaKey(keyCode, down = true, repeatCount = 0, session = session, call = call,
            carBluetoothAudio = carBluetoothAudio)

    private fun release(keyCode: Int, call: CarPlayCallCard? = null) =
        EcarxWheelKeyPolicy.onMediaKey(keyCode, down = false, repeatCount = 0, session = true, call = call)

    @Test fun wheelMediaKeysDriveCarPlayOncePerTap() {
        assertEquals(Action.Media(CarPlayMediaButton.NEXT), press(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(Action.Media(CarPlayMediaButton.PREVIOUS), press(KeyEvent.KEYCODE_MEDIA_PREVIOUS))
        assertEquals(Action.Media(CarPlayMediaButton.PLAY_PAUSE), press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        // ECARX sends each tap as down then up; only the down acts.
        assertEquals(Action.Consume, release(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertEquals(Action.Consume, EcarxWheelKeyPolicy.onMediaKey(
            KeyEvent.KEYCODE_MEDIA_NEXT, down = true, repeatCount = 1, session = true, call = null))
    }

    @Test fun keysStayWithTheCarOutsideCarPlay() {
        assertEquals(Action.Pass, press(KeyEvent.KEYCODE_MEDIA_NEXT, session = false))
        assertEquals(Action.Pass, press(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(Action.Pass, EcarxWheelKeyPolicy.onCallKey(EcarxWheelKeyPolicy.ECARX_SHORT_PRESS, session = false, call = ringing))
        assertEquals(Action.Pass, EcarxWheelKeyPolicy.onCallKey(EcarxWheelKeyPolicy.ECARX_SHORT_PRESS, session = true, call = null))
    }

    @Test fun carBluetoothAudioLeavesMusicKeysToTheCarButNotRingingCalls() {
        assertEquals(Action.Pass, press(KeyEvent.KEYCODE_MEDIA_NEXT, carBluetoothAudio = true))
        assertEquals(Action.Answer, press(KeyEvent.KEYCODE_MEDIA_NEXT, call = ringing, carBluetoothAudio = true))
    }

    @Test fun mediaKeysAnswerOrDeclineARingingCallAndNeverEndAConnectedOne() {
        assertEquals(Action.Answer, press(KeyEvent.KEYCODE_MEDIA_NEXT, ringing))
        assertEquals(Action.Answer, press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, ringing))
        assertEquals(Action.End, press(KeyEvent.KEYCODE_MEDIA_PREVIOUS, ringing))
        assertEquals(Action.Consume, release(KeyEvent.KEYCODE_MEDIA_PREVIOUS, ringing))
        for (call in listOf(active, dialing)) {
            assertEquals(Action.Consume, press(KeyEvent.KEYCODE_MEDIA_NEXT, call))
            assertEquals(Action.Consume, press(KeyEvent.KEYCODE_MEDIA_PREVIOUS, call))
            assertEquals(Action.Consume, press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, call))
        }
    }

    @Test fun callKeyAnswersDeclinesAndEnds() {
        val short = EcarxWheelKeyPolicy.ECARX_SHORT_PRESS
        val long = EcarxWheelKeyPolicy.ECARX_LONG_PRESS
        assertEquals(Action.Answer, EcarxWheelKeyPolicy.onCallKey(short, session = true, call = ringing))
        assertEquals(Action.End, EcarxWheelKeyPolicy.onCallKey(long, session = true, call = ringing))
        assertEquals(Action.End, EcarxWheelKeyPolicy.onCallKey(short, session = true, call = active))
        assertEquals(Action.End, EcarxWheelKeyPolicy.onCallKey(long, session = true, call = dialing))
        assertEquals(Action.Pass, EcarxWheelKeyPolicy.onCallKey(7, session = true, call = ringing))
    }

    @Test fun voiceKeyShortPressOpensSiriAndLeavesTheRestToGeely() {
        val short = EcarxWheelKeyPolicy.ECARX_SHORT_PRESS
        val long = EcarxWheelKeyPolicy.ECARX_LONG_PRESS
        assertEquals(Action.Siri, EcarxWheelKeyPolicy.onVoiceKey(short, session = true, call = null))
        assertEquals(Action.Pass, EcarxWheelKeyPolicy.onVoiceKey(long, session = true, call = null))
        assertEquals(Action.Pass, EcarxWheelKeyPolicy.onVoiceKey(short, session = false, call = null))
        assertEquals(Action.Pass, EcarxWheelKeyPolicy.onVoiceKey(short, session = true, call = active))
    }

    @Test fun onlyKeysCarPlayUsedAreKeptFromTheCar() {
        assertEquals(true, Action.Siri.keepsFromCar)
        assertEquals(true, Action.Answer.keepsFromCar)
        assertEquals(true, Action.End.keepsFromCar)
        assertEquals(false, Action.Pass.keepsFromCar)
        assertEquals(false, Action.Consume.keepsFromCar)
        assertEquals(false, Action.Media(CarPlayMediaButton.NEXT).keepsFromCar)
    }

    @Test fun clusterMenuPagesKeepTheWheelKeysFromTheMusic() {
        assertFalse(EcarxWheelKeyPolicy.clusterMenuHasWheel(null))
        assertFalse(EcarxWheelKeyPolicy.clusterMenuHasWheel(0))
        assertTrue(EcarxWheelKeyPolicy.clusterMenuHasWheel(1))
        assertTrue(EcarxWheelKeyPolicy.clusterMenuHasWheel(2))
        assertFalse(EcarxWheelKeyPolicy.clusterMenuHasWheel(5))
        val next = android.view.KeyEvent.KEYCODE_MEDIA_NEXT
        assertEquals(EcarxWheelKeyPolicy.Action.Pass,
            EcarxWheelKeyPolicy.onMediaKey(next, down = true, repeatCount = 0, session = true, call = null, clusterMenuOpen = true))
        assertEquals(EcarxWheelKeyPolicy.Action.Media(com.shilapi.xcertplay.airplay.CarPlayMediaButton.NEXT),
            EcarxWheelKeyPolicy.onMediaKey(next, down = true, repeatCount = 0, session = true, call = null, clusterMenuOpen = false))
        // A ringing call still answers, as in ECARX's own order.
        assertEquals(EcarxWheelKeyPolicy.Action.Answer,
            EcarxWheelKeyPolicy.onMediaKey(next, down = true, repeatCount = 0, session = true,
                call = CarPlayCallCard(CarPlayCallCard.Phase.RINGING, "Alex"), clusterMenuOpen = true))
        assertEquals(android.os.IBinder.FIRST_CALL_TRANSACTION, EcarxWheelKeyPolicy.DIM_GET_TAB_INDEX)
    }
}
