package com.shilapi.xcertplay

import org.junit.Assert.*
import org.junit.Test

class MonjaroHudPolicyTest {
    // Synthetic values only, never an approved production profile.
    private val identity = MonjaroHudPolicy.Identity(28, "synthetic/fingerprint", "test", "test", "test")
    private val panel = MonjaroHudPolicy.Panel(2, 1920, 1080, 0)
    private val p = MonjaroHudPolicy.Profile(identity, panel,
        MonjaroHudPolicy.Rect(0, 760, 200, 104),
        MonjaroHudPolicy.Rect(0, 768, 192, 96), 4)
    private fun select(id: MonjaroHudPolicy.Identity = identity,
                       displays: List<MonjaroHudPolicy.Panel> = listOf(panel),
                       optIn: Boolean = true, permission: Boolean = true,
                       profiles: List<MonjaroHudPolicy.Profile> = listOf(p)) =
        MonjaroHudPolicy.select(id, displays, optIn, permission, profiles)

    @Test fun noProductionProfileIsApprovedYet() {
        assertNull(MonjaroHudPolicy.select(identity, listOf(panel), true, true))
    }
    @Test fun explicitConsentAndPermissionAreRequired() {
        assertNull(select(optIn = false))
        assertNull(select(permission = false))
        assertEquals(p, select())
    }
    @Test fun identityAndExactDisplayMustMatch() {
        assertNull(select(id = identity.copy(fingerprint = "different")))
        assertNull(select(id = identity.copy(sdk = 30)))
        assertNull(select(displays = listOf(panel.copy(id = 0))))
        assertNull(select(displays = listOf(panel.copy(height = 720))))
        assertNull(select(displays = listOf(panel.copy(rotation = 1))))
        assertNull(select(displays = listOf(panel, panel)))
        assertNull(select(profiles = listOf(p, p)))
    }
    @Test fun clusterAndUnapprovedRegionsCannotBeCovered() {
        assertFalse(p.copy(approvedRegion = MonjaroHudPolicy.Rect(0, 0, 1920, 1080)).valid())
        assertFalse(p.copy(window = MonjaroHudPolicy.Rect(0, 712, 192, 96)).valid())
        assertFalse(p.copy(window = MonjaroHudPolicy.Rect(100, 768, 192, 96)).valid())
        assertFalse(p.copy(window = MonjaroHudPolicy.Rect(Int.MAX_VALUE, 768, 192, 96)).valid())
    }
    @Test fun mapStreamUsesBoundedFourTimesResolution() {
        assertTrue(p.valid())
        assertEquals(768, p.streamWidth)
        assertEquals(384, p.streamHeight)
        assertFalse(p.copy(scale = 5).valid())
        assertFalse(p.copy(window = p.window.copy(width = 191)).valid())
    }
}
