package com.shilapi.xcertplay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Looper
import android.view.Display
import android.view.View
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayInsets
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.airplay.SafeAreaRect
import java.util.concurrent.ExecutorService
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.util.ReflectionHelpers

/**
 * The cluster map on a second display the driver chooses, for head units that are neither BYD nor Geely.
 * No car has run this route yet, so these tests hold what can be shown without one: which displays are
 * offered, that nothing is chosen for the driver, the stream for a panel, and that the route stays off BYD
 * and Geely units and away from ADB.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class GenericClusterDisplayTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val added = mutableListOf<Int>()
    private val map = CarPlayClusterDisplay.Content.MAP

    @Before fun reset() {
        app.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).edit().clear().commit()
        ClusterActivityOutput.stopForSettings()
    }

    @After fun tearDown() {
        ClusterActivityOutput.stopForSettings()
        added.forEach(ShadowDisplayManager::removeDisplay)
        MapMirrors.streamAspect = MapMirrors.PHYSICAL_STREAM_ASPECT
    }

    private fun candidate(id: Int, width: Int = 1920, height: Int = 720, flags: Int = 0, valid: Boolean = true,
        name: String = "HDMI Screen") = GenericClusterDisplay.Candidate(id, name, width, height, flags, valid)

    /** A second display as the app sees it; Robolectric's mdpi qualifier gives exactly these pixels. */
    private fun secondDisplay(width: Int = 1280, height: Int = 480, flags: Int = 0): GenericClusterDisplay.Candidate {
        val id = ShadowDisplayManager.addDisplay("w${width}dp-h${height}dp-mdpi").also(added::add)
        shadowOf(app.getSystemService(DisplayManager::class.java).getDisplay(id)).setFlags(flags)
        return GenericClusterDisplay.candidates(app).single { it.id == id }
    }

    private fun routeOnFor(display: GenericClusterDisplay.Candidate?) {
        AirPlayPersistence.saveGenericClusterEnabled(app, true)
        AirPlayPersistence.saveGenericClusterTarget(app, display)
    }

    @Test fun onlyDisplaysAnAppMayStartAWindowOnAreOffered() {
        val cluster = candidate(2)
        val all = listOf(
            candidate(Display.DEFAULT_DISPLAY, 1920, 1080),
            cluster,
            candidate(3, flags = Display.FLAG_PRIVATE),
            candidate(4, flags = Display.FLAG_PRIVATE or Display.FLAG_PRESENTATION),
            candidate(5, valid = false),
            candidate(6, width = 0, height = 0),
        )
        assertEquals(listOf(cluster), GenericClusterDisplay.eligible(all))
        assertEquals("the driver sees the name, the size and the id", "HDMI Screen, 1920×720 (ID 2)", cluster.label())
    }

    @Test fun nothingIsChosenForTheDriverAndNeverAnotherDisplayInPlaceOfTheirs() {
        val cluster = candidate(2)
        val passenger = candidate(3, width = 2560, height = 720)
        val chosen = GenericClusterDisplay.Target(2, "HDMI Screen", 1920, 720)
        assertNull("the only other display is not taken by itself", GenericClusterDisplay.pick(listOf(cluster), null))
        assertNull("nor is the widest one", GenericClusterDisplay.pick(listOf(cluster, passenger), null))
        assertEquals(cluster, GenericClusterDisplay.pick(listOf(passenger, cluster), chosen))
        assertNull("gone: the passenger screen does not take its place",
            GenericClusterDisplay.pick(listOf(passenger), chosen))
        assertNull("another panel under the same id",
            GenericClusterDisplay.pick(listOf(candidate(2, width = 1280, height = 480)), chosen))
        assertNull("ids are handed out in the order displays appear: another screen of that size got this one",
            GenericClusterDisplay.pick(listOf(candidate(2, name = "Rear Screen"), candidate(3)), chosen))
        assertNull("a display that turned private", GenericClusterDisplay.pick(
            listOf(candidate(2, flags = Display.FLAG_PRIVATE)), chosen))
        assertNull("the centre screen is never a target", GenericClusterDisplay.pick(
            listOf(candidate(Display.DEFAULT_DISPLAY)), GenericClusterDisplay.Target(Display.DEFAULT_DISPLAY, "HDMI Screen", 1920, 720)))
    }

    @Test fun theChoiceIsSavedPerHeadUnitAndCanBeForgotten() {
        val cluster = secondDisplay()
        assertNull(GenericClusterDisplay.picked(app))
        AirPlayPersistence.saveGenericClusterTarget(app, cluster)
        assertEquals(GenericClusterDisplay.Target(cluster.id, cluster.name, 1280, 480), AirPlayPersistence.loadGenericClusterTarget(app))
        assertEquals(cluster, GenericClusterDisplay.picked(app))
        AirPlayPersistence.saveGenericClusterTarget(app, null)
        assertNull(AirPlayPersistence.loadGenericClusterTarget(app))
        assertNull(GenericClusterDisplay.picked(app))
    }

    @Test fun theStreamIsThePanelAndTheSavedSafeAreaIsReadInThe1920x720Frame() {
        // What the editor saves is in 1920x720 on every route; this is the default centre box.
        val box = SafeAreaRect(681, 111, 1239, 537)
        val native = GenericClusterDisplay.streamConfig(1920, 720, map, box)
        assertEquals(1920 to 720, native.widthPixels to native.heightPixels)
        assertEquals(AirPlayInsets(top = 111, bottom = 183, left = 681, right = 681), native.safeArea)
        assertEquals(map.url, native.initialUrl)

        // A smaller 8:3 panel: the box keeps its place in proportion and stays centred. Read as panel
        // pixels it would be clamped and sit far to the right.
        val small = GenericClusterDisplay.streamConfig(1280, 480, map, box)
        assertEquals(1280 to 480, small.widthPixels to small.heightPixels)
        assertEquals(AirPlayInsets(top = 74, bottom = 122, left = 454, right = 454), small.safeArea)

        // A panel that is not 8:3: each axis is scaled by itself.
        val wide = GenericClusterDisplay.streamConfig(1280, 720, map, box)
        assertEquals(1280 to 720, wide.widthPixels to wide.heightPixels)
        assertEquals(AirPlayInsets(top = 111, bottom = 183, left = 454, right = 454), wide.safeArea)

        // Without a box the marker position decides, as on the other full-panel routes.
        assertEquals(CarPlayClusterDisplay.config(1280, 480, scalePercent = 100, content = map,
            markerXPercent = 50, markerYPercent = 45).safeArea,
            GenericClusterDisplay.streamConfig(1280, 480, map, markerXPercent = 50, markerYPercent = 45).safeArea)
    }

    @Test fun aScreenLargerThanAClusterStreamGetsASmallerStreamOfTheSameShape() {
        val large = GenericClusterDisplay.streamConfig(3840, 2160, map)
        assertEquals(1920 to 1080, large.widthPixels to large.heightPixels)
        val wide = GenericClusterDisplay.streamConfig(2880, 1080, map)
        assertEquals(1896 to 712, wide.widthPixels to wide.heightPixels)
    }

    @Test fun theRouteIsOnlyForOtherMakesOnAndroid8OrLater() {
        routeOnFor(null)
        assertTrue(GenericClusterDisplay.available(app))
        assertTrue(GenericClusterDisplay.isEnabled(app))
        assertTrue("it owns the independent cluster window", AdbClusterRouter.enabled(app))

        val sdk = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.N_MR1)
        try {
            assertFalse("setLaunchDisplayId is API 26", GenericClusterDisplay.available(app))
            assertFalse(AdbClusterRouter.enabled(app))
            assertFalse(GenericClusterDisplay.launch(app, "token") { true }.success)
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        }

        ShadowBuild.setDevice("msmnile_gvmq"); ShadowBuild.setProduct("geely_fx11"); ShadowBuild.setModel("CS11_A4")
        try {
            assertFalse("the Geely unit has its measured route", GenericClusterDisplay.isEnabled(app))
            assertFalse(AdbClusterRouter.enabled(app))
        } finally {
            ShadowBuild.setDevice("robolectric"); ShadowBuild.setProduct("robolectric"); ShadowBuild.setModel("robolectric")
        }

        installBydCarSettings(app)
        assertFalse(GenericClusterDisplay.available(app))
        assertFalse("a saved switch, for example from a backup, does nothing on a BYD unit",
            GenericClusterDisplay.isEnabled(app))
        assertFalse(AdbClusterRouter.enabled(app))
    }

    @Test fun theThreeRoutesExcludeEachOtherWhenSavedAndWhenRead() {
        AirPlayPersistence.saveAdbClusterEnabled(app, true)
        AirPlayPersistence.saveGenericClusterEnabled(app, true)
        assertTrue(AirPlayPersistence.loadGenericClusterEnabled(app))
        assertTrue(AirPlayPersistence.loadClusterMapEnabled(app))
        assertFalse(AirPlayPersistence.loadAdbClusterEnabled(app))

        AirPlayPersistence.saveLegacyClusterEnabled(app, true)
        assertFalse(AirPlayPersistence.loadGenericClusterEnabled(app))
        AirPlayPersistence.saveGenericClusterEnabled(app, true)
        assertFalse(AirPlayPersistence.loadLegacyClusterEnabled(app))

        AirPlayPersistence.saveAdbClusterEnabled(app, true)
        assertFalse(AirPlayPersistence.loadGenericClusterEnabled(app))

        // An imported backup writes the keys one by one and can leave two of them on.
        val prefs = app.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE)
        AirPlayPersistence.saveGenericClusterEnabled(app, true)
        prefs.edit().putBoolean("platform21_cluster_enabled", true).commit()
        assertFalse(AirPlayPersistence.loadGenericClusterEnabled(app))
        prefs.edit().putBoolean("platform21_cluster_enabled", false).putBoolean("adb_cluster_activity_enabled", true).commit()
        assertFalse(AirPlayPersistence.loadGenericClusterEnabled(app))

        AirPlayPersistence.saveGenericClusterEnabled(app, true)
        AirPlayPersistence.saveClusterMapEnabled(app, false)
        assertFalse("the dashboard map switch is above all routes", AirPlayPersistence.loadGenericClusterEnabled(app))
    }

    private fun clusterStreamOf(host: CarPlayHostActivity) = CarPlayHostActivity::class.java
        .getDeclaredMethod("clusterDisplayConfig").apply { isAccessible = true }.invoke(host) as AirPlayDisplayConfig

    private fun configuredForTheWindow(host: CarPlayHostActivity) = CarPlayHostActivity::class.java
        .getDeclaredField("adbClusterConfigured").apply { isAccessible = true }.getBoolean(host)

    @Test fun theSessionAsksForTheChosenPanelsStreamAndForNoPanelStreamWithoutOne() {
        val host = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        try {
            routeOnFor(null)
            val without = clusterStreamOf(host)
            assertEquals("the stream a unit without a cluster gets, not BYD's 1920x720",
                1280 to 720, without.widthPixels to without.heightPixels)
            assertFalse(configuredForTheWindow(host))
            assertEquals(MapMirrors.VIRTUAL_STREAM_ASPECT, MapMirrors.streamAspect, 0.00001)

            routeOnFor(secondDisplay(1280, 480))
            AirPlayPersistence.saveClusterSafeAreaRect(app, SafeAreaRect(681, 111, 1239, 537))
            val panel = clusterStreamOf(host)
            assertEquals(1280 to 480, panel.widthPixels to panel.heightPixels)
            assertEquals(AirPlayInsets(top = 74, bottom = 122, left = 454, right = 454), panel.safeArea)
            assertTrue(configuredForTheWindow(host))
            assertEquals(1280.0 / 480.0, MapMirrors.streamAspect, 0.00001)
        } finally {
            for (name in listOf("teardownExecutor", "airPlayCommandExecutor")) {
                (host.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(host) as ExecutorService).shutdownNow()
            }
        }
    }

    private fun smallWindowActive(host: CarPlayHostActivity) = CarPlayHostActivity::class.java
        .getDeclaredMethod("smallWindowActive").apply { isAccessible = true }.invoke(host) as Boolean

    @Test fun aSmallWindowModeFromABydUnitDoesNothingOnThisRoute() {
        // A settings backup from a BYD unit carries the mode; following it (2) reads BYD's menu over ADB.
        AirPlayPersistence.saveClusterSmallWindowMode(app, 1)
        val host = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        try {
            assertEquals(1, GenericClusterDisplay.smallWindowMode(app))
            assertTrue("with the route off the saved mode counts as before", smallWindowActive(host))

            routeOnFor(null)
            assertEquals(0, GenericClusterDisplay.smallWindowMode(app))
            assertFalse(smallWindowActive(host))
            assertEquals("the saved mode itself is kept", 1, AirPlayPersistence.loadClusterSmallWindowMode(app))

            installBydCarSettings(app)
            assertTrue("a BYD unit keeps its mode, whatever switch a backup brought", smallWindowActive(host))
        } finally {
            for (name in listOf("teardownExecutor", "airPlayCommandExecutor")) {
                (host.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(host) as ExecutorService).shutdownNow()
            }
        }
    }

    @Test fun theLaunchStartsANewWindowOnTheChosenDisplay() {
        val cluster = secondDisplay()
        routeOnFor(cluster)
        val token = "01234567-89ab-cdef-0123-456789abcdef"
        var prepared = -1
        val result = AdbClusterRouter.launch(app, token) { display -> prepared = display; true }
        assertTrue(result.report, result.success)
        assertEquals(cluster.id, prepared)
        val started = shadowOf(app).nextStartedActivityForResult
        assertEquals(AdbClusterActivity::class.java.name, started.intent.component?.className)
        assertEquals(token, started.intent.getStringExtra("cluster_launch_token"))
        // The flags of the ADB route's "-f 0x18000000": every launch is a new window that reads its own token.
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
            started.intent.flags and (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP))
        assertEquals(cluster.id, started.options.getInt("android.activity.launchDisplayId", -1))
        assertTrue(AdbClusterRouter.report(app).contains("routeTarget=${cluster.id}"))
    }

    @Test fun withoutAChosenDisplayNothingIsStarted() {
        secondDisplay()
        routeOnFor(null)
        val result = AdbClusterRouter.launch(app, "token") { fail("no display to prepare"); true }
        assertFalse(result.success)
        assertTrue(result.report, result.report.contains("routeTarget=none"))
        assertNull(shadowOf(app).nextStartedActivity)

        // A launch that was replaced while it looked for the display starts nothing either.
        routeOnFor(GenericClusterDisplay.candidates(app).single { it.id != Display.DEFAULT_DISPLAY })
        assertFalse(AdbClusterRouter.launch(app, "token") { false }.success)
        assertNull(shadowOf(app).nextStartedActivity)
    }
}

/** A window that the system did not put on the chosen display closes by itself, and the route stops asking. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE, shadows = [GenericClusterWindowTest.NoAdb::class])
internal class GenericClusterWindowTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var displayId = -1
    // ClusterActivityOutput holds its preview host weakly.
    private var previewHost: Activity? = null

    @Before fun reset() {
        app.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).edit().clear().commit()
        ClusterActivityOutput.stopForSettings()
        NoAdb.asked = false
        displayId = ShadowDisplayManager.addDisplay("w1280dp-h480dp-mdpi")
        shadowOf(app.getSystemService(DisplayManager::class.java).getDisplay(displayId)).setFlags(0)
        AirPlayPersistence.saveGenericClusterEnabled(app, true)
        AirPlayPersistence.saveGenericClusterTarget(app, GenericClusterDisplay.candidates(app).single { it.id == displayId })
    }

    @After fun tearDown() {
        ClusterActivityOutput.stopForSettings()
        ShadowDisplayManager.removeDisplay(displayId)
        previewHost = null
    }

    /** Starts the route from a calibration preview, as the settings screen does, and returns the launch. */
    private fun launched(): Intent {
        val host = Robolectric.buildActivity(Activity::class.java).get().also { previewHost = it }
        ClusterActivityOutput.beginSafeAreaPreview(Any(), SafeAreaRect(300, 100, 1500, 620), host)
        val deadline = System.currentTimeMillis() + 5_000
        var intent: Intent? = null
        while (intent == null && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            intent = shadowOf(app).nextStartedActivity ?: run { Thread.sleep(10); null }
        }
        return intent ?: error("The route did not start its window")
    }

    @Test fun aWindowOnTheCentreScreenClosesWithoutAskingAdbAndTheRouteStopsTrying() {
        val intent = launched()
        val token = intent.getStringExtra("cluster_launch_token")
        assertTrue(ClusterActivityOutput.acceptsToken(token))

        // Robolectric puts every activity on the default display: the system ignored the launch display.
        val window = Robolectric.buildActivity(AdbClusterActivity::class.java, intent).setup()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue("the window closes at once", window.get().isFinishing)
        assertFalse(ClusterActivityOutput.hasConfirmedRoute())
        assertFalse("this route never asks ADB where its window went", NoAdb.asked)
        assertEquals(Display.DEFAULT_DISPLAY, GenericClusterDisplay.misplacedOn)

        val again = AdbClusterRouter.launch(app, "next") { true }
        assertFalse("another try would only cover the centre screen again", again.success)
        assertNull(shadowOf(app).nextStartedActivity)

        ClusterActivityOutput.retry()
        assertEquals("the route's own retry does not", Display.DEFAULT_DISPLAY, GenericClusterDisplay.misplacedOn)
        ClusterActivityOutput.retry(force = true)
        assertNull("the driver's retry button tries again", GenericClusterDisplay.misplacedOn)

        GenericClusterDisplay.windowMisplaced(Display.DEFAULT_DISPLAY)
        ClusterActivityOutput.stopForSettings()
        assertNull("and so does a settings change", GenericClusterDisplay.misplacedOn)
        assertTrue(AdbClusterRouter.launch(app, "after") { true }.success)
    }

    @Test fun theWindowCoversTheCarsPictureOnlyWhileTheIPhoneSendsAMap() {
        val intent = launched()
        val window = Robolectric.buildActivity(AdbClusterActivity::class.java, intent).create().get()
        assertTrue(ClusterActivityOutput.confirm(window, intent.getStringExtra("cluster_launch_token"), displayId))
        val waiting = ReflectionHelpers.getField<View>(window, "waiting")
        val video = ReflectionHelpers.getField<View>(window, "videoTexture")
        val region = video.parent as View
        assertSame(region, waiting.parent)

        assertEquals("no black page over the car's own readouts", 0f, region.alpha, 0f)

        ClusterActivityOutput.setStreamActive(true)
        assertEquals(1f, region.alpha, 0f)
        assertEquals(View.GONE, waiting.visibility)

        ClusterActivityOutput.setStreamActive(false)
        assertEquals("the last frame does not stay there after CarPlay", 0f, region.alpha, 0f)
        assertEquals("the texture keeps its surface for the next stream", View.VISIBLE, video.visibility)
    }

    @Test fun aWindowHandedToTheCentreScreenClosesInsteadOfCoveringCarPlay() {
        val token = launched().getStringExtra("cluster_launch_token")
        val window = Robolectric.buildActivity(AdbClusterActivity::class.java).get()
        assertTrue(ClusterActivityOutput.confirm(window, token, displayId))
        assertTrue(ClusterActivityOutput.hasConfirmedRoute())

        // The chosen display went away and Android moved its windows: this window is on the default display
        // now (where Robolectric has it anyway) and is told about its new configuration.
        window.onConfigurationChanged(window.resources.configuration)

        assertTrue(window.isFinishing)
        assertNull("the display went away; nothing says a launch would land elsewhere", GenericClusterDisplay.misplacedOn)
    }

    @Implements(AdbClusterRouter::class, isInAndroidSdk = false)
    class NoAdb {
        @Implementation fun verify(context: Context, task: Int): Int? {
            asked = true
            return null
        }
        companion object { @Volatile var asked = false }
    }
}
