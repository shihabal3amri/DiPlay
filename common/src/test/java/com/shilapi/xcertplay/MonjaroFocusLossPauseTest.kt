package com.shilapi.xcertplay

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonjaroFocusLossPauseTest {
    private val pause = ::pauseIphoneOnFocusLoss

    @Test fun carTakingTheSoundPausesAPlayingIphoneOnTheMonjaro() {
        assertTrue(pause(AudioManager.AUDIOFOCUS_LOSS, true, true))
    }

    @Test fun transientLossesOtherCarsAndPausedPhonesAreLeftAlone() {
        assertFalse(pause(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, true, true))
        assertFalse(pause(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, true, true))
        assertFalse(pause(AudioManager.AUDIOFOCUS_LOSS, false, true))
        assertFalse(pause(AudioManager.AUDIOFOCUS_LOSS, true, false))
    }
}
