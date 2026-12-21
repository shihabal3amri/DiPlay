package com.shilapi.xcertplay.media

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Cleans a CarPlay call's microphone on the Geely Monjaro KX11 before it is encoded.
 *
 * A call recorded there (2 Dec 2026, parked, AC on) carried almost all its energy below 300 Hz: AC blower and
 * engine rumble, strongest at 37–135 Hz, which the other side heard as noise. Android's voice sources had the
 * driver's speech about 25 dB above the background, with peaks near full scale.
 *
 * - A second-order high-pass at [CUTOFF_HZ] removes the rumble and leaves the speech band (300–3400 Hz) alone.
 * - A soft limiter above [LIMIT] keeps loud speech from clipping, which sounds harsh after Opus.
 *
 * 16-bit little-endian PCM, interleaved channels, processed in place. One instance per call (it keeps state).
 */
internal class CallUplinkFilter(sampleRate: Int, private val channels: Int) {
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double
    private val x1 = DoubleArray(channels)
    private val x2 = DoubleArray(channels)
    private val y1 = DoubleArray(channels)
    private val y2 = DoubleArray(channels)

    init {
        // RBJ cookbook high-pass, Q = 1/sqrt(2) (Butterworth).
        val w0 = 2 * PI * CUTOFF_HZ / sampleRate
        val alpha = sin(w0) / (2 * (1 / sqrt(2.0)))
        val cosW0 = cos(w0)
        val a0 = 1 + alpha
        b0 = (1 + cosW0) / 2 / a0
        b1 = -(1 + cosW0) / a0
        b2 = (1 + cosW0) / 2 / a0
        a1 = -2 * cosW0 / a0
        a2 = (1 - alpha) / a0
    }

    fun process(pcm: ByteArray, length: Int = pcm.size) {
        var i = 0
        var channel = 0
        while (i + 1 < length) {
            val x = ((pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)).toShort() / 32768.0
            val y = b0 * x + b1 * x1[channel] + b2 * x2[channel] - a1 * y1[channel] - a2 * y2[channel]
            x2[channel] = x1[channel]; x1[channel] = x
            y2[channel] = y1[channel]; y1[channel] = y
            val out = (limit(y) * 32767.0).toInt().coerceIn(-32768, 32767)
            pcm[i] = out.toByte()
            pcm[i + 1] = (out shr 8).toByte()
            i += 2
            channel = (channel + 1) % channels
        }
    }

    companion object {
        const val CUTOFF_HZ = 150.0
        /** Linear level (about -3 dBFS) above which the limiter bends the signal smoothly toward full scale. */
        const val LIMIT = 0.7

        internal fun limit(v: Double): Double {
            val a = abs(v)
            if (a <= LIMIT) return v
            val over = (a - LIMIT) / (1 - LIMIT)
            val bent = LIMIT + (1 - LIMIT) * tanh(over)
            return if (v < 0) -bent else bent
        }
    }
}
