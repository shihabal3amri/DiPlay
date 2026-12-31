package com.shilapi.xcertplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlymeSessionPolicyTest {
    private val home = "com.flyme.auto.launcher"
    private val build = "2.0.0.(e22h)(25120121)(174c170)"

    @Test fun enablesOnlyTheTestedCombination() {
        assertTrue(FlymeSessionPolicy.applies(28, home, build))
    }

    @Test fun skipsOtherAndroidVersions() {
        for (sdk in listOf(25, 27, 29, 33, 37)) assertFalse(FlymeSessionPolicy.applies(sdk, home, build))
    }

    @Test fun skipsOtherOrUnresolvedHomeApps() {
        assertFalse(FlymeSessionPolicy.applies(28, "com.android.launcher3", build))
        assertFalse(FlymeSessionPolicy.applies(28, null, build))
    }

    @Test fun skipsUnknownAndUntestedLauncherBuilds() {
        assertFalse(FlymeSessionPolicy.applies(28, home, null))
        assertFalse(FlymeSessionPolicy.applies(28, home, build + "-other"))
    }
}
