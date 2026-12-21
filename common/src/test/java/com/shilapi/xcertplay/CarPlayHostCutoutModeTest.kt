package com.shilapi.xcertplay

import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

// #1224: on Android 9 to 14 the CarPlay window stayed out of the notch strip, which showed black even with
// "Fit around notch and rounded corners" on.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayHostCutoutModeTest {
    @Test fun withTheFitOnAFullScreenWindowFillsTheNotchStrip() {
        val activity = activity(fit = true)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
    }

    @Test fun withTheFitOffTheWindowStaysOutOfTheNotch() {
        val activity = activity(fit = false)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
    }

    @Test fun aShownSystemBarTakesTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { set(it, "hideTopBar", false) }
    }

    // Both send CarPlay no safe area, so its dock and buttons would sit under the notch.
    @Test fun squareCornersTakeTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { set(it, "mainDisplayDisableSafeArea", true) }
    }

    @Test fun theIphoneCornerMaskTakesTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { set(it, "blackCornerRadiusDp", CarPlayBlackCornerOverlay.IPHONE_MASK) }
    }

    // Settings → Advanced → Display (experimental) → Turn CarPlay with the screen without reconnecting: its
    // square canvas has no room for the safe area either.
    @Test fun turningWithTheScreenTakesTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { CarPlayRotation.setEnabled(it, true) }
    }

    @Test fun turningWithTheScreenOffLetsTheWindowFillTheNotchStripAgain() {
        val activity = activity(fit = true)
        CarPlayRotation.setEnabled(activity, true)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
        CarPlayRotation.setEnabled(activity, false)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
    }

    // A decoder that rejects the square leaves the session on the plain canvas, which still gets the fitted safe
    // area: on Android 15+ the window is in the notch strip whatever this window asks for.
    @Test fun turningWithTheScreenLeavesTheFittedSafeAreaToThePlainCanvas() {
        val activity = activity(fit = true)
        CarPlayRotation.setEnabled(activity, true)
        assertTrue(fitsScreenShape(activity))
    }

    // Harman full screen returns before the bars are looked at, so it must not keep the mode it found: later
    // changes (square corners, the mask, turning with the screen) would no longer take the window back out.
    @Test fun harmanFullScreenTakesTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { set(it, "harmanFullscreenEnabled", true) }
    }

    private fun assertLeavesTheNotch(change: (CarPlayHostActivity) -> Unit) {
        val activity = activity(fit = true)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
        change(activity)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
    }

    @Test fun turningTheFitOffTakesTheWindowOutOfTheNotchAgain() {
        val activity = activity(fit = true)
        applyFullscreenMode(activity)
        AirPlayPersistence.saveFitScreenShape(activity, false)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
    }

    private fun activity(fit: Boolean): CarPlayHostActivity =
        Robolectric.buildActivity(CarPlayHostActivity::class.java).get().also {
            AirPlayPersistence.saveFitScreenShape(it, fit)
        }

    private fun applyFullscreenMode(activity: CarPlayHostActivity) {
        CarPlayHostActivity::class.java.getDeclaredMethod("applyFullscreenMode").apply { isAccessible = true }
            .invoke(activity)
    }

    private fun fitsScreenShape(activity: CarPlayHostActivity): Boolean =
        CarPlayHostActivity::class.java.getDeclaredMethod("fitsScreenShape").apply { isAccessible = true }
            .invoke(activity) as Boolean

    private fun cutoutMode(activity: CarPlayHostActivity): Int = activity.window.attributes.layoutInDisplayCutoutMode

    private fun set(activity: CarPlayHostActivity, name: String, value: Any) {
        CarPlayHostActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }
}
