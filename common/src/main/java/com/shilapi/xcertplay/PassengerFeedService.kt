package com.shilapi.xcertplay

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.hud.BydCarPlayCall
import com.shilapi.xcertplay.hud.CallMusicCard
import com.shilapi.xcertplay.hud.CarPlayCallCard
import java.io.ByteArrayOutputStream

/**
 * CarPlay's Now Playing for the "DiPlay Music" companion app on the KX11 passenger screen.
 *
 * The companion is a separate package because the car lets one package be on top of only one screen:
 * when an app opens on one screen while the same package is on top of the other, ECARX's
 * ActivityManagerService finishes the other one (`finishTopActivityOnOtherThanCurrentDisplay`), so a
 * passenger page inside DiPlay closed CarPlay on the center screen, and the other way round.
 *
 * Protocol (a [Messenger] each way; the keys are copied in the companion's `PassengerFeed`):
 * the companion sends [MSG_REGISTER] / [MSG_UNREGISTER] with its reply messenger and [MSG_ACTION] with
 * an action in `arg1`; DiPlay sends [MSG_STATE] with the page's state, and the cover only when it changes.
 * Declared in the monjaroTest manifest only, behind a signature permission.
 */
class PassengerFeedService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val clients = mutableListOf<Messenger>()
    private var music = ClusterMusicState.Snapshot()
    private var call: CarPlayCallCard? = null
    private var unobserveMusic: (() -> Unit)? = null
    private var unobserveCalls: (() -> Unit)? = null
    private var lastSent: String? = null
    private var sentArtwork: Bitmap? = null
    private var artworkId = 0

    private val incoming = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            when (msg.what) {
                MSG_REGISTER -> msg.replyTo?.let { register(it) }
                MSG_UNREGISTER -> msg.replyTo?.let { client -> clients.removeAll { it.binder == client.binder } }
                MSG_ACTION -> act(msg.arg1)
            }
            if (clients.isEmpty()) stopObserving()
        }
    })

    // The session may start or end without a music or call change.
    private val tick = object : Runnable {
        override fun run() { push(); main.postDelayed(this, 1_000L) }
    }

    override fun onBind(intent: Intent?): IBinder = incoming.binder

    override fun onUnbind(intent: Intent?): Boolean {
        clients.clear()
        stopObserving()
        return false
    }

    override fun onDestroy() {
        stopObserving()
        super.onDestroy()
    }

    private fun register(client: Messenger) {
        if (clients.none { it.binder == client.binder }) clients += client
        Log.i(TAG, "passenger page connected clients=${clients.size}")
        if (unobserveMusic == null) {
            call = BydCarPlayCall.current()
            unobserveMusic = ClusterMusicState.observe { main.post { music = it; push() } }
            unobserveCalls = BydCarPlayCall.observeCalls { card -> main.post { call = card; push() } }
            main.removeCallbacks(tick)
            main.post(tick)
        }
        // A new page has none of the state yet, the cover included.
        lastSent = null
        sentArtwork = null
        push()
    }

    private fun stopObserving() {
        unobserveMusic?.invoke(); unobserveMusic = null
        unobserveCalls?.invoke(); unobserveCalls = null
        main.removeCallbacks(tick)
        lastSent = null
        sentArtwork = null
    }

    private fun push() {
        if (clients.isEmpty()) return
        val session = CarPlayBackgroundSession.active || CarPlayBackgroundSession.snapshot() != null
        val card = CallMusicCard.of(session, call, music.info, music.revision, music.positionAt)
        val state = Bundle().apply {
            putBoolean(KEY_SESSION, session)
            when (card) {
                null -> putInt(KEY_KIND, KIND_NONE)
                is CallMusicCard.IncomingCall -> { putInt(KEY_KIND, KIND_INCOMING); putString(KEY_TITLE, card.name) }
                is CallMusicCard.OutgoingCall -> { putInt(KEY_KIND, KIND_OUTGOING); putString(KEY_TITLE, card.name) }
                is CallMusicCard.InCall -> {
                    putInt(KEY_KIND, KIND_IN_CALL); putString(KEY_TITLE, card.name)
                    card.activeSinceMillis?.let { putLong(KEY_ACTIVE_SINCE, it) }
                }
                is CallMusicCard.Music -> {
                    putInt(KEY_KIND, KIND_MUSIC)
                    putString(KEY_TITLE, card.title)
                    putString(KEY_ARTIST, card.artist)
                    putBoolean(KEY_PLAYING, card.playing)
                    card.elapsedMillis?.let { putLong(KEY_ELAPSED, it) }
                    card.durationMillis?.let { putLong(KEY_DURATION, it) }
                    // elapsedRealtime is the same clock in every process.
                    putLong(KEY_POSITION_AT, card.positionAtMillis)
                }
            }
            putString(KEY_ALBUM, music.info.album)
            putString(KEY_APP, music.info.sourceApp)
            music.info.queueIndex?.let { putLong(KEY_QUEUE_INDEX, it) }
            music.info.queueCount?.let { putLong(KEY_QUEUE_COUNT, it) }
        }
        val art = music.artwork?.takeUnless { it.isRecycled }?.takeIf { card is CallMusicCard.Music }
        if (art !== sentArtwork) {
            sentArtwork = art
            artworkId++
            state.putByteArray(KEY_ARTWORK, art?.let(::jpeg) ?: ByteArray(0))
        }
        state.putInt(KEY_ARTWORK_ID, artworkId)
        val key = state.keySet().sorted().joinToString { "$it=${valueOf(state, it)}" }
        if (key == lastSent && !state.containsKey(KEY_ARTWORK)) return
        lastSent = key
        val iterator = clients.iterator()
        while (iterator.hasNext()) {
            val client = iterator.next()
            try {
                client.send(Message.obtain(null, MSG_STATE).apply { data = state })
            } catch (_: RemoteException) {
                iterator.remove()
            }
        }
    }

    private fun act(action: Int) {
        when (action) {
            ACTION_PREVIOUS -> CarPlayMediaKeys.onExternalMediaKey(CarPlayMediaButton.PREVIOUS)
            ACTION_PLAY_PAUSE -> CarPlayMediaKeys.onExternalMediaKey(CarPlayMediaButton.PLAY_PAUSE)
            ACTION_NEXT -> CarPlayMediaKeys.onExternalMediaKey(CarPlayMediaButton.NEXT)
            ACTION_ANSWER -> Log.i(TAG, "answer sent=${controller()?.answerCall() == true}")
            ACTION_END -> Log.i(TAG, "end call sent=${controller()?.endCall() == true}")
        }
    }

    private fun controller() = CarPlayBackgroundSession.snapshot()?.controller

    private companion object {
        const val TAG = "DiPlay-Passenger"

        const val MSG_REGISTER = 1
        const val MSG_UNREGISTER = 2
        const val MSG_ACTION = 3
        const val MSG_STATE = 4

        const val ACTION_PREVIOUS = 1
        const val ACTION_PLAY_PAUSE = 2
        const val ACTION_NEXT = 3
        const val ACTION_ANSWER = 4
        const val ACTION_END = 5

        const val KIND_NONE = 0
        const val KIND_MUSIC = 1
        const val KIND_INCOMING = 2
        const val KIND_OUTGOING = 3
        const val KIND_IN_CALL = 4

        const val KEY_SESSION = "session"
        const val KEY_KIND = "kind"
        const val KEY_TITLE = "title"
        const val KEY_ARTIST = "artist"
        const val KEY_ALBUM = "album"
        const val KEY_APP = "app"
        const val KEY_PLAYING = "playing"
        const val KEY_ELAPSED = "elapsed"
        const val KEY_DURATION = "duration"
        const val KEY_POSITION_AT = "positionAt"
        const val KEY_ACTIVE_SINCE = "activeSince"
        const val KEY_QUEUE_INDEX = "queueIndex"
        const val KEY_QUEUE_COUNT = "queueCount"
        const val KEY_ARTWORK = "artwork"
        const val KEY_ARTWORK_ID = "artworkId"

        /** Covers go as JPEG: a raw bitmap of a large cover would not fit in one binder call. */
        const val ARTWORK_MAX_SIDE = 720

        fun jpeg(bitmap: Bitmap): ByteArray {
            val side = maxOf(bitmap.width, bitmap.height)
            val scaled = if (side > ARTWORK_MAX_SIDE) {
                val scale = ARTWORK_MAX_SIDE.toFloat() / side
                Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1), true)
            } else bitmap
            return ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
                if (scaled !== bitmap) scaled.recycle()
                out.toByteArray()
            }
        }

        @Suppress("DEPRECATION")
        fun valueOf(bundle: Bundle, key: String): Any? = bundle.get(key)
    }
}
