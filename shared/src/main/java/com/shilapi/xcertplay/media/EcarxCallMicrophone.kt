package com.shilapi.xcertplay.media

import android.media.AudioDeviceInfo
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.util.Log

/**
 * The car's CarPlay call microphone on ECARX head units (Geely Monjaro KX11), as a [MicrophoneRecorder].
 *
 * Factory CarPlay records calls through AAudio with ECARX's own input presets ([PRESET_CARPLAY_WIRELESS],
 * [PRESET_CARPLAY_USB]), which run the head unit's call processing on the cabin microphones. Measured parked
 * on a KX11 at 48 kHz mono: the background was about -56 dBFS with preset 19, against about -33 dBFS with
 * VOICE_RECOGNITION and VOICE_COMMUNICATION, whose hiss the other side heard on CarPlay calls. Speech came
 * in about 14 dB over that floor, so a fixed [GAIN] brings it to a normal level. Java's AudioRecord rejects
 * these presets ("Invalid audio source 19"), so the stream is opened natively.
 *
 * The car's processing already cancels the speakers' echo, so DiPlay adds no echo canceller or platform
 * effect on top (see [MicrophoneUplink]).
 */
internal class EcarxCallMicrophone private constructor(private var handle: Long, private val gain: Double) : MicrophoneRecorder {
    @Volatile private var started = false
    /** The level sent, for one log line when the stream closes: is [GAIN] right for the other side? */
    private var squares = 0.0
    private var samples = 0L
    private var peak = 0
    private var clipped = 0L

    override val state: Int get() = if (handle != 0L) AudioRecord.STATE_INITIALIZED else AudioRecord.STATE_UNINITIALIZED
    override val recordingState: Int
        get() = if (started) AudioRecord.RECORDSTATE_RECORDING else AudioRecord.RECORDSTATE_STOPPED
    // AAudio's own session is not exposed before API 28 here; no platform effect is attached to this stream.
    override val audioSessionId: Int get() = 0

    override fun routedDeviceType(): Int = AudioDeviceInfo.TYPE_BUILTIN_MIC

    override fun startRecording() {
        val h = handle
        started = h != 0L && nativeStart(h) == 0
    }

    override fun stop() {
        val h = handle
        if (h != 0L) nativeStop(h)
        started = false
    }

    override fun read(buffer: ByteArray, offset: Int, size: Int): Int {
        val h = handle
        if (h == 0L) return AudioRecord.ERROR_INVALID_OPERATION
        val read = nativeRead(h, buffer, offset, size, READ_TIMEOUT_MILLIS)
        if (read > 0) measure(buffer, offset, read)
        return when {
            read >= 0 -> read
            // A closed or rerouted stream can't come back: the uplink builds a new recorder.
            read == AAUDIO_ERROR_DISCONNECTED -> AudioRecord.ERROR_DEAD_OBJECT
            else -> AudioRecord.ERROR
        }
    }

    override fun timestamp(into: AudioTimestamp): Boolean {
        val h = handle
        if (h == 0L) return false
        val values = LongArray(2)
        if (nativeTimestamp(h, values) != 0) return false
        into.framePosition = values[0]
        into.nanoTime = values[1]
        return true
    }

    override fun release() {
        val h = handle
        handle = 0L
        started = false
        if (h != 0L) nativeClose(h)
        if (h != 0L && samples > 0) {
            val rms = kotlin.math.sqrt(squares / samples)
            Log.i(TAG, "Microphone: car call microphone sent ${samples / 1000}k samples at gain=${gain}x: " +
                "rms ${dbfs(rms)} dBFS, peak ${dbfs(peak.toDouble())} dBFS, clipped $clipped")
        }
    }

    private fun measure(buffer: ByteArray, offset: Int, bytes: Int) {
        var i = offset
        val end = offset + bytes - 1
        while (i < end) {
            val v = (buffer[i].toInt() and 0xff) or (buffer[i + 1].toInt() shl 8)
            val a = kotlin.math.abs(v)
            squares += v.toDouble() * v
            if (a > peak) peak = a
            if (a >= CLIP) clipped++
            i += 2
        }
        samples += bytes / 2
    }

    companion object {
        private const val TAG = "xcertplay-usb"
        /** ECARX's input preset for a CarPlay call over wireless, as factory CarPlay sets it at 48 kHz. */
        const val PRESET_CARPLAY_WIRELESS = 19
        /** The same for CarPlay over USB. */
        const val PRESET_CARPLAY_USB = 20
        /** ECARX's input preset for Siri over wireless CarPlay, as factory CarPlay sets it. */
        const val PRESET_SIRI_WIRELESS = 21
        /** The same for Siri over USB. */
        const val PRESET_SIRI_USB = 22
        /**
         * +12 dB for calls: speech sat about 14 dB over a -56 dBFS floor on the KX11, and with the factory
         * device at the car's own level the other side heard the driver very quietly (Dec 2026).
         */
        internal const val GAIN = 4.0
        private const val CLIP = 32_767
        /**
         * The AAudio input device every factory CarPlay recorder opens (libCarPlayPlatformMedia.so,
         * preparePhone*Recorder and prepareSiriRecorder): the head unit's cabin microphone input.
         */
        const val FACTORY_DEVICE_ID = 1
        private const val READ_TIMEOUT_MILLIS = 1_000
        private const val AAUDIO_ERROR_DISCONNECTED = -899

        /** ECARX's CarPlay presets: phone 13..20 by rate, Siri 21/22, 24 kHz phone 25/26. */
        fun isEcarxPreset(source: Int): Boolean = source in 13..26

        /**
         * Factory CarPlay's wireless call preset for a call rate (setPhoneInputPreset): 8 kHz 13, 16 kHz 15,
         * 24 kHz 25, 32 kHz 17, 48 kHz 19. Null for a rate factory CarPlay has no recorder for.
         */
        fun factoryCallPreset(sampleRate: Int): Int? = when (sampleRate) {
            8_000 -> 13
            16_000 -> 15
            24_000 -> 25
            32_000 -> 17
            48_000 -> 19
            else -> null
        }

        /** Calls get [GAIN] on any device; Siri stays at the car's own level. */
        private fun gainFor(preset: Int): Double = if (preset == PRESET_SIRI_WIRELESS || preset == PRESET_SIRI_USB) 1.0 else GAIN

        private fun dbfs(level: Double): String =
            if (level <= 0.0) "-inf" else "%.1f".format(java.util.Locale.ROOT, 20 * kotlin.math.log10(level / 32_768.0))

        private val loaded by lazy { runCatching { System.loadLibrary("ecarx_call_mic"); true }.getOrDefault(false) }

        /** Opens the stream, or throws when the head unit refuses it, like [AudioRecord.Builder.build]. */
        fun open(preset: Int, sampleRate: Int, channels: Int, deviceId: Int = FACTORY_DEVICE_ID): EcarxCallMicrophone {
            check(loaded) { "ECARX call microphone library unavailable" }
            val result = IntArray(1)
            val gain = gainFor(preset)
            val handle = nativeOpen(deviceId, preset, sampleRate, channels, (gain * 256).toInt(), result)
            if (handle == 0L) {
                throw UnsupportedOperationException("ECARX call microphone preset=$preset refused (result=${result[0]})")
            }
            Log.i(TAG, "Microphone: car call microphone preset=$preset rate=$sampleRate channels=$channels gain=${gain}x")
            return EcarxCallMicrophone(handle, gain)
        }

        @JvmStatic private external fun nativeOpen(deviceId: Int, preset: Int, rate: Int, channels: Int, gainQ8: Int, result: IntArray): Long
        @JvmStatic private external fun nativeStart(handle: Long): Int
        @JvmStatic private external fun nativeStop(handle: Long): Int
        @JvmStatic private external fun nativeRead(handle: Long, buffer: ByteArray, offset: Int, size: Int, timeoutMillis: Int): Int
        @JvmStatic private external fun nativeTimestamp(handle: Long, out: LongArray): Int
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
