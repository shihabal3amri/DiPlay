package com.shilapi.xcertplay.panel

import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.BydPanelRepository
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** The composed panel itself: what a driver sees after a refresh tick and after removing every tile. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class SidePanelTilesRefreshTest {
    private lateinit var activity: ComponentActivity
    private lateinit var compose: ComposeView

    @Before fun setup() {
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    }

    @After fun cleanup() {
        synchronized(repositoryField("lock")) {
            (repositoryField("values") as MutableMap<*, *>).clear()
            (repositoryField("valueMillis") as MutableMap<*, *>).clear()
        }
    }

    @Test fun theHeroTileShowsTheNewValueAfterARefreshLikeTheTilesBelowIt() {
        val model = SidePanelModel(listOf(SidePanelWidget("soc", TileSize.WIDE), SidePanelWidget("evRange", TileSize.WIDE)))
        record("soc", 50.0)
        record("evRange", 300.0)
        show(model)
        assertTrue(texts().toString(), "50%" in texts())
        assertTrue(texts().toString(), "300 km" in texts())

        record("soc", 80.0)
        record("evRange", 400.0)
        model.refreshTheme() // the same revision bump the host's refresh tick makes
        idle()

        assertTrue("the hero (first tile) must not keep its first value: ${texts()}", "80%" in texts())
        assertTrue(texts().toString(), "400 km" in texts())
    }

    @Test fun aPanelWithEveryTileRemovedStaysInTheEditorSoTilesCanBeAddedBack() {
        val model = SidePanelModel(listOf(SidePanelWidget("soc", TileSize.WIDE)))
        model.startEditing()
        show(model)
        model.remove("soc")
        model.stopEditing() // "Done" with nothing left on the panel
        idle()

        val done = activity.getString(R.string.panel_done)
        assertTrue("an empty panel has no tile to long-press; the editor's + must stay: ${texts()}", done in texts())
        assertTrue(texts().toString(), "+" in texts())
    }

    private fun show(model: SidePanelModel) {
        compose = ComposeView(activity).apply { setContent { SidePanelPanel(model, palette) } }
        activity.setContentView(compose)
        idle()
    }

    private fun idle() {
        repeat(5) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        }
    }

    private fun texts(): List<String> {
        val root = (compose.getChildAt(0) as RootForTest).semanticsOwner.unmergedRootSemanticsNode
        val found = ArrayList<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.forEach { found += it.text }
            node.children.forEach(::walk)
        }
        walk(root)
        return found
    }

    @Suppress("UNCHECKED_CAST")
    private fun record(id: String, value: Double) {
        synchronized(repositoryField("lock")) {
            (repositoryField("values") as MutableMap<String, Double>)[id] = value
            (repositoryField("valueMillis") as MutableMap<String, Long>)[id] = SystemClock.elapsedRealtime()
        }
    }

    private fun repositoryField(name: String): Any = BydPanelRepository::class.java.getDeclaredField(name)
        .apply { isAccessible = true }.get(null)

    private val palette = TilePalette(
        secondary = Color.Gray, primary = Color.White, accent = Color.Cyan, warn = Color.Red,
        good = Color.Green, tile = Color.DarkGray, tileEdit = Color.Black, tileBorder = Color.LightGray,
    )
}
