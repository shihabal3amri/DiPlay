package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.AirPlayCrypto
import com.shilapi.xcertplay.airplay.AudioCodecKind
import com.shilapi.xcertplay.airplay.AudioFormat
import com.shilapi.xcertplay.airplay.AudioStream
import com.shilapi.xcertplay.airplay.AudioStreamId
import com.shilapi.xcertplay.airplay.ScreenCodec
import com.shilapi.xcertplay.airplay.ScreenStream
import com.shilapi.xcertplay.media.AndroidMediaSink
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * What #1451 and #1177 need from a report, taken from the code that writes it: a call's own audio focus request, and
 * how long music packets take to open and with which cipher. Each line must reach the saved log as written.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class MediaEvidenceReportTest {
    private val key = ByteArray(32) { it.toByte() }
    private val lines = CopyOnWriteArrayList<String>()

    @Test fun aCallsFocusRequestReachesTheSavedLog() {
        val sink = AndroidMediaSink(context = RuntimeEnvironment.getApplication(), audioFocusEnabled = true,
            onAudioDiagnostic = lines::add)
        try {
            sink.onAudioStarted(AudioStreamId(100, "telephony"),
                AudioFormat(AudioCodecKind.LPCM, 16_000, 1, 100, "telephony"), 0)
            assertSaved(waitFor { it.startsWith("Audio: focus requested channel=") })
        } finally { sink.close() }
    }

    @Test fun decryptTimesAndCipherOfMusicReachTheSavedLog() {
        val header = ByteArray(12).also { it[0] = 0x80.toByte() }
        val packet = header + AirPlayCrypto.chachaSeal(key, ByteArray(12), ByteArray(1416), header.copyOfRange(4, 12)) + ByteArray(8)
        val stream = AudioStream(key, 100, lines::add)
        try {
            val (port, _) = stream.listen(object : AudioStream.Listener {})
            DatagramSocket().use { it.send(DatagramPacket(packet, packet.size, InetAddress.getLoopbackAddress(), port)) }
            assertSaved(waitFor { it.contains(" chacha=") })
        } finally { stream.close() }
        assertSaved(waitFor { it.startsWith("Receive: audio ") && it.contains(" decryptAvgUs=") })
    }

    @Test fun theCipherOfThePictureReachesTheSavedLog() {
        val plain = byteArrayOf(0, 0, 0, 2, 0x65, 0x11)
        val header = ByteArray(128).also { it[0] = (plain.size + ScreenCodec.TAG_SIZE).toByte() }
        val stream = ScreenStream(key, InetAddress.getLoopbackAddress(), lines::add)
        try {
            val port = stream.listen(object : ScreenStream.Listener {})
            Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
                socket.getOutputStream().write(header + AirPlayCrypto.chachaSeal(key, AirPlayCrypto.nonce64(0), plain, header))
                assertSaved(waitFor { it.contains(" chacha=") })
            }
        } finally { stream.close() }
    }

    private fun waitFor(wanted: (String) -> Boolean): String {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            lines.firstOrNull(wanted)?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("no such line in $lines")
    }

    private fun assertSaved(line: String) {
        assertTrue("must fit the export cap: $line", line.length < 700)
        val folder = Files.createTempDirectory("diplay-media-evidence").toFile()
        try {
            val file = folder.resolve("diplay.log")
            SessionLogFile(file).use { log ->
                log.reset("header")
                log.append(line)
                assertTrue(log.awaitIdle(10_000))
            }
            assertEquals(listOf("header", line), file.readLines())
        } finally { folder.deleteRecursively() }
    }
}
