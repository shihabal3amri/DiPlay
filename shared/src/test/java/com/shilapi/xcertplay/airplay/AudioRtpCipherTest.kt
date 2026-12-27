package com.shilapi.xcertplay.airplay

import com.shilapi.xcertplay.media.MediaCodecSupport
import java.io.IOException
import org.bouncycastle.crypto.InvalidCipherTextException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AudioRtpCipherTest {
    private fun makePacket(key: ByteArray, counter: Long, payload: ByteArray): Pair<ByteArray, ByteArray> {
        val header = ByteArray(12).also {
            it[0] = 0x80.toByte()
            it[1] = 102
            it[2] = ((counter ushr 8) and 0xff).toByte()
            it[3] = (counter and 0xff).toByte()
            it[7] = (counter and 0xff).toByte()
            it[11] = 0x42
        }
        val nonce = AirPlayCrypto.nonce64(counter)
        val sealed = AirPlayCrypto.chachaSeal(key, nonce, payload, header.copyOfRange(4, 12))
        val wire = header + sealed + nonce.copyOfRange(4, 12)
        return wire to (header + payload)
    }

    @Test fun decryptsAcrossReusedNonceScratchAndSlices() {
        val key = ByteArray(32) { (it * 3 + 1).toByte() }
        val scratch = ByteArray(12) { 0x7f.toByte() }
        for (counter in listOf(0L, 1L, 0x0102030405L)) {
            val payload = ByteArray(256 + counter.toInt() % 19) { (it xor counter.toInt()).toByte() }
            val (wire, expectedRtp) = makePacket(key, counter, payload)
            // Also test reading a shorter wire packet out of a larger reusable scratch array.
            val oversized = wire + ByteArray(64) { 0xaa.toByte() }
            assertArrayEquals(expectedRtp, AudioRtpCipher.openToRtp(key, wire, wire.size, scratch))
            assertArrayEquals(expectedRtp, AudioRtpCipher.openToRtp(key, oversized, wire.size, scratch))
        }
    }

    @Test fun rejectsShortAndTamperedPackets() {
        val key = ByteArray(32) { it.toByte() }
        try {
            AudioRtpCipher.openToRtp(key, ByteArray(AudioRtpCipher.MIN_PACKET_LEN - 1))
            fail("expected IOException for short packet")
        } catch (_: IOException) {
        }
        val (wire, _) = makePacket(key, 9L, byteArrayOf(1, 2, 3, 4, 5))
        wire[16] = (wire[16].toInt() xor 1).toByte()
        try {
            AudioRtpCipher.openToRtp(key, wire)
            fail("expected tampered packet rejection")
        } catch (_: Exception) {
        }
    }

    @Test fun bouncyCastleFallbackReusesCipherSafelyAfterBadTag() {
        val field = AirPlayCrypto::class.java.getDeclaredField("platformState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val threadLocal = field.get(null) as ThreadLocal<Any?>
        val saved = threadLocal.get()
        threadLocal.set(null)
        try {
            val key = ByteArray(32) { (it + 5).toByte() }
            val (goodWire, expectedRtp) = makePacket(key, 42L, ByteArray(100) { it.toByte() })
            assertArrayEquals(expectedRtp, AudioRtpCipher.openToRtp(key, goodWire))

            val badWire = goodWire.copyOf().also { it[20] = (it[20].toInt() xor 1).toByte() }
            try {
                AudioRtpCipher.openToRtp(key, badWire)
                fail("expected InvalidCipherTextException")
            } catch (_: InvalidCipherTextException) {
            }

            // Reusing the per-thread cipher after failure must still open valid packets cleanly.
            assertArrayEquals(expectedRtp, AudioRtpCipher.openToRtp(key, goodWire))
        } finally {
            threadLocal.set(saved)
        }
    }

    @Test fun writeAdtsHeaderMatchesAdtsFrameAndRejectsOversize() {
        val au = ByteArray(123) { (it * 7).toByte() }
        val expected = MediaCodecSupport.adtsFrame(au, 44_100, 2)
        val header = ByteArray(7)
        assertTrue(MediaCodecSupport.writeAdtsHeader(header, au.size, 44_100, 2))
        assertArrayEquals(expected.copyOfRange(0, 7), header)
        assertArrayEquals(expected, header + au)
        assertFalse(MediaCodecSupport.writeAdtsHeader(ByteArray(6), au.size, 44_100, 2))
        assertFalse(MediaCodecSupport.writeAdtsHeader(header, 0x2000, 44_100, 2))
        assertEquals(0, MediaCodecSupport.adtsFrame(ByteArray(0x2000), 44_100, 2).size)
    }
}
