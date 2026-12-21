package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Keeps a few CarPlay pictures on the head unit for calibrating the HUD readers: the first picture of
 * each Waze alert, and pictures with no speed-limit sign while no route is set. They stay in DiPlay's
 * own folder on the car (`Android/data/<package>/files/hud-frames`), capped per connection and in total.
 */
internal object HudFrameLog {
    private const val TAG = "DiPlay-KX11-HUD"
    private const val FOLDER = "hud-frames"
    private const val KEEP = 60
    private const val QUALITY = 85

    private val writer = Executors.newSingleThreadExecutor()
    private val saved = HashMap<String, Int>()

    /** Starts the per-connection counts again. */
    fun reset() = saved.clear()

    /** Saves [frame] as `<time>-<reason>.jpg` unless [reason] already has [max] pictures. Main thread. */
    fun save(context: Context, frame: Bitmap, reason: String, max: Int) {
        val count = saved[reason] ?: 0
        if (count >= max) return
        saved[reason] = count + 1
        val copy = runCatching { frame.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return
        val app = context.applicationContext
        writer.execute {
            runCatching {
                val dir = app.getExternalFilesDir(FOLDER) ?: return@runCatching
                val name = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-$reason.jpg"
                File(dir, name).outputStream().use { copy.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }
                dir.listFiles()?.sortedBy { it.name }?.dropLast(KEEP)?.forEach { it.delete() }
                Log.i(TAG, "saved HUD calibration picture $name")
            }.onFailure { Log.w(TAG, "HUD calibration picture not saved", it) }
            copy.recycle()
        }
    }
}
