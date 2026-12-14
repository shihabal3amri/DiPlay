package com.shilapi.xcertplay.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonjaroCallPolicyTest {
    @Test fun freshKx11WiredSessionUsesFactoryCallRate() {
        assertTrue(MonjaroCallPolicy.callAtCallRate(
            wireless = false,
            monjaroKx11 = true,
            explicitChoice = false,
            savedChoice = false,
        ))
    }

    @Test fun freshKx11WirelessSessionKeepsOpusOffer() {
        assertFalse(MonjaroCallPolicy.callAtCallRate(
            wireless = true,
            monjaroKx11 = true,
            explicitChoice = false,
            savedChoice = true,
        ))
    }

    @Test fun explicitChoiceWins() {
        assertFalse(MonjaroCallPolicy.callAtCallRate(
            wireless = false,
            monjaroKx11 = true,
            explicitChoice = true,
            savedChoice = false,
        ))
        assertTrue(MonjaroCallPolicy.callAtCallRate(
            wireless = true,
            monjaroKx11 = false,
            explicitChoice = true,
            savedChoice = true,
        ))
    }
}
