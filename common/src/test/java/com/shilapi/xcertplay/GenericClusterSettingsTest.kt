package com.shilapi.xcertplay

import android.hardware.display.DisplayManager
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.util.ReflectionHelpers

/** The dashboard map card for the second-display route: who sees the switch, and what it shows once on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en", manifest = Config.NONE)
class GenericClusterSettingsTest {
    private lateinit var controller: ActivityController<DiPlayActivity>
    private lateinit var activity: DiPlayActivity
    private lateinit var page: LinearLayout
    private val added = mutableListOf<Int>()

    @Before fun setUp() {
        controller = Robolectric.buildActivity(DiPlayActivity::class.java)
        activity = controller.get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        activity.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        CarPlayBackgroundSession.clear()
        ClusterActivityOutput.stopForSettings()
        controller.setup().visible()
    }

    @After fun tearDown() {
        controller.pause().stop().destroy()
        CarPlayBackgroundSession.clear()
        ClusterActivityOutput.stopForSettings()
        added.forEach(ShadowDisplayManager::removeDisplay)
    }

    private fun secondDisplay(): Int = ShadowDisplayManager.addDisplay("w1280dp-h480dp-mdpi").also { id ->
        added.add(id)
        shadowOf(activity.getSystemService(DisplayManager::class.java).getDisplay(id)).setFlags(0)
    }

    @Test fun aUnitWithOneScreenIsNotOfferedTheSwitch() {
        renderAdvanced()

        assertFalse(hasText(R.string.settings_generic_cluster_mode))
    }

    @Test fun otherMakesWithASecondDisplayAreOfferedTheSwitchAndNothingToChooseWhileItIsOff() {
        secondDisplay()
        renderAdvanced()

        assertTrue(hasText(R.string.settings_generic_cluster_mode))
        assertFalse(texts().any { it.startsWith(activity.getString(R.string.settings_generic_cluster_display)) })
        assertFalse(hasText(R.string.adb_cluster_open))
    }

    @Test fun bydUnitsAreNotOfferedItAndASavedSwitchChangesNothingThere() {
        secondDisplay()
        installBydCarSettings(activity)
        AirPlayPersistence.saveGenericClusterEnabled(activity, true)
        renderAdvanced()

        assertFalse(hasText(R.string.settings_generic_cluster_mode))
        assertFalse(texts().any { it.startsWith(activity.getString(R.string.settings_generic_cluster_display)) })
        assertFalse(hasText(R.string.adb_cluster_open))
        assertTrue("BYD's own routes are still offered", hasText(R.string.adb_cluster_activity_mode))
    }

    @Test fun onceOnTheDriverChoosesTheDisplayAndThereIsARetryButNoAdbButton() {
        val id = secondDisplay()
        AirPlayPersistence.saveGenericClusterEnabled(activity, true)
        renderAdvanced()

        val title = activity.getString(R.string.settings_generic_cluster_display)
        assertEquals("nothing is chosen for the driver",
            "$title · ${activity.getString(R.string.settings_generic_cluster_display_none)}",
            texts().single { it.startsWith(title) })
        assertTrue(hasText(R.string.adb_cluster_open))
        assertFalse("this route never uses ADB", hasText(R.string.adb_cluster_authorize))

        val display = GenericClusterDisplay.candidates(activity).single { it.id == id }
        AirPlayPersistence.saveGenericClusterTarget(activity, display)
        renderAdvanced()
        assertEquals("$title · ${display.label()}", texts().single { it.startsWith(title) })
        assertTrue(display.label(), display.label().endsWith("1280×480 (ID $id)"))
    }

    @Test fun onceOnTheCardShowsNoneOfBydsNavigationWindowTextOrControls() {
        secondDisplay()
        AirPlayPersistence.saveClusterSmallWindowMode(activity, 2)
        AirPlayPersistence.saveGenericClusterEnabled(activity, true)
        renderAdvanced()

        assertTrue(hasText(R.string.settings_generic_cluster_map_description))
        assertFalse("there is no BYD steering-wheel menu here",
            hasText(R.string.shows_the_iphone_s_cluster_map_on_the_instrument_cluster_c))
        assertFalse(hasSmallWindowControls())
        assertTrue("the marker position still applies", hasText(R.string.car_marker_horizontal))
        assertTrue(hasText(R.string.reset_car_marker_to_centre))
    }

    @Test fun theBydRouteKeepsThatTextAndThoseControls() {
        installBydCarSettings(activity)
        AirPlayPersistence.saveAdbClusterEnabled(activity, true)
        AirPlayPersistence.saveClusterSmallWindowMode(activity, 2)
        renderAdvanced()

        assertFalse(hasText(R.string.settings_generic_cluster_map_description))
        assertTrue(hasText(R.string.shows_the_iphone_s_cluster_map_on_the_instrument_cluster_c))
        assertTrue(hasSmallWindowControls())
    }

    private fun hasSmallWindowControls(): Boolean {
        val title = activity.getString(R.string.cluster_small_window_marker)
        return texts().any { it.startsWith(title) } || hasText(R.string.cluster_small_window_marker_description) ||
            hasText(R.string.cluster_small_window_horizontal) || hasText(R.string.cluster_small_window_hint)
    }

    @Test fun whenTheRouteIsOnAndTheDisplaysAreGoneTheCardSaysSo() {
        AirPlayPersistence.saveGenericClusterEnabled(activity, true)
        renderAdvanced()

        assertTrue("the switch stays, so that it can be turned off", hasText(R.string.settings_generic_cluster_mode))
        assertTrue(hasText(R.string.settings_generic_cluster_no_display))
        assertFalse(texts().any { it.startsWith(activity.getString(R.string.settings_generic_cluster_display)) })
    }

    private fun renderAdvanced() {
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.setField(activity, "settingsCategory", SettingsCategory.ADVANCED)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        page = ReflectionHelpers.getField<ScrollView>(activity, "rootScroll").getChildAt(0) as LinearLayout
    }

    private fun texts() = views(page).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun hasText(id: Int) = texts().any { it == activity.getString(id) }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
}
