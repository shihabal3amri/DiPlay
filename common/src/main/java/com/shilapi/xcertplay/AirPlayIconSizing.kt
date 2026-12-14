package com.shilapi.xcertplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream

/**
 * The car-button icon travels inside the /info reply the iPhone reads while connecting. A custom
 * icon was saved as a 1024-pixel PNG, which can be megabytes for a photo, and the iPhone stopped
 * connecting after it was replaced (#567). Send it at the size of the packaged icon instead.
 */
internal object AirPlayIconSizing {
    const val MAX_PIXELS = 192

    /** Keeps a supplied brand mark's pixels and proportions on the square canvas CarPlay requires. */
    fun fitBrandMark(encoded: ByteArray): ByteArray? {
        val source = BitmapFactory.decodeByteArray(encoded, 0, encoded.size) ?: return null
        if (source.width == source.height) return encoded.also { source.recycle() }
        var left = source.width
        var top = source.height
        var right = -1
        var bottom = -1
        for (y in 0 until source.height) for (x in 0 until source.width) {
            val color = source.getPixel(x, y)
            if (Color.red(color) > 64 || Color.green(color) > 64 || Color.blue(color) > 64) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < left || bottom < top) { source.recycle(); return null }
        val width = right - left + 1
        val height = bottom - top + 1
        val scale = minOf(168f / width, 168f / height)
        val outWidth = (width * scale).toInt().coerceAtLeast(1)
        val outHeight = (height * scale).toInt().coerceAtLeast(1)
        val square = Bitmap.createBitmap(MAX_PIXELS, MAX_PIXELS, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(source, Rect(left, top, right + 1, bottom + 1),
            Rect((MAX_PIXELS - outWidth) / 2, (MAX_PIXELS - outHeight) / 2,
                (MAX_PIXELS + outWidth) / 2, (MAX_PIXELS + outHeight) / 2),
            Paint(Paint.FILTER_BITMAP_FLAG))
        source.recycle()
        return ByteArrayOutputStream().use { output ->
            if (square.compress(Bitmap.CompressFormat.PNG, 100, output)) output.toByteArray() else null
        }.also { square.recycle() }
    }

    /** Square PNG bytes no larger than [MAX_PIXELS]; null when [encoded] is not a square image. */
    fun fit(encoded: ByteArray): Pair<Int, ByteArray>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        val size = bounds.outWidth
        if (size <= 0 || size != bounds.outHeight) return null
        if (size <= MAX_PIXELS) return size to encoded
        var sample = 1
        while (size / (sample * 2) >= MAX_PIXELS) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(encoded, 0, encoded.size,
            BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scaled = Bitmap.createScaledBitmap(decoded, MAX_PIXELS, MAX_PIXELS, true)
        if (scaled !== decoded) decoded.recycle()
        val bytes = ByteArrayOutputStream().use { output ->
            if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, output)) null else output.toByteArray()
        }
        scaled.recycle()
        return bytes?.let { MAX_PIXELS to it }
    }
}
