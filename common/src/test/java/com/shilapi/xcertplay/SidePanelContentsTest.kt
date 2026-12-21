package com.shilapi.xcertplay

import android.os.Handler
import android.widget.LinearLayout
import androidx.compose.runtime.MutableState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import com.shilapi.xcertplay.panel.TilePalette
import java.util.concurrent.ExecutorService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Every session builds the hidden side panel view; its tiles are composed only once the panel opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class SidePanelContentsTest {
    private lateinit var activity: CarPlayHostActivity
    private lateinit var panel: LinearLayout

    @Before fun setup() {
        activity = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        panel = call("buildSidePanel") as LinearLayout
        set("sidePanel", panel)
    }

    @After fun cleanup() {
        (get("mainHandler") as Handler).removeCallbacksAndMessages(null)
        (get("teardownExecutor") as ExecutorService).shutdownNow()
        (get("airPlayCommandExecutor") as ExecutorService).shutdownNow()
    }

    @Test fun aHostThatNeverOpensThePanelComposesNoTiles() {
        call("resetSidePanel")
        assertEquals(0, panel.childCount)
        assertNull(get("sidePanelCompose"))
        assertNull(get("sidePanelModel"))
    }

    @Test fun theTilesAreBuiltOnceWhenThePanelFirstOpens() {
        call("ensureSidePanelContents")
        call("ensureSidePanelContents")
        assertEquals(1, panel.childCount)
        assertTrue(panel.getChildAt(0) is ComposeView)
        assertNotNull(get("sidePanelModel"))
    }

    @Test fun aDayNightChangeRepaintsTheComposedTiles() {
        set("appNight", true)
        call("ensureSidePanelContents")
        val night = palette()
        set("appNight", false)
        call("repaintSidePanel")
        val day = palette()
        assertNotEquals(night, day)
        assertEquals(Color(DiPlayPalette.of(false).overlayPrimaryText), day.primary)
    }

    @Suppress("UNCHECKED_CAST")
    private fun palette(): TilePalette = (get("sidePanelTilePalette") as MutableState<TilePalette?>).value!!

    private fun call(name: String): Any? = activity.javaClass.getDeclaredMethod(name)
        .apply { isAccessible = true }.invoke(activity)

    private fun get(name: String): Any? = activity.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(activity)

    private fun set(name: String, value: Any?) {
        activity.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }
}
