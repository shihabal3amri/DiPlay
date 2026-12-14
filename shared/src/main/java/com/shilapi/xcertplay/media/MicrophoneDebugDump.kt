package com.shilapi.xcertplay.media

import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Debug only: saves the microphone frames DiPlay sends to the iPhone during a call, as raw 16-bit PCM, so a
 * call's uplink can be listened to and measured. Off unless the file [MARKER] exists in [directory] (created
 * over adb with run-as); then the first [MAX_SECONDS] of each call go to `mic-call-<time>-<rate>hz-<ch>ch.pcm`
 * there. Nothing is written otherwise.
 */
object MicrophoneDebugDump {
    private const val TAG = "xcertplay-usb"
    const val MARKER = "mic-dump"
    private const val MAX_SECONDS = 90

    /** The app's files directory, set by the host when CarPlay starts. */
    @Volatile var directory: File? = null

    internal class Writer(private val out: OutputStream, private val limitBytes: Long, val file: File) {
        private var written = 0L

        fun write(frame: ByteArray) {
            if (written >= limitBytes) return
            val length = minOf(frame.size.toLong(), limitBytes - written).toInt()
            runCatching { out.write(frame, 0, length) }
            written += length
        }

        fun close() {
            runCatching { out.close() }
            Log.i(TAG, "Microphone: debug dump closed file=${file.name} bytes=$written")
        }
    }

    /** A writer for one call, or null when the dump is off. */
    internal fun open(sampleRate: Int, channels: Int): Writer? {
        val dir = directory ?: return null
        if (!File(dir, MARKER).exists()) return null
        return runCatching {
            val file = File(dir, "mic-call-${System.currentTimeMillis()}-${sampleRate}hz-${channels}ch.pcm")
            Log.i(TAG, "Microphone: debug dump file=${file.name}")
            Writer(BufferedOutputStream(FileOutputStream(file)), MAX_SECONDS.toLong() * sampleRate * channels * 2, file)
        }.onFailure { Log.w(TAG, "Microphone: debug dump unavailable", it) }.getOrNull()
    }
}
