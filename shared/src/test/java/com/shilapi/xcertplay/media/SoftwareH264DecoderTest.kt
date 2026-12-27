package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftwareH264DecoderTest {
    @Test fun recognizesStandardAndroidSoftwareDecoderNames() {
        assertTrue(isSoftwareDecoderName("OMX.google.h264.decoder"))
        assertTrue(isSoftwareDecoderName("c2.android.avc.decoder"))
        assertTrue(isSoftwareDecoderName("C2.ANDROID.HEVC.DECODER"))
        assertFalse(isSoftwareDecoderName("OMX.IMG.MSVDX.Decoder.AVC"))
        assertFalse(isSoftwareDecoderName("c2.qti.avc.decoder"))
        assertFalse(isSoftwareDecoderName("c2.mtk.avc.decoder"))
    }

    @Test fun prefersNonAliasSoftwareDecoderAndReturnsNullWhenNoneExist() {
        assertEquals(
            "c2.android.avc.decoder",
            pickSoftwareDecoderName(
                listOf(
                    SoftwareDecoderCandidate("OMX.IMG.MSVDX.Decoder.AVC", softwareOnly = false),
                    SoftwareDecoderCandidate("OMX.google.h264.decoder", softwareOnly = true, alias = true),
                    SoftwareDecoderCandidate("c2.android.avc.decoder", softwareOnly = true, alias = false),
                ),
            ),
        )
        assertEquals(
            "OMX.google.h264.decoder",
            pickSoftwareDecoderName(
                listOf(
                    SoftwareDecoderCandidate("OMX.google.h264.decoder", softwareOnly = true, alias = true),
                ),
            ),
        )
        assertNull(
            pickSoftwareDecoderName(
                listOf(SoftwareDecoderCandidate("OMX.IMG.MSVDX.Decoder.AVC", softwareOnly = false)),
            ),
        )
    }

    @Test fun preferSoftwareTriesSoftwareDecoderFirstWithDefaultFallback() {
        assertEquals(
            listOf(
                DecoderAttempt("OMX.google.h264.decoder", tuned = false),
                DecoderAttempt(codecName = null, tuned = false),
            ),
            videoDecoderAttempts(
                operatingRate = 60,
                softwareDecoder = "OMX.google.h264.decoder",
                lowLatencyDecoder = "c2.qti.avc.decoder.low_latency",
                maximumMtkMode = MtkDecoderMode.LOW_LATENCY,
                preferSoftware = true,
            ),
        )
    }

    @Test fun withoutPreferSoftwareExistingAttemptOrderIsUnchanged() {
        assertEquals(
            listOf(
                DecoderAttempt("c2.qti.avc.decoder.low_latency", tuned = true, operatingRate = 60),
                DecoderAttempt("c2.qti.avc.decoder.low_latency", tuned = true),
                DecoderAttempt(null, tuned = true, operatingRate = 60),
                DecoderAttempt(null, tuned = true),
                DecoderAttempt(null, tuned = false),
                DecoderAttempt("c2.android.avc.decoder", tuned = false),
            ),
            videoDecoderAttempts(
                operatingRate = 60,
                softwareDecoder = "c2.android.avc.decoder",
                lowLatencyDecoder = "c2.qti.avc.decoder.low_latency",
                preferSoftware = false,
            ),
        )
    }
}
