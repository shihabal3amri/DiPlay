package com.shilapi.xcertplay

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.io.File

/**
 * Test builds only (registered in the monjaroTest manifest, adb-only through DUMP): saves one still from
 * one Android camera to the app's files, to find out which car camera each id is. Nothing is shown,
 * recorded or sent; the picture is pulled over adb and deleted.
 * `adb shell am broadcast -n com.shihab.diplay/com.shilapi.xcertplay.CameraStillProbeReceiver --es camera 0`
 */
class CameraStillProbeReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("camera") ?: "0"
        val app = context.applicationContext
        val pending = goAsync()
        val thread = HandlerThread("camera-probe").apply { start() }
        val handler = Handler(thread.looper)
        var device: CameraDevice? = null
        var reader: ImageReader? = null
        fun finish(message: String) {
            Log.i(TAG, "camera $id: $message")
            runCatching { device?.close() }
            runCatching { reader?.close() }
            thread.quitSafely()
            pending.finish()
        }
        handler.postDelayed({ finish("timed out") }, TIMEOUT_MILLIS)
        val manager = app.getSystemService(CameraManager::class.java)
        val map = runCatching {
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        }.getOrNull() ?: return finish("no stream map")
        val format = if (map.outputFormats.contains(ImageFormat.JPEG)) ImageFormat.JPEG else ImageFormat.YUV_420_888
        val size = map.getOutputSizes(format).maxByOrNull { it.width * it.height } ?: return finish("no sizes")
        Log.i(TAG, "camera $id: formats ${map.outputFormats.joinToString()} sizes " +
            map.getOutputSizes(format).joinToString { "${it.width}x${it.height}" })
        val out = ImageReader.newInstance(size.width, size.height, format, 2).also { reader = it }
        var frames = 0
        out.setOnImageAvailableListener({ r ->
            val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            // Skip the first frames: auto exposure settles.
            if (++frames < WARMUP_FRAMES) { image.close(); return@setOnImageAvailableListener }
            val file = File(app.filesDir, "camera-$id.jpg")
            val bytes = if (format == ImageFormat.JPEG) {
                val buffer = image.planes[0].buffer
                ByteArray(buffer.remaining()).also { buffer.get(it) }
            } else nv21Jpeg(image)
            image.close()
            file.writeBytes(bytes)
            handler.removeCallbacksAndMessages(null)
            finish("saved ${size.width}x${size.height} ${file.length()} bytes")
        }, handler)
        runCatching {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    camera.createCaptureSession(listOf(out.surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) {
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                .apply { addTarget(out.surface) }.build()
                            session.setRepeatingRequest(request, null, handler)
                        }
                        override fun onConfigureFailed(session: CameraCaptureSession) = finish("configure failed")
                    }, handler)
                }
                override fun onDisconnected(camera: CameraDevice) = finish("disconnected")
                override fun onError(camera: CameraDevice, error: Int) = finish("error $error")
            }, handler)
        }.onFailure { finish("open failed: ${it.javaClass.simpleName} ${it.message}") }
    }

    private fun nv21Jpeg(image: android.media.Image): ByteArray {
        val w = image.width; val h = image.height
        val nv21 = ByteArray(w * h * 3 / 2)
        val y = image.planes[0]; val u = image.planes[1]; val v = image.planes[2]
        for (row in 0 until h) for (col in 0 until w)
            nv21[row * w + col] = y.buffer.get(row * y.rowStride + col * y.pixelStride)
        var o = w * h
        for (row in 0 until h / 2) for (col in 0 until w / 2) {
            nv21[o++] = v.buffer.get(row * v.rowStride + col * v.pixelStride)
            nv21[o++] = u.buffer.get(row * u.rowStride + col * u.pixelStride)
        }
        val stream = java.io.ByteArrayOutputStream()
        YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 85, stream)
        return stream.toByteArray()
    }

    private companion object {
        const val TAG = "DiPlay-CameraProbe"
        const val TIMEOUT_MILLIS = 8_000L
        const val WARMUP_FRAMES = 8
    }
}
