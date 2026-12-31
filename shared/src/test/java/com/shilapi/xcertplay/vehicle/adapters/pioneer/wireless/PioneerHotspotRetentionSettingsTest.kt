package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[25],manifest=Config.NONE)
class PioneerHotspotRetentionSettingsTest {
    private val app get()=RuntimeEnvironment.getApplication()
    @Before fun reset() { app.getSharedPreferences("diplay_car_hotspot",Context.MODE_PRIVATE).edit().clear().commit() }
    @Test fun remoteMainWithoutSavedDurationMigratesToKeepAlways() {
        assertEquals(PioneerHotspotRetention.RETENTION_NEVER, PioneerHotspotRetention.retention(app))
        assertTrue(PioneerHotspotRetention.keepMode(app))
    }
    @Test fun savedRemoteMainDurationWinsAndIntermediateKeepFlagIsIgnored() {
        app.getSharedPreferences("diplay_car_hotspot", Context.MODE_PRIVATE).edit()
            .putBoolean("camry_keep_hotspot_mode", true)
            .putInt("camry_disconnect_retention_seconds", 35)
            .commit()
        assertEquals(35, PioneerHotspotRetention.retention(app))
        assertFalse(PioneerHotspotRetention.keepMode(app))
    }
    @Test fun intermediateKeepFlagWithoutSavedDurationIsIgnored() {
        app.getSharedPreferences("diplay_car_hotspot", Context.MODE_PRIVATE).edit()
            .putBoolean("camry_keep_hotspot_mode", false)
            .commit()
        assertEquals(PioneerHotspotRetention.RETENTION_NEVER, PioneerHotspotRetention.retention(app))
        assertTrue(PioneerHotspotRetention.keepMode(app))
    }
    @Test fun savedRetentionSurvivesAnotherReadAndClampsToRange() {
        PioneerHotspotRetention.setRetention(app,12)
        assertEquals(12,PioneerHotspotRetention.seconds(app))
        PioneerHotspotRetention.setRetention(app,PioneerHotspotRetention.RETENTION_NEVER)
        assertTrue(PioneerHotspotRetention.keepMode(app))
        PioneerHotspotRetention.setRetention(app,61)
        assertEquals(60,PioneerHotspotRetention.seconds(app))
    }
}
