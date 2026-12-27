package com.shilapi.xcertplay.io

import java.io.Closeable

/** Shared endian readers, allocation-light hex formatting, and quiet Closeable closing. */
object BinaryEncoding {
    private val HEX_LOWER = "0123456789abcdef".toCharArray()
    private val HEX_UPPER = "0123456789ABCDEF".toCharArray()

    fun readU16Be(source: ByteArray, offset: Int = 0): Int =
        ((source[offset].toInt() and 0xff) shl 8) or
            (source[offset + 1].toInt() and 0xff)

    fun readU32Be(source: ByteArray, offset: Int = 0): Int =
        ((source[offset].toInt() and 0xff) shl 24) or
            ((source[offset + 1].toInt() and 0xff) shl 16) or
            ((source[offset + 2].toInt() and 0xff) shl 8) or
            (source[offset + 3].toInt() and 0xff)

    fun readU32BeLong(source: ByteArray, offset: Int = 0): Long =
        ((source[offset].toLong() and 0xff) shl 24) or
            ((source[offset + 1].toLong() and 0xff) shl 16) or
            ((source[offset + 2].toLong() and 0xff) shl 8) or
            (source[offset + 3].toLong() and 0xff)

    fun readU16Le(source: ByteArray, offset: Int = 0): Int =
        (source[offset].toInt() and 0xff) or
            ((source[offset + 1].toInt() and 0xff) shl 8)

    fun readU32Le(source: ByteArray, offset: Int = 0): Int =
        (source[offset].toInt() and 0xff) or
            ((source[offset + 1].toInt() and 0xff) shl 8) or
            ((source[offset + 2].toInt() and 0xff) shl 16) or
            ((source[offset + 3].toInt() and 0xff) shl 24)

    fun toHex(
        source: ByteArray,
        offset: Int = 0,
        length: Int = source.size - offset,
        uppercase: Boolean = false,
        separator: String = "",
    ): String {
        val count = length.coerceIn(0, (source.size - offset).coerceAtLeast(0))
        if (count == 0) return ""
        val digits = if (uppercase) HEX_UPPER else HEX_LOWER
        val sepLen = separator.length
        val out = CharArray(count * 2 + (count - 1) * sepLen)
        var pos = 0
        for (i in 0 until count) {
            if (i > 0 && sepLen > 0) {
                for (s in 0 until sepLen) out[pos++] = separator[s]
            }
            val value = source[offset + i].toInt() and 0xff
            out[pos++] = digits[value ushr 4]
            out[pos++] = digits[value and 0x0f]
        }
        return String(out)
    }

    fun safeClose(closeable: Closeable?) {
        try {
            closeable?.close()
        } catch (_: Exception) {
        }
    }
}
