package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.transport.WirelessBluetoothLinkProvider.Phone
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class WirelessBluetoothLinkOpenerTest {
    private val phone = Phone("AA:BB:CC:00:00:01", "iPhone")
    private val other = Phone("AA:BB:CC:00:00:02", "iPhone 2")

    private class FakeLink : WirelessBluetoothLinkProvider.Link {
        val closed = CountDownLatch(1)
        override val input = ByteArrayInputStream(ByteArray(0))
        override val output = ByteArrayOutputStream()
        override fun close() = closed.countDown()
    }

    private fun provider(open: (Phone) -> WirelessBluetoothLinkProvider.Link) = object : WirelessBluetoothLinkProvider {
        override fun localAddress() = "AA:BB:CC:00:00:FF"
        override fun phones() = listOf(phone)
        override fun open(phone: Phone) = open.invoke(phone)
    }

    @Test fun theChosenIphoneOrTheOnlyOneIsUsed() {
        assertEquals(other, WirelessBluetoothLinkOpener.choose(listOf(phone, other), other.address.lowercase()))
        assertEquals(phone, WirelessBluetoothLinkOpener.choose(listOf(phone), null))
        for ((phones, chosen) in listOf(listOf(phone) to other.address, emptyList<Phone>() to null, listOf(phone, other) to null)) {
            assertThrows(IOException::class.java) { WirelessBluetoothLinkOpener.choose(phones, chosen) }
        }
    }

    @Test fun anOpenedLinkIsHandedOverOpen() {
        val link = FakeLink()
        assertSame(link, WirelessBluetoothLinkOpener.open(provider { link }, phone, 5_000) { false })
        assertEquals(1, link.closed.count)
    }

    @Test fun aLinkThatArrivesAfterTheTimeoutIsClosed() {
        val link = FakeLink()
        val release = CountDownLatch(1)
        assertThrows(IOException::class.java) {
            WirelessBluetoothLinkOpener.open(provider { release.await(); link }, phone, 50) { false }
        }
        release.countDown()
        assertTrue(link.closed.await(5, TimeUnit.SECONDS))
    }

    @Test fun aCancelledAttemptReturnsWithoutWaitingAndClosesTheLateLink() {
        val link = FakeLink()
        val release = CountDownLatch(1)
        assertNull(WirelessBluetoothLinkOpener.open(provider { release.await(); link }, phone, 60_000) { true })
        release.countDown()
        assertTrue(link.closed.await(5, TimeUnit.SECONDS))
    }

    @Test fun aLinkThatArrivesTogetherWithTheCancellationIsClosed() {
        val link = FakeLink()
        assertNull(WirelessBluetoothLinkOpener.open(provider { link }, phone, 5_000) { true })
        assertTrue(link.closed.await(5, TimeUnit.SECONDS))
    }

    @Test fun whatTheProviderThrowsIsAFailedAttempt() {
        val refused = IOException("refused")
        assertSame(refused, assertThrows(IOException::class.java) {
            WirelessBluetoothLinkOpener.open(provider { throw refused }, phone, 5_000) { false }
        })
        val error = assertThrows(IOException::class.java) {
            WirelessBluetoothLinkOpener.open(provider { throw IllegalStateException("bug") }, phone, 5_000) { false }
        }
        assertTrue(error.cause is IllegalStateException)
    }
}
