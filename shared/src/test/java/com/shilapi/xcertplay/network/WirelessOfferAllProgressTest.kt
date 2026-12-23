package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessOfferAllProgressTest {
    private val bothFamilies = setOf(
        HotspotAddressPolicy.FAMILY_IPV4,
        HotspotAddressPolicy.FAMILY_IPV6,
    )

    @Test fun anOptInStillStartsWithSingleFamilies() {
        val progress = WirelessOfferAllProgress()
        assertFalse(progress.shouldOfferBoth(optIn = true, servedFamilies = bothFamilies))
        assertFalse(progress.singleFamilyFailed("IPv4").shouldOfferBoth(true, bothFamilies))
    }

    @Test fun bothFamiliesMustHaveFailedOnTheirOwnBeforeBothAreOffered() {
        val progress = WirelessOfferAllProgress().singleFamilyFailed("IPv4").singleFamilyFailed("IPv6")
        assertTrue(progress.shouldOfferBoth(optIn = true, servedFamilies = bothFamilies))
        assertTrue(progress.shouldOfferBoth(optIn = true, servedFamilies = bothFamilies + "other"))
        assertFalse("the opt-in is still required", progress.shouldOfferBoth(optIn = false, servedFamilies = bothFamilies))
        assertFalse("only families with a listener can be offered", progress.shouldOfferBoth(true, setOf("IPv4")))
    }

    @Test fun aBothAddressAttemptConsumesTheEscalation() {
        val before = WirelessOfferAllProgress().singleFamilyFailed("IPv4").singleFamilyFailed("IPv6")
        val after = before.bothAddressesAttempted()
        assertFalse(after.shouldOfferBoth(true, bothFamilies))
        assertEquals(WirelessOfferAllProgress.EMPTY, after)
        assertFalse("the next attempt must be single-family again", after.singleFamilyFailed("IPv4")
            .shouldOfferBoth(true, bothFamilies))
    }

    @Test fun successResetsTheEscalation() {
        assertEquals(
            WirelessOfferAllProgress.EMPTY,
            WirelessOfferAllProgress().singleFamilyFailed("IPv4").sessionEstablished(),
        )
    }

    @Test fun failedFamilyIsRememberedAcrossAttempts() {
        val decoded = WirelessOfferAllProgress.decode("IPv6,IPv4,IPv4,not-a-family")
        assertEquals(setOf("IPv4", "IPv6"), decoded.failedFamilies)
        assertEquals("IPv4,IPv6", decoded.encode())
        assertEquals(WirelessOfferAllProgress.EMPTY, WirelessOfferAllProgress.decode(null))
        assertEquals(WirelessOfferAllProgress.EMPTY, WirelessOfferAllProgress.decode(""))
    }
}
