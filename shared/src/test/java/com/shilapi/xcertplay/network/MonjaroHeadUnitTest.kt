package com.shilapi.xcertplay.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonjaroHeadUnitTest {
    @Test fun matchesOnlyTheValidatedKx11Variant() {
        assertTrue(MonjaroHeadUnit.matches("kx11_high", "KX11"))
        assertFalse(MonjaroHeadUnit.matches("kx11", "KX11"))
        assertFalse(MonjaroHeadUnit.matches("geely_fx11", "CS11_A4"))
        assertFalse(MonjaroHeadUnit.matches("kx11_high", "Other"))
    }
}
