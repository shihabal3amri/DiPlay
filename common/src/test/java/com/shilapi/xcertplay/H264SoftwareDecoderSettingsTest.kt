package com.shilapi.xcertplay

import android.content.Context
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.backup.SettingsBackupCodec
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.settings.DisplaySettingsSection
import com.shilapi.xcertplay.settings.SettingsTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en", manifest = Config.NONE)
class H264SoftwareDecoderSettingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var activity: DiPlayActivity

    @Before
    fun setUp() {
        context.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).edit().clear().commit()
        CarPlayBackgroundSession.clear()
        PendingReconnect.clear()
        activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.setField(activity, "settingsCategory", SettingsCategory.ADVANCED)
    }

    @After
    fun tearDown() {
        activity.finish()
        CarPlayBackgroundSession.clear()
        PendingReconnect.clear()
    }

    @Test
    fun persistenceDefaultsOffAndRoundTrips() {
        assertFalse(AirPlayPersistence.loadH264SoftwareDecoderEnabled(context))
        AirPlayPersistence.saveH264SoftwareDecoderEnabled(context, true)
        assertTrue(AirPlayPersistence.loadH264SoftwareDecoderEnabled(context))
        AirPlayPersistence.saveH264SoftwareDecoderEnabled(context, false)
        assertFalse(AirPlayPersistence.loadH264SoftwareDecoderEnabled(context))
    }

    @Test
    fun settingsBackupExportsAndImportsH264SoftwareDecoder() {
        AirPlayPersistence.saveH264SoftwareDecoderEnabled(context, true)
        val exported = SettingsBackupCodec.export(context, "0.2.23")
        assertTrue(exported.decodeToString().contains("\"h264_software_decoder\": true"))

        AirPlayPersistence.saveH264SoftwareDecoderEnabled(context, false)
        val outcome = SettingsBackupCodec.import(context, exported)
        assertFalse(outcome.invalid)
        assertTrue(AirPlayPersistence.loadH264SoftwareDecoderEnabled(context))
    }

    @Test
    fun advancedSettingsSwitchSavesAndMarksReconnectWithoutDroppingSession() {
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(
            session,
            mock(AndroidMediaSink::class.java),
            800,
            480,
            Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480),
        ) { stops++ }
        CarPlayBackgroundSession.active = true

        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        ReflectionHelpers.callInstanceMethod<Unit>(
            activity,
            "allSettingsSections",
            ReflectionHelpers.ClassParameter.from(LinearLayout::class.java, content),
        )
        val toggle = descendants(content).filterIsInstance<Switch>()
            .single { it.contentDescription == activity.getString(R.string.settings_h264_software_decoder) }

        assertFalse(toggle.isChecked)
        toggle.isChecked = true

        assertTrue(AirPlayPersistence.loadH264SoftwareDecoderEnabled(activity))
        assertTrue(PendingReconnect.isPending(session))
        assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
        assertEquals(0, stops)
    }

    @Test
    fun overlayRowShowsLabelAndNotifiesChanges() {
        var latest: Boolean? = null
        val overlayRow = DisplaySettingsSection.createSoftwareH264Row(
            context = activity,
            checked = false,
            theme = SettingsTheme.OVERLAY,
            onChanged = { latest = it },
        )
        val overlayTexts = descendants(overlayRow.rowView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(overlayTexts.contains(activity.getString(R.string.settings_h264_software_decoder)))
        overlayRow.switch.isChecked = true
        assertEquals(true, latest)

        val cardRow = DisplaySettingsSection.createSoftwareH264Row(
            context = activity,
            checked = true,
            theme = SettingsTheme.card(DiPlayPalette.DARK),
            onChanged = {},
        )
        val cardTexts = descendants(cardRow.rowView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(cardTexts.contains(activity.getString(R.string.settings_h264_software_decoder)))
        assertTrue(cardTexts.contains(activity.getString(R.string.settings_h264_software_decoder_description)))
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
        }
    }
}
