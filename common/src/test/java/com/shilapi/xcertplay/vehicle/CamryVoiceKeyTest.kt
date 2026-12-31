package com.shilapi.xcertplay.vehicle

import android.view.KeyEvent
import android.view.ViewConfiguration
import com.shilapi.xcertplay.vehicle.api.WheelCommand.VoiceHold
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25], manifest = Config.NONE)
class CamryVoiceKeyTest {
    private val owner = Any()
    private var session: Any? = owner
    private var enabled = true
    private var calling = false
    private val requests = mutableListOf<Any>()
    private var accepted = true
    private val keys = CamryVoiceKey({ session }, { enabled }, { calling },
        { requests.add(it); accepted }, {})
    private val hold get() = ViewConfiguration.getLongPressTimeout().toLong()

    private fun key(up: Boolean = false, duration: Long = 0, start: Long = 100,
                    flags: Int = 0, code: Int = KeyEvent.KEYCODE_VOICE_ASSIST, assigned: Boolean = false) =
        keys.onAndroid(KeyEvent(start, start + duration,
            if (up) KeyEvent.ACTION_UP else KeyEvent.ACTION_DOWN, code,
            if (!up && duration > 0) 1 else 0, 0, 1, 1, flags), assigned)

    @Test fun passShortAndUnrelatedKeysThroughBothAndroidRoutes() {
        assertNull(key(code = KeyEvent.KEYCODE_MEDIA_NEXT))
        repeat(2) { assertEquals(false, key()) }
        repeat(2) { assertEquals(false, key(up = true, duration = hold - 1)) }
        assertTrue(requests.isEmpty())
    }

    @Test fun androidLongRepeatClaimsReleaseAndMergesPal() {
        assertEquals(false, key())
        assertEquals(true, key(duration = 50, flags = KeyEvent.FLAG_LONG_PRESS))
        assertEquals(true, key(duration = hold))
        keys.onPal(owner, VoiceHold(100, 100 + hold))
        assertEquals(true, key(up = true, duration = hold * 3))
        assertEquals(listOf(owner), requests)
    }

    @Test fun palFirstAlsoConsumesTheAndroidRelease() {
        key()
        keys.onPal(owner, VoiceHold(100, 100 + hold))
        assertEquals(true, key(up = true, duration = hold + 1))
        keys.onPal(owner, VoiceHold(100, 101 + hold))
        assertEquals(listOf(owner), requests)
    }

    @Test fun learnedKeyWithoutRepeatsUsesReleaseDuration() {
        val code = KeyEvent.KEYCODE_ENVELOPE
        assertNull(key(code = code))
        assertEquals(false, key(code = code, assigned = true))
        assertEquals(true, key(up = true, duration = hold, code = code, assigned = true))
        assertEquals(listOf(owner), requests)
    }

    @Test fun cancelledPressOrUnavailableSessionNeverTriggers() {
        key()
        assertEquals(false, key(up = true, duration = hold, flags = KeyEvent.FLAG_CANCELED))
        keys.onPal(owner, VoiceHold(100, 100 + hold))
        session = null
        key(start = 2000)
        session = owner
        assertEquals(false, key(up = true, start = 2000, duration = hold))
        key(start = 4000)
        session = Any()
        assertEquals(false, key(up = true, start = 4000, duration = hold))
        keys.onPal(owner, VoiceHold(4000, 4000 + hold))
        assertTrue(requests.isEmpty())
    }

    @Test fun missingAndroidReleaseDoesNotSuppressTheNextPalPress() {
        key()
        assertEquals(true, key(duration = hold))
        keys.onPal(owner, VoiceHold(100, 100 + hold))
        android.os.SystemClock.sleep(hold)
        keys.onPal(owner, VoiceHold(200 + hold, 200 + hold * 2))
        assertEquals(listOf(owner, owner), requests)
    }

    @Test fun callsAndDisabledModeLeaveNativeActionsAlone() {
        key()
        calling = true
        keys.onPal(owner, VoiceHold(100, 100 + hold))
        assertEquals(false, key(up = true, duration = hold))
        calling = false
        enabled = false
        assertNull(key())
        keys.onPal(owner, VoiceHold(2000, 2000 + hold))
        assertTrue(requests.isEmpty())
    }

    @Test fun rejectedRequestDoesNotConsumeRelease() {
        accepted = false
        key()
        assertEquals(false, key(up = true, duration = hold))
        assertEquals(listOf(owner), requests)
    }
}
