package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress
import java.net.SocketException

class HotspotVlanDiagnosticsTest {
    private val ipv4 = HotspotVlanDiagnostics.describe(listOf(InetAddress.getByName("192.0.2.1")))
    private val down = HotspotVlanDiagnostics.State("down")

    @Test fun pickerOffersOnlyVisibleUpInterfaces() {
        assertEquals(listOf("eth0.3", "eth0.11"), HotspotVlanDiagnostics.available { ipv4 })
        assertEquals(listOf("eth0.11"), HotspotVlanDiagnostics.available { if (it == "eth0.3") down else ipv4 })
        assertEquals(emptyList<String>(), HotspotVlanDiagnostics.available { null })
        assertEquals(emptyList<String>(), HotspotVlanDiagnostics.available { HotspotVlanDiagnostics.describe(emptyList()) })
        assertEquals(emptyList<String>(), HotspotVlanDiagnostics.available { throw SecurityException() })
    }

    @Test fun unrelatedInterfacesDoNotAddALine() {
        assertNull(HotspotVlanDiagnostics.report { null })
    }

    @Test fun missingIsDifferentFromDown() {
        assertEquals("Car hotspot VLANs at export: eth0.3=down, eth0.11=not visible",
            HotspotVlanDiagnostics.report { if (it == "eth0.3") down else null })
    }

    @Test fun oneFailedLookupDoesNotDiscardTheOtherOrExposeExceptionText() {
        for (failure in listOf(SocketException("private"), SecurityException("private"))) {
            assertEquals("Car hotspot VLANs at export: eth0.3=unknown, eth0.11=IPv4",
                HotspotVlanDiagnostics.report { if (it == "eth0.3") throw failure else ipv4 })
        }
    }

    @Test fun summarizeFamiliesWithoutAddressesOrDuplicates() {
        assertEquals("IPv4+IPv6-LL+IPv6", describe("198.18.1.1", "192.0.2.1", "fe80::1", "2001:db8::1"))
        assertEquals("IPv6-LL", describe("fe80::2"))
        assertEquals("up without usable address", describe("127.0.0.1", "0.0.0.0", "169.254.3.1", "::1", "ff02::1"))
        assertEquals("up without usable address", describe())
    }

    private fun describe(vararg values: String) =
        HotspotVlanDiagnostics.describe(values.map { InetAddress.getByName(it) }).label
}
