package com.shilapi.xcertplay.transport

import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Iap2LinkChannelCloseTest {
    @Test fun closeFailureDoesNotCreateASuppressedExceptionCycle() {
        val transport = object : BlockingDuplexByteStream {
            override fun send(data: ByteArray) = Unit
            override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray =
                throw IOException("RFCOMM read failure")
            override fun close() {
                throw IOException("RFCOMM socket close failed")
            }
        }
        val link = Iap2LinkChannel.openWireless(transport)
        runCatching { link.awaitReady(2_000L) }
        val closeFailure = assertThrows(IOException::class.java) { link.close() }
        val path = HashSet<Throwable>()
        fun assertAcyclic(error: Throwable) {
            assertTrue("Cycle detected in failure chain at $error", path.add(error))
            error.cause?.let(::assertAcyclic)
            error.suppressed.forEach(::assertAcyclic)
            path.remove(error)
        }
        assertAcyclic(closeFailure)
    }
}
