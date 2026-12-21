package com.shilapi.xcertplay.airplay

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #1177: on a T507 opening a video frame usually took 1.5 to 3 ms, small frames included, and the report could not
 * say whether music packets, about 136 a second, take as long, nor which ChaCha20 opened either.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class StreamDecryptReportTest {
    private val key = ByteArray(32) { it.toByte() }
    private val lines = CopyOnWriteArrayList<String>()

    @Test fun musicPacketsAreTimedAndTheirCipherIsNamedOnce() {
        receiveAudio(listOf(packet(1), packet(2), packet(3)))

        assertEquals(listOf("Audio: decryption type=100 chacha=${cipherOfThisThread()}"), cipherLines())
        val receive = lines.single { it.startsWith("Receive: audio type=100 packets=3 ") }
        val (averageUs, maxUs, megabytesPerSecond) =
            checkNotNull(Regex(" decryptAvgUs=([0-9]+) decryptMaxUs=([0-9]+) decryptMBps=([0-9]+)$").find(receive)) { receive }
                .groupValues.drop(1).map(String::toLong)
        assertTrue(receive, averageUs in 1..maxUs)
        // The three sealed payloads over the time they took, which the line gives only as a rounded-down average.
        val sealedBytes = 3L * (1416 + 16)
        assertTrue(receive, megabytesPerSecond in sealedBytes / (3 * (averageUs + 1))..sealedBytes / (3 * averageUs))
    }

    @Test fun packetsThatDoNotOpenAreNeitherTimedNorNamed() {
        val tampered = packet(1).also { it[20] = (it[20].toInt() xor 1).toByte() }
        receiveAudio(listOf(tampered, ByteArray(10)))

        assertEquals(emptyList<String>(), cipherLines())
        val receive = lines.single { it.startsWith("Receive: audio type=100 packets=2 ") }
        assertFalse(receive, receive.contains("decrypt"))
    }

    @Test fun theVideoCipherIsNamedOncePerStream() {
        val frames = CountDownLatch(3)
        val stream = ScreenStream(key, InetAddress.getLoopbackAddress(), lines::add)
        try {
            val port = stream.listen(object : ScreenStream.Listener {
                override fun onFrame(naluBytes: ByteArray) = frames.countDown()
            })
            Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
                repeat(3) { socket.getOutputStream().write(sealedFrame(it.toLong())) }
                socket.getOutputStream().flush()
                assertTrue(frames.await(10, TimeUnit.SECONDS))
            }
        } finally { stream.close() }

        assertEquals(listOf("Video: decryption chacha=${cipherOfThisThread()}"), cipherLines())
    }

    private fun cipherLines() = lines.filter { it.contains("chacha=") }

    /** What opens a packet on this thread; the streams open theirs on their own, with the same providers. */
    private fun cipherOfThisThread(): String {
        val nonce = ByteArray(12)
        AirPlayCrypto.chachaOpen(key, nonce, AirPlayCrypto.chachaSeal(key, nonce, ByteArray(16)))
        return AirPlayCrypto.chachaImplementation
    }

    /** Sends [packets] to a type 100 stream, waits until each was handled and ends the stream. */
    private fun receiveAudio(packets: List<ByteArray>) {
        val handled = CountDownLatch(packets.size)
        val ended = CountDownLatch(1)
        val stream = AudioStream(key, 100) { line ->
            lines += line
            if (line.contains(" ended=true ")) ended.countDown()
        }
        try {
            val (port, _) = stream.listen(object : AudioStream.Listener {
                override fun onPacket(wire: ByteArray, rtp: ByteArray?, sample: Int?, error: Throwable?) = handled.countDown()
            })
            DatagramSocket().use { socket ->
                for (packet in packets) socket.send(DatagramPacket(packet, packet.size, InetAddress.getLoopbackAddress(), port))
            }
            assertTrue("packets left: ${handled.count}", handled.await(10, TimeUnit.SECONDS))
        } finally { stream.close() }
        assertTrue("no closing line: $lines", ended.await(10, TimeUnit.SECONDS))
    }

    /** One wired music packet: RTP header, 1416 sealed bytes with their tag, and the 8-byte nonce. */
    private fun packet(sequence: Int): ByteArray {
        val header = ByteArray(12).also {
            it[0] = 0x80.toByte(); it[1] = 100; it[3] = sequence.toByte(); it[7] = sequence.toByte()
        }
        val nonce = AirPlayCrypto.nonce64(sequence.toLong())
        val sealed = AirPlayCrypto.chachaSeal(key, nonce, ByteArray(1416) { it.toByte() }, header.copyOfRange(4, 12))
        return header + sealed + nonce.copyOfRange(4, 12)
    }

    private fun sealedFrame(counter: Long): ByteArray {
        val plain = byteArrayOf(0, 0, 0, 2, 0x65, 0x11)
        val header = ByteArray(128).also { it[0] = (plain.size + ScreenCodec.TAG_SIZE).toByte() }
        return header + AirPlayCrypto.chachaSeal(key, AirPlayCrypto.nonce64(counter), plain, header)
    }
}
