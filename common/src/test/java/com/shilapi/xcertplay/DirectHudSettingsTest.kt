package com.shilapi.xcertplay

import android.content.Context
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.BydOutputSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.util.ReflectionHelpers

/** #1320: the Tang L's switch for the car's own HUD receiver. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en", manifest = Config.NONE)
class DirectHudSettingsTest {
    private val output = Class.forName("com.shilapi.xcertplay.hud.BydStandaloneHudOutput")
    private val originalCheck = ReflectionHelpers.getStaticField<Any>(output, "supportCheck")
    private val originalFingerprint = Build.FINGERPRINT
    private lateinit var activity: DiPlayActivity

    @Before fun setUp() {
        RuntimeEnvironment.getApplication().getSharedPreferences("diplay_byd_outputs", 0).edit().clear().commit()
        // Tests cannot install a receiver signed with the stock certificate; the firmware lists still decide.
        val check: (Context) -> Boolean = { DiLink51Firmware.hudReceiverSupported() }
        ReflectionHelpers.setStaticField(output, "supportCheck", check)
        activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        ReflectionHelpers.setField(activity, "settingsSectionFilter", setOf(SettingsSection.BYD_NAVIGATION))
    }

    @After fun tearDown() {
        ReflectionHelpers.setStaticField(output, "supportCheck", originalCheck)
        ShadowBuild.setFingerprint(originalFingerprint)
    }

    @Test fun theTangLGetsTheSwitchOffAndTheSongSwitchFollowsIt() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        val direct = switches().single { it.contentDescription == activity.getString(R.string.settings_direct_hud) }
        assertFalse(direct.isChecked)
        assertFalse(titles().contains(activity.getString(R.string.song_on_hud)))

        direct.isChecked = true
        assertTrue(BydOutputSettings.directHud(activity))
        assertTrue(titles().contains(activity.getString(R.string.song_on_hud)))
    }

    @Test fun noOtherCarGetsTheSwitch() {
        for (fingerprint in DiLink51Firmware.FINGERPRINTS - DiLink51Firmware.TANG_L_FINGERPRINT + originalFingerprint) {
            ShadowBuild.setFingerprint(fingerprint)
            assertFalse(fingerprint, titles().contains(activity.getString(R.string.settings_direct_hud)))
            assertEquals(fingerprint, fingerprint == DiLink51Firmware.FINGERPRINT,
                titles().contains(activity.getString(R.string.song_on_hud)))
        }
    }

    private fun titles() = switches().map { it.contentDescription }

    private fun switches(): List<Switch> {
        val content = LinearLayout(activity)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "allSettingsSections",
            ReflectionHelpers.ClassParameter.from(LinearLayout::class.java, content))
        return descendants(content).filterIsInstance<Switch>()
    }

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }
}
