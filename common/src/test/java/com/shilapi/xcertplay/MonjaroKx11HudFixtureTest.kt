package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline fixture for the physical KX11 display map captured on 2 December 2026.
 *
 * This deliberately injects the profile instead of changing approvedProfiles. The car still
 * requires the driver's explicit HUD setting and overlay permission before an overlay can attach.
 */
class MonjaroKx11HudFixtureTest {
    private val identity = MonjaroHudPolicy.Identity(
        sdk = 28,
        fingerprint = "qti/kx11_high/kx11_high:9/20.24.10.23024.51631/811:userdebug/test-keys",
        device = "kx11_high",
        product = "kx11_high",
        model = "KX11",
    )

    private val panel = MonjaroHudPolicy.Panel(id = 2, width = 1920, height = 1080, rotation = 0)

    @Test
    fun capturedWindshieldStripAcceptsAConstrainedPreviewWindow() {
        val profile = MonjaroHudPolicy.Profile(
            identity = identity,
            panel = panel,
            approvedRegion = MonjaroHudPolicy.Rect(0, 720, 728, 186),
            window = MonjaroHudPolicy.Rect(0, 720, 720, 184),
            scale = 1,
        )

        assertTrue(profile.valid())
        assertEquals(720, profile.streamWidth)
        assertEquals(184, profile.streamHeight)
        assertEquals(profile, MonjaroHudPolicy.select(identity, listOf(panel), true, true, listOf(profile)))
    }

    @Test
    fun previewStillRefusesTheHudWithoutOptInOrOverlayPermission() {
        val profile = MonjaroHudPolicy.Profile(
            identity,
            panel,
            MonjaroHudPolicy.Rect(0, 720, 728, 186),
            MonjaroHudPolicy.Rect(0, 720, 720, 184),
            1,
        )

        assertEquals(null, MonjaroHudPolicy.select(identity, listOf(panel), false, true, listOf(profile)))
        assertEquals(null, MonjaroHudPolicy.select(identity, listOf(panel), true, false, listOf(profile)))
    }
}
