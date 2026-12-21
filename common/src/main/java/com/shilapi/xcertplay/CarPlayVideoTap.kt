package com.shilapi.xcertplay

import android.graphics.Bitmap
import android.os.Handler
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import java.lang.ref.WeakReference

/**
 * Reads a region of the CarPlay picture that DiPlay shows on the centre screen, for outputs that
 * copy part of it (the KX11 HUD copies the turn card of apps that send no route metadata).
 * Main thread only. Holds the view weakly; the host activity sets and clears it.
 */
internal object CarPlayVideoTap {
    private var video: WeakReference<View>? = null
    private var frame: Bitmap? = null

    /** Full size: the HUD shrinks what it copies, and enlarging a smaller copy looked pixelated. */
    private const val FRAME_SCALE = 1f

    fun attach(view: View) {
        video = WeakReference(view)
    }

    /** Forgets the view when it belongs to [owner], the activity being destroyed. */
    fun detach(owner: android.content.Context) {
        val view = video?.get()
        if (view == null || view.context === owner) {
            video = null
            frame = null
        }
    }

    /**
     * Copies the current picture at [FRAME_SCALE] of the view size. Calls [done] on [handler]'s thread
     * with the frame, or null when no visible picture is available. The bitmap is reused by the next copy.
     */
    fun frame(handler: Handler, done: (Bitmap?) -> Unit) {
        val view = video?.get()
        if (view == null || !view.isShown || view.windowVisibility != View.VISIBLE ||
            view.width <= 0 || view.height <= 0) {
            done(null)
            return
        }
        val surface = when (view) {
            is TextureView -> return done(copyTexture(view))
            is SurfaceView -> view
            // The fallback viewport wraps its SurfaceView.
            else -> (view as? android.view.ViewGroup)?.let { group ->
                (0 until group.childCount).map(group::getChildAt).firstOrNull { it is SurfaceView }
            } as? SurfaceView
        }
        if (surface == null || !surface.holder.surface.isValid) return done(null)
        val bitmap = bitmapFor(surface)
        runCatching {
            PixelCopy.request(surface, bitmap, { result -> done(bitmap.takeIf { result == PixelCopy.SUCCESS }) }, handler)
        }.onFailure { done(null) }
    }

    private fun copyTexture(view: TextureView): Bitmap? {
        if (!view.isAvailable) return null
        return bitmapFor(view).also(view::getBitmap)
    }

    private fun bitmapFor(view: View): Bitmap {
        val width = (view.width * FRAME_SCALE).toInt().coerceAtLeast(1)
        val height = (view.height * FRAME_SCALE).toInt().coerceAtLeast(1)
        return frame?.takeIf { it.width == width && it.height == height && !it.isRecycled }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { frame = it }
    }
}
