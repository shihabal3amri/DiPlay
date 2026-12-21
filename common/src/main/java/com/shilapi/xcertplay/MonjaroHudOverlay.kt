package com.shilapi.xcertplay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import com.shilapi.xcertplay.airplay.AirPlayInsets
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay

/** Secondary-stream mirror only. Never changes DIM mode, OEM settings or vehicle properties. Main thread. */
internal class MonjaroHudOverlay(private val context: Context, private val log: (String) -> Unit) {
    companion object {
        private const val PREFS = "monjaro_hud"
        private const val KEY_ENABLED = "enabled"
        fun selected(context: Context): MonjaroHudPolicy.Profile? {
            val identity = MonjaroHudPolicy.Identity(Build.VERSION.SDK_INT, Build.FINGERPRINT, Build.DEVICE, Build.PRODUCT, Build.MODEL)
            val displays = context.getSystemService(DisplayManager::class.java)?.displays ?: return null
            val panels = displays.mapNotNull { panel(it) }
            val enabled = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)
            return MonjaroHudPolicy.select(identity, panels, enabled, Settings.canDrawOverlays(context))
        }

        private fun panel(display: Display): MonjaroHudPolicy.Panel? = runCatching {
            val size = Point()
            @Suppress("DEPRECATION")
            display.getRealSize(size)
            MonjaroHudPolicy.Panel(display.displayId, size.x, size.y, display.rotation)
        }.getOrNull()

        fun stream(profile: MonjaroHudPolicy.Profile) = CarPlayClusterDisplay.config(
            widthPixels = profile.streamWidth, heightPixels = profile.streamHeight, scalePercent = 100,
            content = CarPlayClusterDisplay.Content.MAP, markerXPercent = 30, markerYPercent = 50,
            baseSafeArea = AirPlayInsets(),
        )
    }

    private val main = Handler(Looper.getMainLooper())
    private val mirrorKey = MapMirrors.MONJARO_HUD_PREFIX + System.identityHashCode(this)
    private var root: TextureView? = null
    private var manager: WindowManager? = null
    private var failed = false

    fun show(profile: MonjaroHudPolicy.Profile) {
        // Recheck permission, exact firmware and real display geometry before every attachment.
        if (selected(context) != profile) { hide(); return }
        if (root != null || failed) return
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(profile.panel.id) ?: return
        if (panel(display) != profile.panel) return
        val displayContext = context.createDisplayContext(display)
        val windows = displayContext.getSystemService(WindowManager::class.java) ?: return
        val rect = profile.window
        val params = WindowManager.LayoutParams(rect.width, rect.height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = rect.x
            y = rect.y
            title = "Monjaro HUD navigation"
        }
        val video = TextureView(displayContext).apply { alpha = 0f; isOpaque = false }
        var surface: Surface? = null
        video.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                if (root !== video) return
                surface = Surface(texture)
                MapMirrors.set(mirrorKey, surface)
            }
            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
                if (root === video) video.alpha = 1f
            }
            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                if (root === video) MapMirrors.set(mirrorKey, null)
                val old = surface
                surface = null
                main.postDelayed({ old?.release(); texture.release() }, 1000L)
                return false
            }
        }
        root = video
        manager = windows
        try {
            windows.addView(video, params)
            log("Monjaro HUD: secondary navigation mirror attached")
        } catch (error: RuntimeException) {
            failed = true // Do not repeatedly attempt a refused firmware window during this session.
            hide()
            log("Monjaro HUD: overlay refused (${error.javaClass.simpleName})")
        }
    }

    fun hide() {
        val view = root ?: return
        val windows = manager
        root = null
        manager = null
        view.alpha = 0f
        MapMirrors.set(mirrorKey, null)
        runCatching { windows?.removeViewImmediate(view) }
            .onFailure { log("Monjaro HUD: window removal failed (${it.javaClass.simpleName})") }
    }

    fun reset() { hide(); failed = false }
}
