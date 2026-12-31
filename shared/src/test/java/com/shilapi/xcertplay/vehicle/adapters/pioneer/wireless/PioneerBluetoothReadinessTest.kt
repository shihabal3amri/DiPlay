package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import org.junit.Assert.*
import org.junit.Test

class PioneerBluetoothReadinessTest {
    private val window = PioneerBluetoothReadiness.Stability()
    private fun sample(at: Long, profiles: Int = 3, handle: Int = 1, address: String = "A") =
        window.observe(PioneerBluetoothSnapshot.ConnectedPhone(
            PioneerBluetoothSnapshot.Device(handle, address), profiles), at)

    @Test fun hotspotTimeCountsAndAllFourChecksStillNeedLiveSamples() {
        for (now in 0L until 5_500L step 500L) sample(now)
        for (now in listOf(5_500L, 5_700L, 6_000L, 6_100L))
            assertEquals(PioneerBluetoothReadiness.ProfileKind.BOTH, sample(now))
        assertNull(window.observe(null, 6_200L))
        assertNull(sample(6_250))
    }

    @Test fun appleSerialAndOtherFlagsDoNotHideTwoConnectedProfiles() {
        for (mask in listOf(3, 7, 131)) {
            window.reset()
            assertNull(sample(0, mask))
            assertNull(sample(1_499, mask))
            assertEquals(PioneerBluetoothReadiness.ProfileKind.BOTH, sample(1_500, mask))
        }
    }

    @Test fun stableSingleProfileWaitsOnceForItsPeer() {
        for ((mask, kind) in listOf(129 to PioneerBluetoothReadiness.ProfileKind.HFP_ONLY,
            130 to PioneerBluetoothReadiness.ProfileKind.A2DP_ONLY)) {
            window.reset()
            assertNull(sample(0, mask))
            assertNull(sample(1_500, mask))
            assertNull(sample(2_999, mask))
            assertEquals(kind, sample(3_000, mask))
            assertEquals(kind, sample(3_500, mask))
        }
    }

    @Test fun profileTransitionNeedsAStableWindowAndSerialAloneIsNeverEnough() {
        assertNull(sample(0, 1))
        assertNull(sample(1_000, 3))
        assertNull(sample(1_500, 3))
        assertEquals(PioneerBluetoothReadiness.ProfileKind.BOTH, sample(2_500, 3))
        assertNull(sample(2_600, 128))
        assertNull(sample(2_700, -1))
        assertNull(sample(2_800, 3))
    }

    @Test fun noReuseAcrossPhoneHandleAttemptOrSamplingGap() {
        sample(0)
        assertNotNull(sample(1_500))
        assertNull(sample(1_501, address = "B"))
        assertNotNull(sample(3_001, address = "B"))
        assertNull(sample(3_002, handle = 2, address = "B"))
        assertNotNull(sample(4_502, handle = 2, address = "B"))
        assertNull(sample(6_003, handle = 2, address = "B"))
        assertNotNull(sample(7_503, handle = 2, address = "B"))
        window.reset()
        assertNull(sample(7_504, handle = 2, address = "B"))
    }

    @Test fun onlyTheVendorConnectedStateCanStartTheHandshake() {
        PioneerBluetoothReadiness.requireConnected(3,3)
        for(state in listOf(-1,0,1,2,4)) {
            val failure=assertThrows(WirelessStartupException::class.java) {
                PioneerBluetoothReadiness.requireConnected(state,3)
            }
            assertEquals(WirelessStartupFailure.BLUETOOTH_NOT_CONNECTED,failure.reason)
            assertFalse(failure.reason.retryable)
        }
    }
    @Test fun eitherOemPhoneProfileIsSufficient() {
        for (profiles in listOf(1, 2, 3, 129, 130, 131)) {
            assertTrue(PioneerBluetoothSnapshot.ready(true, profiles))
        }
    }

    @Test fun aclOrSerialAloneCannotTriggerVendorInitialization() {
        for (profiles in listOf(0, 16, 64, 128)) {
            assertFalse(PioneerBluetoothSnapshot.ready(true, profiles))
        }
        for (profiles in listOf(1, 2, 3, 131)) {
            assertFalse(PioneerBluetoothSnapshot.ready(false, profiles))
        }
    }
}
