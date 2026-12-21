package com.shilapi.xcertplay

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.Log
import android.view.Display
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlaySafeArea
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.airplay.SafeAreaRect

/**
 * Cluster route for head units that are neither BYD nor Geely and expose the instrument display to apps as
 * an ordinary second screen. It was written for the Changan Qiyuan Q07 and has not been confirmed on a car.
 *
 * The driver turns the route on and chooses the display from a list in Settings. DiPlay then starts its
 * cluster window ([AdbClusterActivity]) on that display with `ActivityOptions.setLaunchDisplayId`: no ADB
 * and no vendor service. The stream, turn card, speedometer, music overlay and safe-area editor are the
 * existing cluster pipeline ([ClusterActivityOutput] / [AdbClusterRouter]).
 *
 * Nothing is chosen for the driver. A wide aspect ratio or being the only other display does not identify
 * a cluster ([DiLink4ClusterDisplay] warns about the same), and a wrong pick would cover a passenger screen.
 * BYD and Geely units keep their measured routes and never take this one, whatever is saved.
 */
internal object GenericClusterDisplay {
    private const val TAG = "DiPlay-Cluster"

    /** What the choice looks at, as plain values so that it can be tested without a display. */
    data class Candidate(val id: Int, val name: String, val width: Int, val height: Int, val flags: Int,
        val valid: Boolean = true) {
        /** The line the driver chooses from in Settings. */
        fun label(): String = "$name, $width×$height (ID $id)"
    }

    /** The driver's choice: one display, with the name and size it had in the list. */
    data class Target(val id: Int, val name: String, val width: Int, val height: Int)

    /**
     * Whether this head unit may use the route at all. `setLaunchDisplayId` needs Android 8, and BYD and
     * Geely units have their own measured routes, which this one must not replace.
     */
    fun available(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        !GeelyClusterDisplay.supported() && !AdbClusterRouter.bydHeadUnit(context)

    /** A saved switch (for example from an imported backup) does nothing on a unit the route is not for. */
    fun isEnabled(context: Context): Boolean =
        AirPlayPersistence.loadGenericClusterEnabled(context) && available(context)

    /**
     * The mode of BYD's small navigation window ([AirPlayPersistence.loadClusterSmallWindowMode]). Another make's
     * second display has no such window, and following it reads BYD's cluster menu over ADB, so on this route a
     * mode saved before or imported from a BYD unit counts as off.
     */
    fun smallWindowMode(context: Context): Int =
        if (isEnabled(context)) 0 else AirPlayPersistence.loadClusterSmallWindowMode(context)

    /**
     * Displays an ordinary app may start a window on: not the centre screen, not another app's private
     * (virtual) display, and still attached.
     */
    fun eligible(all: List<Candidate>): List<Candidate> = all.filter {
        it.id != Display.DEFAULT_DISPLAY && it.valid && it.width > 0 && it.height > 0 &&
            (it.flags and Display.FLAG_PRIVATE) == 0
    }

    /**
     * The chosen display, only while it is there as it was chosen; never another one in its place. Android
     * hands out display ids in the order displays appear, so an id alone can name another screen after a restart.
     */
    fun pick(all: List<Candidate>, target: Target?): Candidate? = target?.let { chosen ->
        eligible(all).firstOrNull { Target(it.id, it.name, it.width, it.height) == chosen }
    }

    fun candidates(context: Context): List<Candidate> =
        context.getSystemService(DisplayManager::class.java)?.displays.orEmpty().map { display ->
            val size = ClusterMapPresentation.sizeOf(display)
            Candidate(display.displayId, display.name.orEmpty(), size.x, size.y, display.flags, display.isValid)
        }

    fun picked(context: Context): Candidate? =
        pick(candidates(context), AirPlayPersistence.loadGenericClusterTarget(context))

    // Two decoders run at once, and a second screen can be far larger than a cluster stream needs.
    private const val MAX_STREAM_WIDTH = 1920
    private const val MAX_STREAM_HEIGHT = 1080

    /**
     * Stream 111 in the shape of a [width] x [height] panel. Like the other full-panel routes it is the
     * panel's own size (the map size presets are hidden for them), made smaller only for a screen that is
     * larger than a cluster stream. The safe-area editor and the rectangle it saves use the 1920x720
     * reference frame on every route, so the rectangle is scaled from there, not read as panel pixels.
     */
    fun streamConfig(
        width: Int,
        height: Int,
        content: CarPlayClusterDisplay.Content,
        safeAreaRect: SafeAreaRect? = null,
        markerXPercent: Int? = null,
        markerYPercent: Int? = null,
    ): AirPlayDisplayConfig {
        require(width > 0 && height > 0) { "Panel dimensions must be positive" }
        val scale = minOf(100, MAX_STREAM_WIDTH * 100 / width, MAX_STREAM_HEIGHT * 100 / height)
        val config = CarPlayClusterDisplay.config(
            width, height, scalePercent = scale, content = content,
            markerXPercent = markerXPercent, markerYPercent = markerYPercent,
        )
        return if (safeAreaRect == null) config else config.copy(safeArea = AirPlaySafeArea.toInsets(safeAreaRect,
            DiLink4ClusterDisplay.STREAM_WIDTH, DiLink4ClusterDisplay.STREAM_HEIGHT, config.widthPixels, config.heightPixels))
    }

    /** The stream for the chosen display with the driver's cluster settings; null while it is not there. */
    fun streamConfig(context: Context): AirPlayDisplayConfig? = picked(context)?.let { display ->
        streamConfig(display.width, display.height, AirPlayPersistence.loadClusterContent(context),
            safeAreaRect = AirPlayPersistence.loadClusterSafeAreaRect(context),
            markerXPercent = AirPlayPersistence.loadClusterMarkerXPercent(context),
            markerYPercent = AirPlayPersistence.loadClusterMarkerYPercent(context))
    }

    /**
     * The display the route's window opened on when that was not the chosen one, so the system does not
     * honour the launch display here. Asking again every five seconds would put a window over the centre
     * screen each time, so the route stays quiet until the settings change, the driver taps the retry button or DiPlay restarts.
     */
    @Volatile var misplacedOn: Int? = null
        private set

    fun windowMisplaced(display: Int) {
        misplacedOn = display
        Log.w(TAG, "generic cluster: the window opened on display $display, not on the chosen one; not trying again")
    }

    fun forgetMisplaced() { misplacedOn = null }

    /**
     * Starts [AdbClusterActivity] on the chosen display the way any app targets a second screen, with no ADB.
     * [prepare] is the gate the ADB route uses: it records the display and tells whether this launch is still
     * the current one. The report goes into the diagnostic report.
     */
    fun launch(context: Context, token: String, prepare: (Int) -> Boolean): AdbClusterRouter.Result {
        val report = StringBuilder("generic cluster launch (no ADB) capturedAt=${java.util.Date()}\n")
        // ActivityOptions.setLaunchDisplayId is Android 8; below that there is no way to name the display.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return AdbClusterRouter.Result(false, report.append("needs Android 8 (API 26); this is API ${Build.VERSION.SDK_INT}\n").toString())
        }
        val display = picked(context)?.id
        report.append("routeTarget=${display ?: "none"}\n")
        if (display == null) {
            return AdbClusterRouter.Result(false, report.append("the chosen display is not there; choose it in Settings\n").toString())
        }
        misplacedOn?.let { landed ->
            return AdbClusterRouter.Result(false, report.append("the window opened on display $landed, not on the " +
                "chosen one; not trying again until the settings change or a manual retry\n").toString())
        }
        if (!prepare(display)) return AdbClusterRouter.Result(false, report.append("launch superseded\n").toString())
        return try {
            // A new task and a new window for every launch, as the ADB route starts it (-f 0x18000000): each
            // window reads its own token in onCreate, and ClusterActivityOutput closes the one it replaces.
            val intent = Intent(context, AdbClusterActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                .putExtra("cluster_launch_token", token)
            context.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle())
            Log.i(TAG, "generic cluster: launched AdbClusterActivity on display $display")
            AdbClusterRouter.Result(true, report.append("launched on display $display\n").toString())
        } catch (error: RuntimeException) {
            // A display the app may not use is refused with a SecurityException.
            Log.w(TAG, "generic cluster launch failed", error)
            AdbClusterRouter.Result(false, report.append("launch failed: ${error.javaClass.simpleName}" +
                (error.message?.lineSequence()?.firstOrNull()?.take(120)?.let { ": $it" } ?: "") + "\n").toString())
        }
    }
}
