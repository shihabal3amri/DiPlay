package com.shilapi.xcertplay

import android.content.Intent
import android.content.pm.PackageInfo
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.AdaptiveSettingsUiTest.HotspotSearchProbe
import com.shilapi.xcertplay.adb.LocalAdb
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.BydOutputSettings
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.setup.DiLinkGeneration
import com.shilapi.xcertplay.setup.SetupGuide
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

/** The ADB approval from Settings > Permissions and the pages that follow it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w600dp-h700dp", shadows = [HotspotSearchProbe::class])
class PermissionsPageTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val screens = mutableListOf<DiPlayActivity>()

    @After fun tearDown() {
        screens.forEach { it.finish() }
        HotspotSearchProbe.finish()
        HotspotSearchProbe.result = LocalAdb.Access.READY
        AppAppearanceRuntime.resetForTest()
        for (name in listOf("diplay", "xcertplay_airplay", "diplay_byd_outputs")) {
            context.getSharedPreferences(name, 0).edit().clear().commit()
        }
    }

    // "Check ADB access" is the one tap here that may raise the car's approval dialog. It grants nothing
    // by itself, and the page shows the new state once the car has answered.
    @Test fun permissionsPageApprovesLocalAdbFromItsOwnButton() {
        HotspotSearchProbe.answer = CountDownLatch(0)
        val screen = openPermissionsBeforeAdbApproval()
        val approve = texts(screen).single { it.text == screen.getString(R.string.check_adb_access) }
        assertEquals(View.VISIBLE, approve.visibility)
        val shown = ReflectionHelpers.getField<ScrollView>(screen, "rootScroll")

        approve.performClick()
        awaitPage(screen, R.string.adb_access_ready)
        // A check right after the approval can still be refused, so the page shows the answer itself.
        assertSame(shown, ReflectionHelpers.getField<ScrollView>(screen, "rootScroll"))
        assertEquals(emptyList<CarHotspotSetup.Permission>(), HotspotSearchProbe.requested)
        assertEquals(screen.getString(R.string.adb_access_ready), ShadowToast.getTextOfLatestToast())
        assertFalse(ReflectionHelpers.getField<Boolean>(screen, "adbSwitchChangePending"))
        assertTrue(texts(screen).none {
            it.text == screen.getString(R.string.check_adb_access) && it.visibility == View.VISIBLE
        })
    }

    // The car's dialog can stay open for a minute. A page opened meanwhile is not drawn again under the driver.
    @Test fun adbApprovalThatEndsOnAnotherPageLeavesThatPageAlone() {
        val screen = openPermissionsAndWaitForTheCar()
        // The vehicle data card was left open on Advanced: that is not this page.
        ReflectionHelpers.setField(screen, "bydVehicleAdvancedExpanded", true)
        openCategory(screen, SettingsCategory.DISPLAY)
        val shown = ReflectionHelpers.getField<ScrollView>(screen, "rootScroll")

        answerAdbApproval(screen)
        assertEquals(screen.getString(R.string.adb_access_ready), ShadowToast.getTextOfLatestToast())
        assertSame(shown, ReflectionHelpers.getField<ScrollView>(screen, "rootScroll"))
        assertEquals(SettingsCategory.DISPLAY,
            ReflectionHelpers.getField<SettingsCategory>(screen, "settingsCategory"))
    }

    // Switches drawn during the wait are locked. They unlock in place, on every page that has them.
    @Test fun adbApprovalUnlocksTheDashboardSwitchesDrawnDuringTheWait() {
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = "com.byd.amapservice" })
        BydOutputSettings.setClusterSong(context, true)
        DiLinkGeneration.save(context, DiLinkGeneration.DILINK_3)
        val songs = listOf(R.string.cluster_song, R.string.cluster_song_gate, R.string.cluster_song_on_change)
        try {
            for ((page, titles) in listOf(
                "settings" to songs + R.string.carplay_calls_on_dashboard,
                "setup" to listOf(R.string.carplay_calls_on_dashboard),
            )) {
                val screen = openPermissionsAndWaitForTheCar()
                ReflectionHelpers.setField(screen, "page", page)
                ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.NAVIGATION)
                ReflectionHelpers.setField(screen, "setupStep", SetupGuide.STEP_FEATURES)
                ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
                val switches = titles.map { title ->
                    descendants(screen.window.decorView).filterIsInstance<Switch>()
                        .single { it.contentDescription == screen.getString(title) }
                }
                switches.forEach { assertFalse("$page ${it.contentDescription}", it.isEnabled) }
                val before = switches.map { it.isChecked }

                answerAdbApproval(screen)
                switches.forEach { assertTrue("$page ${it.contentDescription}", it.isEnabled && it.isAttachedToWindow) }
                assertEquals(before, switches.map { it.isChecked })
                screen.finish()
            }
        } finally {
            BydOutputSettings.setClusterSong(context, false)
        }
    }

    // The Connection card names the ADB state too. It follows an approval that ends while it is open.
    @Test fun adbApprovalThatEndsOnConnectionUpdatesItsAdbState() {
        installBydCarSettings(context)
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        val screen = openPermissionsAndWaitForTheCar()
        openCategory(screen, SettingsCategory.CONNECTION)
        awaitPage(screen, R.string.adb_not_approved)

        answerAdbApproval(screen)
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.adb_access_ready) })
        assertTrue(texts(screen).none { it.text == screen.getString(R.string.adb_not_approved) })
    }

    // Drawn again during the wait, for example after a size change, the page still says that the car is asked.
    @Test fun permissionsPageDrawnDuringAnAdbApprovalWaitsForItsAnswer() {
        val screen = openPermissionsAndWaitForTheCar()
        HotspotSearchProbe.workers.clear()
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        HotspotSearchProbe.joinPermissionsChecks()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(HotspotSearchProbe.workers.isEmpty())
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.adb_checking_may_ask) })
        val approve = texts(screen).single { it.text == screen.getString(R.string.check_adb_access) }
        assertEquals(View.GONE, approve.visibility)

        HotspotSearchProbe.granted = LocalAdb.Access.NOT_APPROVED
        answerAdbApproval(screen)
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.adb_not_approved) })
        assertEquals(View.VISIBLE, approve.visibility)
    }

    // One ADB conversation at a time: a tap during a vehicle data check says so instead of doing nothing.
    @Test fun checkAdbAccessAnswersWhileAnotherAdbCheckRuns() {
        val screen = openPermissionsBeforeAdbApproval()
        ReflectionHelpers.setField(screen, "adbCheckInProgress", true)
        texts(screen).single { it.text == screen.getString(R.string.check_adb_access) }.performClick()
        assertEquals(screen.getString(R.string.adb_checking), ShadowToast.getTextOfLatestToast())
        assertFalse(ReflectionHelpers.getField<Boolean>(screen, "adbSwitchChangePending"))
        assertNull(HotspotSearchProbe.requested)
    }

    @Test fun adbApprovalThatEndsAfterDiPlayWasClosedSaysNothing() {
        val screen = openPermissionsAndWaitForTheCar()
        screen.finish()
        answerAdbApproval(screen)
        assertNull(ShadowToast.getLatestToast())
    }

    private fun openCategory(screen: DiPlayActivity, category: SettingsCategory) =
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
            ReflectionHelpers.ClassParameter(SettingsCategory::class.java, category))

    /** Taps "Check ADB access"; the car's dialog stays open until [answerAdbApproval]. */
    private fun openPermissionsAndWaitForTheCar(): DiPlayActivity {
        HotspotSearchProbe.answer = CountDownLatch(1)
        val screen = openPermissionsBeforeAdbApproval()
        texts(screen).single { it.text == screen.getString(R.string.check_adb_access) }.performClick()
        assertTrue(ReflectionHelpers.getField<Boolean>(screen, "adbSwitchChangePending"))
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.adb_checking_may_ask) })
        return screen
    }

    private fun answerAdbApproval(screen: DiPlayActivity) {
        HotspotSearchProbe.answer.countDown()
        awaitMain { !ReflectionHelpers.getField<Boolean>(screen, "adbSwitchChangePending") }
    }

    private fun openPermissionsBeforeAdbApproval(): DiPlayActivity {
        HotspotSearchProbe.requested = null
        HotspotSearchProbe.result = LocalAdb.Access.NOT_APPROVED
        val screen = openSettings()
        descendants(screen.window.decorView)
            .single { it.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_permissions)) }
            .performClick()
        awaitPage(screen, R.string.adb_not_approved)
        return screen
    }

    private fun awaitPage(screen: DiPlayActivity, text: Int) =
        awaitMain { texts(screen).any { it.text == screen.getString(text) } }

    /** Runs what the workers post to the main thread until [done]. */
    private fun awaitMain(done: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            assertTrue("The page never showed the worker's answer", System.nanoTime() < deadline)
            Thread.sleep(5)
        }
    }

    private fun openSettings(): DiPlayActivity = Robolectric.buildActivity(DiPlayActivity::class.java,
        Intent(context, DiPlayActivity::class.java).putExtra("page", "settings")).setup().get().also { screens += it }

    private fun texts(screen: DiPlayActivity) = descendants(screen.window.decorView).filterIsInstance<TextView>()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
