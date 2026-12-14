package com.shilapi.xcertplay

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.network.MonjaroHeadUnit

/**
 * Opens the "DiPlay Music" companion on the KX11 passenger screen: when a CarPlay session starts, and
 * when music starts if that first try did not land. Once per session, so a passenger who switches the
 * screen to another app is not overruled at the next song.
 * The companion is its own package because the car finishes a package's activity on one screen when the
 * same package opens on another (see [PassengerFeedService]).
 */
internal object PassengerMusicLauncher {
    private const val TAG = "DiPlay-Passenger"
    private const val PACKAGE = "com.shihab.diplay.passenger"
    private const val ACTIVITY = "com.shihab.diplay.passenger.PassengerActivity"
    /** The KX11 passenger screen (PSD), 1920×720. */
    private const val PASSENGER_DISPLAY = 3
    /** After CarPlay's own screen has come up, so the two launches do not race. */
    private const val SESSION_DELAY_MILLIS = 3_000L

    private val main = Handler(Looper.getMainLooper())
    private var launchedFor: Any? = null

    fun sessionStarted(context: Context, session: Any) {
        val app = context.applicationContext
        main.postDelayed({ launch(app, session, "CarPlay connected") }, SESSION_DELAY_MILLIS)
    }

    fun playbackChanged(context: Context, session: Any, playing: Boolean) {
        if (!playing) return
        val app = context.applicationContext
        main.post { launch(app, session, "music started") }
    }

    private fun launch(context: Context, session: Any, reason: String) {
        if (!MonjaroHeadUnit.detected || launchedFor === session) return
        val intent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(PACKAGE, ACTIVITY)
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        if (context.packageManager.resolveActivity(intent, 0) == null) return
        if (context.getSystemService(DisplayManager::class.java)?.getDisplay(PASSENGER_DISPLAY) == null) return
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(PASSENGER_DISPLAY)
        runCatching { context.startActivity(intent, options.toBundle()) }
            .onSuccess {
                launchedFor = session
                Log.i(TAG, "DiPlay Music opened on the passenger screen ($reason)")
            }
            .onFailure { Log.w(TAG, "DiPlay Music not opened ($reason): ${it.javaClass.simpleName}") }
    }
}
