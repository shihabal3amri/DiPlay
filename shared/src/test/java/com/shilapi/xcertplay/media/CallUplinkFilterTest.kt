package com.shilapi.xcertplay.media

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class CallUplinkFilterTest {
    private val rate = 48_000

    private fun tone(hz: Double, amplitude: Double, seconds: Double = 0.5): ByteArray {
        val n = (rate * seconds).toInt()
        val out = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = (sin(2 * PI * hz * i / rate) * amplitude * 32767).toInt()
            out[2 * i] = v.toByte()
            out[2 * i + 1] = (v shr 8).toByte()
        }
        return out
    }

    private fun rms(pcm: ByteArray, skip: Int = rate / 10): Double {
        var sum = 0.0
        var count = 0
        var i = skip * 2
        while (i + 1 < pcm.size) {
            val v = ((pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)).toShort().toDouble()
            sum += v * v
            count++
            i += 2
        }
        return sqrt(sum / count)
    }

    @Test fun rumbleIsCutAndSpeechPasses() {
        val rumble = tone(60.0, 0.3)
        val before = rms(rumble)
        CallUplinkFilter(rate, 1).process(rumble)
        // 60 Hz (AC blower range) loses well over 10 dB.
        assertTrue(rms(rumble) < before / 4)

        val speech = tone(1000.0, 0.3)
        val speechBefore = rms(speech)
        CallUplinkFilter(rate, 1).process(speech)
        // 1 kHz (speech band) passes within 1 dB.
        assertTrue(rms(speech) > speechBefore * 0.89)
    }

    @Test fun loudSpeechIsLimitedBelowFullScale() {
        assertTrue(CallUplinkFilter.limit(0.5) == 0.5)
        assertTrue(CallUplinkFilter.limit(0.99) < 0.99 && CallUplinkFilter.limit(0.99) > 0.7)
        assertTrue(CallUplinkFilter.limit(-2.0) > -1.0)
    }
}
