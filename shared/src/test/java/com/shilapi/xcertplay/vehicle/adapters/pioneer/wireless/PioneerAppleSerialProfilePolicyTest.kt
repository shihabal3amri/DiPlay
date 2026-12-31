package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PioneerAppleSerialProfilePolicyTest {
    @Test fun detectsOnlyTheAppleSerialBit() {
        assertTrue(PioneerAppleSerialProfilePolicy.hasAppleSerial(0x80))
        assertTrue(PioneerAppleSerialProfilePolicy.hasAppleSerial(0x83))
        assertFalse(PioneerAppleSerialProfilePolicy.hasAppleSerial(0x03))
        assertFalse(PioneerAppleSerialProfilePolicy.hasAppleSerial(0x00))
    }

    @Test fun clearsAppleSerialAndPreservesLowerProfileBits() {
        assertEquals(0x03, PioneerAppleSerialProfilePolicy.withoutAppleSerial(0x83))
        assertEquals(0x02, PioneerAppleSerialProfilePolicy.withoutAppleSerial(0x82))
        assertEquals(0x01, PioneerAppleSerialProfilePolicy.withoutAppleSerial(0x81))
        assertEquals(0x00, PioneerAppleSerialProfilePolicy.withoutAppleSerial(0x80))
    }

    @Test fun leavesAlreadyCleanProfilesUnchanged() {
        assertEquals(0x03, PioneerAppleSerialProfilePolicy.withoutAppleSerial(0x03))
        assertEquals(0x02, PioneerAppleSerialProfilePolicy.withoutAppleSerial(0x02))
        assertEquals(0x00, PioneerAppleSerialProfilePolicy.withoutAppleSerial(0x00))
    }
}
