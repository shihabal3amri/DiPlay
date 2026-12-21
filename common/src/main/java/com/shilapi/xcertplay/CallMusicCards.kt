package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.hud.BydCarPlayCall
import com.shilapi.xcertplay.hud.CallMusicCard
import com.shilapi.xcertplay.hud.CarPlayCallCard
import com.shilapi.xcertplay.hud.MonjaroScreens
import com.shilapi.xcertplay.network.MonjaroHeadUnit

/**
 * DiPlay's floating call and music cards on the Geely Monjaro KX11 ([MonjaroHeadUnit]). Off by default
 * ([CallMusicCard.shownByDefault]): the passenger opens the "DiPlay Music" companion app ([PassengerFeedService]),
 * and the center screen and the cluster use Geely's own music card, which [EcarxMediaCenter] feeds. The
 * passenger screen, the center screen (while CarPlay is in the background) and the cluster's lower panel
 * (no touch; calls and a new song for a few seconds) can still be turned on with the private preference
 * `diplay_call_music_cards` / `passenger`, `center`, `cluster`.
 * Needs "display over other apps". Main thread.
 */
internal object CallMusicCards {
    private const val TAG = "DiPlay-Cards"
    private const val PREFS = "diplay_call_music_cards"
    private const val BACKGROUND_CHECK_MILLIS = 600L

    private class Host(val screen: CallMusicCard.Screen, val view: CallMusicCardView, val windows: WindowManager)

    private val main = Handler(Looper.getMainLooper())
    private val hosts = HashMap<CallMusicCard.Screen, Host>()
    private var appContext: Context? = null
    private var attached = false
    private var unobserveMusic: (() -> Unit)? = null
    private var unobserveCalls: (() -> Unit)? = null
    private var music = ClusterMusicState.Snapshot()
    private var call: CarPlayCallCard? = null
    private var diPlayInFront = true
    private var permissionLogged = false

    /** A CarPlay connection is attached: follow its calls and songs. */
    fun attach(context: Context) = main.post {
        if (!MonjaroHeadUnit.detected || attached) return@post
        appContext = context.applicationContext
        attached = true
        diPlayInFront = CenterMapOverlay.diPlayInFront()
        call = BydCarPlayCall.current()
        unobserveMusic = ClusterMusicState.observe { music = it; refresh() }
        unobserveCalls = BydCarPlayCall.observeCalls { card -> main.post { call = card; refresh() } }
        refresh()
    }

    /** The connection ended: every card goes. */
    fun detach() = main.post {
        attached = false
        unobserveMusic?.invoke(); unobserveMusic = null
        unobserveCalls?.invoke(); unobserveCalls = null
        call = null
        main.removeCallbacks(refreshTask)
        hosts.keys.toList().forEach(::remove)
    }

    /** A DiPlay screen is in front: the center card goes (CarPlay shows the call and song itself). */
    fun onDiPlayScreenShown() = main.post { diPlayInFront = true; refresh() }

    /** A DiPlay screen left; once none is in front, the center card may show. */
    fun onDiPlayScreenHidden() {
        main.postDelayed({ diPlayInFront = CenterMapOverlay.diPlayInFront(); refresh() }, BACKGROUND_CHECK_MILLIS)
    }

    private val refreshTask = Runnable { refresh() }

    private fun refresh() {
        val context = appContext ?: return
        main.removeCallbacks(refreshTask)
        val card = CallMusicCard.of(attached, call, music.info, music.revision, music.positionAt)
        val now = SystemClock.elapsedRealtime()
        for (screen in CallMusicCard.Screen.values()) {
            val wanted = enabled(context, screen) &&
                CallMusicCard.visible(screen, card, diPlayInFront, music.changedAt, now)
            if (wanted) show(context, screen, card) else remove(screen)
        }
        // The cluster gives its panel back to the car once a new song has shown long enough.
        if (card is CallMusicCard.Music && hosts.containsKey(CallMusicCard.Screen.CLUSTER)) {
            val left = CallMusicCard.CLUSTER_SONG_MILLIS - (now - music.changedAt)
            if (left > 0) main.postDelayed(refreshTask, left)
        }
    }

    private fun enabled(context: Context, screen: CallMusicCard.Screen): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(screen.name.lowercase(), CallMusicCard.shownByDefault(screen))

    private fun show(context: Context, screen: CallMusicCard.Screen, card: CallMusicCard?) {
        val existing = hosts[screen]
        if (existing != null) {
            existing.view.card = card
            existing.view.artwork = music.artwork
            return
        }
        if (!Settings.canDrawOverlays(context)) {
            if (!permissionLogged) Log.w(TAG, "no \"display over other apps\" permission; cards stay hidden")
            permissionLogged = true
            return
        }
        val display = displayFor(context, screen) ?: return
        val displayContext = if (display.displayId == Display.DEFAULT_DISPLAY) context else context.createDisplayContext(display)
        val windows = displayContext.getSystemService(WindowManager::class.java) ?: return
        val touchable = screen != CallMusicCard.Screen.CLUSTER
        val view = CallMusicCardView(displayContext, touchable, expanded = screen == CallMusicCard.Screen.PASSENGER).apply {
            this.card = card
            artwork = music.artwork
            actions = Actions(screen)
        }
        val params = params(displayContext, display, screen)
        try {
            windows.addView(view, params)
            hosts[screen] = Host(screen, view, windows)
            Log.i(TAG, "card on $screen (display ${display.displayId}) ${params.width}x${params.height}")
        } catch (error: RuntimeException) {
            Log.w(TAG, "card on $screen refused", error)
        }
    }

    private fun remove(screen: CallMusicCard.Screen) {
        val host = hosts.remove(screen) ?: return
        runCatching { host.windows.removeViewImmediate(host.view) }
    }

    private fun displayFor(context: Context, screen: CallMusicCard.Screen): Display? {
        val displays = context.getSystemService(DisplayManager::class.java) ?: return null
        if (screen == CallMusicCard.Screen.CENTER) return displays.getDisplay(Display.DEFAULT_DISPLAY)
        return displays.displays.firstOrNull { display ->
            display.displayId != Display.DEFAULT_DISPLAY && run {
                val size = Point()
                @Suppress("DEPRECATION") display.getRealSize(size)
                MonjaroScreens.screen(display.displayId, size.x, size.y) == screen
            }
        }
    }

    private fun params(context: Context, display: Display, screen: CallMusicCard.Screen): WindowManager.LayoutParams {
        val density = context.resources.displayMetrics.density
        val size = Point()
        @Suppress("DEPRECATION") display.getRealSize(size)
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (screen == CallMusicCard.Screen.CLUSTER) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        return if (screen == CallMusicCard.Screen.CLUSTER) {
            val rect = MonjaroScreens.clusterCard(size.x, size.y)
            WindowManager.LayoutParams(rect.width, rect.height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = rect.x
                y = rect.y
                title = "DiPlay call and music card (cluster)"
            }
        } else {
            val margin = (16 * density).toInt()
            val passenger = screen == CallMusicCard.Screen.PASSENGER
            val width = minOf(((if (passenger) 1040 else 640) * density).toInt(), size.x - 2 * margin)
            val height = ((if (passenger) 168 else 88) * density).toInt().coerceAtMost(size.y - 2 * margin)
            WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = (24 * density).toInt()
                title = "DiPlay call and music card ($screen)"
            }
        }
    }

    private class Actions(private val screen: CallMusicCard.Screen) : CallMusicCardView.Actions {
        override fun previous() = CarPlayMediaKeys.onExternalMediaKey(CarPlayMediaButton.PREVIOUS)
        override fun playPause() = CarPlayMediaKeys.onExternalMediaKey(CarPlayMediaButton.PLAY_PAUSE)
        override fun next() = CarPlayMediaKeys.onExternalMediaKey(CarPlayMediaButton.NEXT)
        override fun answer() { Log.i(TAG, "$screen card: answer sent=${controller()?.answerCall() == true}") }
        override fun endCall() { Log.i(TAG, "$screen card: end call sent=${controller()?.endCall() == true}") }
        override fun open() {
            // Only the driver's own screen opens CarPlay; a passenger tap must not take over the center screen.
            if (screen != CallMusicCard.Screen.CENTER) return
            val context = appContext ?: return
            runCatching { context.startActivity(CarPlayScreen.intent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { Log.w(TAG, "could not open CarPlay", it) }
        }

        private fun controller() = CarPlayBackgroundSession.snapshot()?.controller
    }
}
