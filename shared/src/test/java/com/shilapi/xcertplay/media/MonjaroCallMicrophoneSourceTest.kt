package com.shilapi.xcertplay.media

import android.media.MediaRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonjaroCallMicrophoneSourceTest {
    private val voiceCall = MediaRecorder.AudioSource.VOICE_COMMUNICATION

    /** setPhoneInputPreset in factory CarPlay's libCarPlayPlatformMedia.so, wireless branch. */
    @Test fun factoryPresetFollowsTheCallRate() {
        assertEquals(13, EcarxCallMicrophone.factoryCallPreset(8_000))
        assertEquals(15, EcarxCallMicrophone.factoryCallPreset(16_000))
        assertEquals(25, EcarxCallMicrophone.factoryCallPreset(24_000))
        assertEquals(17, EcarxCallMicrophone.factoryCallPreset(32_000))
        assertEquals(19, EcarxCallMicrophone.factoryCallPreset(48_000))
        assertNull(EcarxCallMicrophone.factoryCallPreset(44_100))
        listOf(13, 15, 17, 19, 21, 25).forEach { assertTrue(EcarxCallMicrophone.isEcarxPreset(it)) }
        assertEquals(1, EcarxCallMicrophone.FACTORY_DEVICE_ID)
    }

    @Test fun kx11CallUsesTheFactoryRecipe() {
        val source = telephonyMicrophoneSource(false, true, false, monjaroHeadUnit = true, sampleRate = 48_000)
        assertEquals(19, source)
        assertEquals(15, telephonyMicrophoneSource(false, true, false, monjaroHeadUnit = true, sampleRate = 16_000))
        assertEquals(voiceCall, telephonyMicrophoneSource(false, true, false, monjaroHeadUnit = true, sampleRate = 44_100))
        assertEquals(19, preferredMicrophoneSource("telephony", null, source, monjaro = true))
    }

    /** setPhoneUsage in factory CarPlay's libCarPlayPlatformMedia.so, wireless branch. */
    @Test fun callPlaybackFollowsTheCallRate() {
        assertEquals(45 to 30, EcarxCarPlayCall.factoryPlayback(8_000))
        assertEquals(47 to 32, EcarxCarPlayCall.factoryPlayback(16_000))
        assertEquals(49 to 34, EcarxCarPlayCall.factoryPlayback(32_000))
        assertEquals(51 to 36, EcarxCarPlayCall.factoryPlayback(48_000))
    }

    @Test fun otherCarsAndSiriStillPreferTheFactoryHint() {
        assertEquals(EcarxCallMicrophone.PRESET_CARPLAY_USB,
            preferredMicrophoneSource("telephony", EcarxCallMicrophone.PRESET_CARPLAY_USB, voiceCall, monjaro = false))
        assertEquals(EcarxCallMicrophone.PRESET_SIRI_WIRELESS,
            preferredMicrophoneSource("speechrecognition", EcarxCallMicrophone.PRESET_SIRI_WIRELESS, voiceCall, monjaro = true))
        assertEquals(voiceCall, preferredMicrophoneSource("telephony", null, voiceCall, monjaro = false))
    }
}
