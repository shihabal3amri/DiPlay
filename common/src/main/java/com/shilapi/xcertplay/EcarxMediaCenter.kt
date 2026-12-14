package com.shilapi.xcertplay

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Parcelable
import android.os.SystemClock
import android.util.Log
import androidx.core.content.FileProvider
import com.shilapi.xcertplay.hud.EcarxMediaCenterProtocol as P
import com.shilapi.xcertplay.orchestration.CarPlayController
import java.io.File
import java.util.concurrent.Executors

/**
 * Makes DiPlay the car's current music source on ECARX head units (Geely Monjaro KX11), so the cluster's
 * music card and Geely's media widget show the CarPlay song and their controls reach the iPhone.
 * See [P] for the protocol.
 *
 * Runs while a CarPlay connection is attached ([start]/[stop] from [CarPlayMediaKeys]). It asks for the
 * car's music focus only while CarPlay plays, and stays out with "CarPlay audio over the car's Bluetooth",
 * where the car's own Bluetooth music is the source. Silently does nothing without ECARX's media center.
 */
internal object EcarxMediaCenter {
    private const val TAG = "DiPlay-EcarxMedia"
    private const val PROGRESS_MILLIS = 1_000L
    private const val ARTWORK_DIR = "media_artwork"
    private const val ARTWORK_MAX_SIDE = 512

    private val main = Handler(Looper.getMainLooper())
    // Binder calls to the service can block; never make them on the main thread.
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "diplay-ecarx-media").apply { isDaemon = true } }

    // Main thread.
    private var appContext: Context? = null
    private var controller: CarPlayController? = null
    private var unobserve: (() -> Unit)? = null
    private var bound = false
    private var artworkRevision = -1L
    private var artworkUri: String? = null

    // Worker thread.
    private var service: IBinder? = null
    private var token: IBinder? = null
    private var current = false
    private var lastSent: P.MusicInfo? = null

    @Volatile private var info = P.MusicInfo()
    @Volatile private var elapsedMillis = 0L
    @Volatile private var elapsedAt = 0L
    @Volatile private var ctrlSource = -1

    /** Becomes a music source for [next]'s connection; safe to call repeatedly. Main thread. */
    fun start(context: Context, next: CarPlayController) {
        main.post { startOnMain(context.applicationContext, next) }
    }

    /** Leaves the car's music sources when [expected]'s connection ends. */
    fun stop(expected: CarPlayController?) {
        main.post {
            if (expected == null || controller !== expected) return@post
            controller = null
            unobserve?.invoke()
            unobserve = null
            main.removeCallbacks(progressTick)
            val context = appContext
            worker.execute { unregister() }
            if (bound && context != null) runCatching { context.unbindService(connection) }
            bound = false
            info = P.MusicInfo()
            artworkRevision = -1L
            artworkUri = null
        }
    }

    private fun startOnMain(context: Context, next: CarPlayController) {
        controller = next
        if (bound) return
        if (AirPlayPersistence.loadCarBluetoothAudio(context)) {
            Log.i(TAG, "car Bluetooth audio on: the car's own Bluetooth music stays the source")
            return
        }
        val intent = Intent(P.ACTION_BIND).setPackage(P.PACKAGE)
        bound = runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!bound) return // no ECARX media center on this head unit
        appContext = context
        Log.i(TAG, "binding ECARX media center")
        unobserve = ClusterMusicState.observe(::onSnapshot)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val context = appContext ?: return
            worker.execute {
                val connectedService = binder ?: return@execute
                service = connectedService
                current = false
                token = runCatching { registerMusic(connectedService, context.packageName) }
                    .onFailure { Log.w(TAG, "registerMusic failed", it) }.getOrNull()
                Log.i(TAG, "registered with ECARX media center token=${token != null}")
                token?.let { registered ->
                    // Advertise the source now; its current type follows a successful requestPlay
                    // (syncLocked), as in the ECARX forks that show the song on the cluster.
                    runCatching {
                        transact(connectedService, P.SVC_UPDATE_SOURCE_TYPE_LIST) {
                            writeStrongBinder(registered)
                            writeIntArray(intArrayOf(P.SOURCE_TYPE_DIPLAY))
                        }
                        Log.i(TAG, "ECARX media source list sent type=${P.SOURCE_TYPE_DIPLAY}")
                    }.onFailure { Log.w(TAG, "ECARX media source list failed", it) }
                }
                syncLocked()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            worker.execute { service = null; token = null; current = false }
            Log.w(TAG, "ECARX media center disconnected")
        }
    }

    // ---- Now playing -> the car (main thread) ----

    private fun onSnapshot(snapshot: ClusterMusicState.Snapshot) {
        val context = appContext ?: return
        if (snapshot.revision != artworkRevision) {
            artworkRevision = snapshot.revision
            artworkUri = null
            snapshot.artwork?.takeUnless { it.isRecycled }?.let { saveArtwork(context, it, snapshot.revision) }
        }
        elapsedMillis = snapshot.info.elapsedMillis ?: 0L
        elapsedAt = snapshot.positionAt
        info = P.musicInfo(snapshot.info, artworkUri)
        main.removeCallbacks(progressTick)
        if (info.status == P.STATUS_PLAYING) main.postDelayed(progressTick, PROGRESS_MILLIS)
        worker.execute { syncLocked() }
    }

    /** Copies the shared cover (never recycled here), scales it and hands the car a readable Uri. */
    private fun saveArtwork(context: Context, artwork: Bitmap, revision: Long) {
        // Always a private copy: the shared cover may be recycled by its cache while the worker compresses.
        val scaled = runCatching {
            val side = maxOf(artwork.width, artwork.height).coerceAtLeast(1)
            val scale = minOf(1f, ARTWORK_MAX_SIDE.toFloat() / side)
            if (scale >= 1f) artwork.copy(Bitmap.Config.ARGB_8888, false)
            else Bitmap.createScaledBitmap(artwork, (artwork.width * scale).toInt().coerceAtLeast(1),
                (artwork.height * scale).toInt().coerceAtLeast(1), true)
        }.getOrNull()?.takeUnless { it === artwork } ?: return
        worker.execute {
            val uri = runCatching {
                val dir = File(context.cacheDir, ARTWORK_DIR).apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val file = File(dir, "cover-$revision.jpg")
                file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                val uri = FileProvider.getUriForFile(context, context.packageName + MediaArtworkProvider.SUFFIX, file)
                context.grantUriPermission(P.PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                uri.toString()
            }.onFailure { Log.w(TAG, "artwork not shared", it) }.getOrNull()
            scaled.recycle()
            main.post {
                if (artworkRevision != revision || uri == null) return@post
                artworkUri = uri
                info = info.copy(artwork = uri)
                worker.execute { syncLocked() }
            }
        }
    }

    private val progressTick = object : Runnable {
        override fun run() {
            worker.execute {
                val svc = service ?: return@execute
                val t = token ?: return@execute
                if (current) runCatching { transact(svc, P.SVC_UPDATE_PROGRESS) { writeStrongBinder(t); writeLong(progress()) } }
            }
            if (info.status == P.STATUS_PLAYING) main.postDelayed(this, PROGRESS_MILLIS)
        }
    }

    private fun progress(): Long {
        val base = elapsedMillis
        if (info.status != P.STATUS_PLAYING || elapsedAt == 0L) return base
        val now = base + (SystemClock.elapsedRealtime() - elapsedAt)
        return if (info.durationMillis > 0) now.coerceAtMost(info.durationMillis) else now
    }

    /** Worker thread: take the car's music focus while CarPlay plays, then tell it what plays. */
    private fun syncLocked() {
        val svc = service ?: return
        val t = token ?: return
        val now = info
        if (P.shouldRequestFocus(now, current)) {
            current = runCatching { transact(svc, P.SVC_REQUEST_PLAY) { writeStrongBinder(t) }.let { it != 0 } }
                .onFailure { Log.w(TAG, "requestPlay failed", it) }.getOrDefault(false)
            Log.i(TAG, "requested the car's music focus current=$current")
            if (current) {
                lastSent = null
                runCatching { transact(svc, P.SVC_UPDATE_CURRENT_SOURCE_TYPE) { writeStrongBinder(t); writeInt(P.SOURCE_TYPE_DIPLAY) } }
                    .onFailure { Log.w(TAG, "updateCurrentSourceType failed", it) }
            }
        }
        if (!current || now == lastSent) return
        runCatching { transact(svc, P.SVC_UPDATE_PLAYBACK_STATE) { writeStrongBinder(t); writeStrongBinder(playbackInfo) } }
            .onSuccess { lastSent = now }
            .onFailure { Log.w(TAG, "updateMusicPlaybackState failed", it) }
    }

    private fun unregister() {
        val svc = service
        val t = token
        if (svc != null && t != null) runCatching { transact(svc, P.SVC_UNREGISTER) { writeStrongBinder(t) } }
        service = null
        token = null
        current = false
        lastSent = null
    }

    private fun registerMusic(svc: IBinder, packageName: String): IBinder? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(P.SVC_DESCRIPTOR)
            data.writeString(packageName)
            data.writeStrongBinder(musicClient)
            svc.transact(P.SVC_REGISTER_MUSIC, data, reply, 0)
            reply.readException()
            return reply.readStrongBinder()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /** A call on IMediaCenterSvc whose reply is a boolean (as int) or nothing; returns that int or 0. */
    private fun transact(svc: IBinder, code: Int, write: Parcel.() -> Unit): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(P.SVC_DESCRIPTOR)
            data.write()
            svc.transact(code, data, reply, 0)
            reply.readException()
            return if (reply.dataAvail() >= 4) reply.readInt() else 0
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    // ---- The car -> DiPlay ----

    private fun onCommand(code: Int) {
        val source = ctrlSource
        ctrlSource = -1
        val button = P.buttonFor(code, source)
        if (button == null) {
            if (source == P.CTRL_SOURCE_WHEEL) Log.i(TAG, "wheel command $code left to the wheel key route")
            return
        }
        main.post { CarPlayMediaKeys.onExternalMediaKey(button) }
    }

    private fun onFocusLost(newOwner: String?) {
        worker.execute { current = false }
        Log.i(TAG, "the car gave music focus to $newOwner")
    }

    private val launchIntent: PendingIntent? by lazy {
        val context = appContext ?: return@lazy null
        runCatching {
            PendingIntent.getActivity(context, 0, CarPlayScreen.intent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }.getOrNull()
    }

    private val musicClient = object : Binder() {
        init { attachInterface(null, P.CLIENT_DESCRIPTOR) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in IBinder.FIRST_CALL_TRANSACTION..P.CLIENT_LAST) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(P.CLIENT_DESCRIPTOR)
            val out = reply ?: return true
            out.writeNoException()
            when (code) {
                P.CLIENT_PLAY, P.CLIENT_PAUSE, P.CLIENT_NEXT, P.CLIENT_PREVIOUS, P.CLIENT_REPLAY, P.CLIENT_STOP -> {
                    onCommand(code)
                    out.writeInt(1)
                }
                P.CLIENT_GET_PLAYBACK_INFO -> out.writeStrongBinder(playbackInfo)
                // The same type everywhere (see SOURCE_TYPE_DIPLAY): the cluster drops -1.
                P.CLIENT_GET_SOURCE_TYPE_LIST -> out.writeIntArray(intArrayOf(P.SOURCE_TYPE_DIPLAY))
                P.CLIENT_GET_CURRENT_SOURCE_TYPE -> out.writeInt(P.SOURCE_TYPE_DIPLAY)
                P.CLIENT_GET_PROGRESS -> out.writeLong(progress())
                P.CLIENT_GET_PLAYLIST, P.CLIENT_GET_CONTENT_LIST -> out.writeInt(-1) // null list
                P.CLIENT_GET_MULTI_MEDIA_LIST -> out.writeInt(0) // null object
                P.CLIENT_WIDGET_COLLECT -> out.writeInt(0)
                P.CLIENT_FOCUS_LOST -> onFocusLost(data.readString())
                P.CLIENT_SET_CTRL_SOURCE -> ctrlSource = data.readInt()
                P.CLIENT_COLLECT_BY_UUID -> Unit
                else -> out.writeInt(0) // every other method answers a boolean: not supported
            }
            return true
        }
    }

    private val playbackInfo = object : Binder() {
        init { attachInterface(null, P.INFO_DESCRIPTOR) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            val index = code - IBinder.FIRST_CALL_TRANSACTION + 1
            if (index !in 1..33) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(P.INFO_DESCRIPTOR)
            val out = reply ?: return true
            val now = info
            out.writeNoException()
            when (index) {
                1, 33 -> out.writeNullable(launchIntent)
                2 -> out.writeString(now.title)
                3 -> out.writeString(now.artist)
                4 -> out.writeString(now.album)
                5, 6, 12, 14, 26, 30 -> out.writeString("")
                7 -> out.writeLong(now.durationMillis)
                8, 18, 19, 31, 32 -> out.writeInt(0)
                9 -> out.writeInt(P.SOURCE_TYPE_DIPLAY)
                10, 13, 15, 17 -> out.writeInt(0) // no Uri
                11 -> out.writeInt(now.status)
                16 -> out.writeNullable(now.artwork?.let(Uri::parse))
                20, 21, 22, 23, 28 -> out.writeInt(0)
                29 -> out.writeInt(1) // voice control may play and pause
                24 -> out.writeString(now.uuid)
                25 -> out.writeString("CarPlay")
                27 -> out.writeString(appContext?.packageName.orEmpty())
            }
            return true
        }
    }

    private fun Parcel.writeNullable(value: Parcelable?) {
        if (value == null) writeInt(0) else { writeInt(1); value.writeToParcel(this, 0) }
    }
}

/** Shares the CarPlay cover with ECARX's media center (it reads the Uri DiPlay grants it). */
class MediaArtworkProvider : FileProvider() {
    companion object { const val SUFFIX = ".media-artwork" }
}
