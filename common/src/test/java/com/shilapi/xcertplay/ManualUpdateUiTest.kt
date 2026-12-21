package com.shilapi.xcertplay

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateRelease
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w900dp-h600dp-land")
class ManualUpdateUiTest {
    private val application: Application = RuntimeEnvironment.getApplication()

    @After fun clear() = UpdateAvailability.clearAllForTest(application)

    @Test fun settingsAboutDisplaysInstalledVersionAndCheckAction() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        openAboutCategory(activity)

        val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
        val installedVersion = ReflectionHelpers.callInstanceMethod<String>(activity, "version")
        val installedText = activity.getString(R.string.update_installed_version, installedVersion)
        assertTrue(views.any { it.text == installedText })
        assertTrue(views.any { it.text == activity.getString(R.string.update_check) })

        controller.pause().stop().destroy()
    }

    @Test fun checkForUpdatesBehaviorallySucceedsWhenNewerReleaseFound() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        val expectedRelease = UpdateRelease(
            tagName = "v99.0.0",
            apkName = "DiPlay-99.0.0.apk",
            apkUrl = "https://example.com/DiPlay.apk",
            checksumsUrl = "https://example.com/SHA256SUMS.txt",
            releaseNotes = "New features and performance improvements.",
        )
        activity.latestReleaseSupplier = { expectedRelease }

        openAboutCategory(activity)

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "checkForUpdates")
        waitForUpdateThreads()

        assertEquals("AVAILABLE", ReflectionHelpers.getField<Any>(activity, "updateStage").toString())
        assertEquals(expectedRelease, ReflectionHelpers.getField<UpdateRelease>(activity, "updateRelease"))
        assertEquals(expectedRelease, UpdateAvailability.available(application, "0.1.0"))

        val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
        assertTrue(views.any { it.text == activity.getString(R.string.update_latest_version, "v99.0.0") })
        assertTrue(views.any { it.text == "New features and performance improvements." })
        assertTrue(views.any { it.text == activity.getString(R.string.update_download) })

        controller.pause().stop().destroy()
    }

    @Test fun checkForUpdatesBehaviorallyClearsStaleAvailabilityWhenServerReturnsNull() {
        val staleRelease = UpdateRelease(
            tagName = "v99.0.0",
            apkName = "DiPlay-99.0.0.apk",
            apkUrl = "https://example.com/DiPlay.apk",
            checksumsUrl = "https://example.com/SHA256SUMS.txt",
        )
        UpdateAvailability.save(application, staleRelease)

        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        activity.latestReleaseSupplier = { null }

        openAboutCategory(activity)
        assertTrue(shows(activity, activity.getString(R.string.update_download)))

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "checkForUpdates")
        waitForUpdateThreads()

        val installedVersion = ReflectionHelpers.callInstanceMethod<String>(activity, "version")
        assertEquals("UP_TO_DATE", stage(activity))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "availableUpdate"))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "updateRelease"))
        assertNull(UpdateAvailability.available(application, installedVersion))

        assertTrue(shows(activity, activity.getString(R.string.update_installed_version, installedVersion)))
        assertTrue(shows(activity, activity.getString(R.string.update_up_to_date)))
        assertTrue(shows(activity, activity.getString(R.string.update_check)))
        // The lookup only says that nothing is newer. It names no release, so the row names none.
        assertFalse(shows(activity, activity.getString(R.string.update_latest_version, installedVersion)))
        assertFalse(shows(activity, activity.getString(R.string.update_download)))

        controller.pause().stop().destroy()
    }

    @Test fun checkForUpdatesBehaviorallyHandlesNetworkFailure() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        activity.latestReleaseSupplier = { throw UnknownHostException("api.github.com") }

        openAboutCategory(activity)

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "checkForUpdates")
        waitForUpdateThreads()

        assertEquals("FAILED", ReflectionHelpers.getField<Any>(activity, "updateStage").toString())
        assertEquals(activity.getString(R.string.update_no_internet), ReflectionHelpers.getField<String>(activity, "updateMessage"))

        val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
        assertTrue(views.any { it.text == activity.getString(R.string.update_no_internet) })

        controller.pause().stop().destroy()
    }

    @Test fun downloadUpdateBehaviorallyClearsAvailabilityWhenServerReturnsNullAndDoesNotDownload() {
        val cachedRelease = UpdateRelease(
            tagName = "v99.0.0",
            apkName = "DiPlay-99.0.0.apk",
            apkUrl = "https://example.com/DiPlay.apk",
            checksumsUrl = "https://example.com/SHA256SUMS.txt",
        )
        UpdateAvailability.save(application, cachedRelease)

        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        activity.latestReleaseSupplier = { null }

        openAboutCategory(activity)

        button(activity, R.string.update_download).performClick()
        waitForUpdateThreads()

        val installedVersion = ReflectionHelpers.callInstanceMethod<String>(activity, "version")
        assertEquals("UP_TO_DATE", stage(activity))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "updateRelease"))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "availableUpdate"))
        assertNull(UpdateAvailability.available(application, installedVersion))

        val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
        assertTrue(views.any { it.text == activity.getString(R.string.update_up_to_date) })

        controller.pause().stop().destroy()
    }

    @Test fun aSavedReleaseIsOfferedWithoutChangingStateWhileTheRowIsBuilt() {
        val saved = release(notes = "Fixes wireless CarPlay over the car hotspot.")
        UpdateAvailability.save(application, saved)
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        // The Settings search builds the About page detached; that must not start the update flow.
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.callInstanceMethod<Any>(activity, "buildSettingsSearchIndex")
        openAboutCategory(activity)

        assertEquals("IDLE", stage(activity))
        assertNull(ReflectionHelpers.getField<UpdateRelease>(activity, "updateRelease"))
        assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.0")))
        assertTrue(shows(activity, "Fixes wireless CarPlay over the car hotspot."))
        assertTrue(shows(activity, activity.getString(R.string.update_download)))
        assertTrue(shows(activity, activity.getString(R.string.update_check)))

        controller.pause().stop().destroy()
    }

    @Test fun aReleaseWithoutNotesSaysSo() {
        UpdateAvailability.save(application, release())
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()

        openAboutCategory(activity)

        assertTrue(shows(activity, activity.getString(R.string.update_release_notes)))
        assertTrue(shows(activity, activity.getString(R.string.update_no_release_notes)))

        controller.pause().stop().destroy()
    }

    @Test fun theUpToDateTextFollowsALanguageChange() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        activity.latestReleaseSupplier = { null }
        openAboutCategory(activity)
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()
        val english = activity.getString(R.string.update_up_to_date)
        assertTrue(shows(activity, english))

        // Some head units put another language into a running activity's resources; the next render
        // applies the chosen one again. The state is not a stored sentence, so it survives that.
        AppLocale.save(application, AppLocale.SPANISH)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")

        val spanish = activity.getString(R.string.update_up_to_date)
        assertFalse(english == spanish)
        assertEquals("UP_TO_DATE", stage(activity))
        assertTrue(shows(activity, spanish))
        assertFalse(shows(activity, english))

        controller.pause().stop().destroy()
    }

    @Test fun aReadyDownloadSurvivesACheckThatFailsOrFindsTheSameRelease() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        val downloaded = release()
        makeReady(activity, downloaded)
        openAboutCategory(activity)
        val install = activity.getString(R.string.update_install, "v99.0.0")
        assertTrue(shows(activity, install))

        activity.latestReleaseSupplier = { throw UnknownHostException("api.github.com") }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()

        assertEquals("READY", stage(activity))
        assertTrue(shows(activity, install))
        assertTrue(shows(activity, activity.getString(R.string.update_no_internet)))

        activity.latestReleaseSupplier = { downloaded.copy(releaseNotes = "Same release, read again.") }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()

        assertEquals("READY", stage(activity))
        assertTrue(shows(activity, install))
        assertFalse(shows(activity, activity.getString(R.string.update_no_internet)))

        controller.pause().stop().destroy()
    }

    @Test fun aNewerReleaseReplacesAReadyDownload() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        makeReady(activity, release())
        openAboutCategory(activity)

        activity.latestReleaseSupplier = { release().copy(tagName = "v99.0.1", apkName = "DiPlay-99.0.1.apk") }
        button(activity, R.string.update_check).performClick()
        waitForUpdateThreads()

        assertEquals("AVAILABLE", stage(activity))
        assertTrue(shows(activity, activity.getString(R.string.update_latest_version, "v99.0.1")))
        assertTrue(shows(activity, activity.getString(R.string.update_download)))
        assertFalse(shows(activity, activity.getString(R.string.update_install, "v99.0.0")))

        controller.pause().stop().destroy()
    }

    private fun release(notes: String = "") = UpdateRelease(
        tagName = "v99.0.0",
        apkName = "DiPlay-99.0.0.apk",
        apkUrl = "https://example.com/DiPlay.apk",
        checksumsUrl = "https://example.com/SHA256SUMS.txt",
        releaseNotes = notes,
    )

    private fun stage(activity: DiPlayActivity) = ReflectionHelpers.getField<Any>(activity, "updateStage").toString()

    /** Puts the activity where a finished, verified download leaves it. */
    private fun makeReady(activity: DiPlayActivity, release: UpdateRelease) {
        val stage = DiPlayActivity::class.java.getDeclaredField("updateStage").apply { isAccessible = true }
        stage.set(activity, stage.type.enumConstants!!.single { it.toString() == "READY" })
        ReflectionHelpers.setField(activity, "updateRelease", release)
        ReflectionHelpers.setField(activity, "updateFile", File(activity.cacheDir, "update/test/${release.apkName}"))
    }

    private fun shows(activity: DiPlayActivity, text: String) =
        descendants(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString() == text }

    private fun button(activity: DiPlayActivity, title: Int) =
        descendants(activity.window.decorView).filterIsInstance<Button>().single { it.text == activity.getString(title) }

    private fun openAboutCategory(activity: DiPlayActivity) {
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.setField(activity, "settingsCategory", SettingsCategory.ABOUT)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
    }

    private fun waitForUpdateThreads() {
        Thread.getAllStackTraces().keys
            .filter { it.name.startsWith("diplay-update-") }
            .forEach { runCatching { it.join(3000) } }
        org.robolectric.shadows.ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            yieldAll(descendants(view.getChildAt(index)))
        }
    }
}
