package com.shihab.diplay.passenger

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log

/**
 * "DiPlay Music": CarPlay's Now Playing on the KX11 passenger screen, opened from the passenger's own
 * launcher. DiPlay (com.shihab.diplay) sends the state over its `PassengerFeedService`; the buttons go
 * back the same way. Without DiPlay or a CarPlay session the page shows only a dimmed note.
 */
class PassengerActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var page: PassengerNowPlayingView
    private var service: Messenger? = null
    private var bound = false
    private var artwork: Bitmap? = null

    private val replies = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            if (msg.what != PassengerFeed.MSG_STATE) return
            val data = msg.data ?: return
            PassengerFeed.artwork(data)?.let { cover ->
                artwork?.recycle()
                artwork = cover.bitmap
            }
            show(PassengerFeed.read(data))
        }
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: android.content.ComponentName?, binder: IBinder?) {
            val messenger = Messenger(binder ?: return)
            service = messenger
            send(Message.obtain(null, PassengerFeed.MSG_REGISTER).apply { replyTo = replies })
            Log.i(TAG, "connected to DiPlay")
        }

        override fun onServiceDisconnected(name: android.content.ComponentName?) {
            // DiPlay stopped; Android rebinds when it comes back.
            service = null
            show(PassengerFeed.State())
        }
    }

    // The progress and a call's timer count every second.
    private val tick = object : Runnable {
        override fun run() { page.invalidate(); main.postDelayed(this, 1_000L) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not fullscreen: the passenger screen's own status bar and dock stay, so the passenger can leave.
        page = PassengerNowPlayingView(this).apply { actions = Actions() }
        setContentView(page)
    }

    override fun onStart() {
        super.onStart()
        bound = runCatching {
            bindService(Intent().setComponent(PassengerFeed.SERVICE), connection, Context.BIND_AUTO_CREATE)
        }.onFailure { Log.w(TAG, "cannot bind to DiPlay", it) }.getOrDefault(false)
        if (!bound) Log.w(TAG, "DiPlay's feed is not available")
        main.removeCallbacks(tick)
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        send(Message.obtain(null, PassengerFeed.MSG_UNREGISTER).apply { replyTo = replies })
        if (bound) runCatching { unbindService(connection) }
        bound = false
        service = null
        super.onStop()
    }

    override fun onDestroy() {
        page.artwork = null
        artwork?.recycle()
        artwork = null
        super.onDestroy()
    }

    private fun show(state: PassengerFeed.State) {
        page.session = state.session
        page.album = state.album
        page.appName = state.appName
        page.queueIndex = state.queueIndex
        page.queueCount = state.queueCount
        page.artwork = artwork
        page.card = state.card
    }

    private fun send(message: Message) {
        try {
            service?.send(message)
        } catch (_: RemoteException) {
            service = null
        }
    }

    private fun act(action: Int) = send(Message.obtain(null, PassengerFeed.MSG_ACTION, action, 0))

    private inner class Actions : PassengerNowPlayingView.Actions {
        override fun previous() = act(PassengerFeed.ACTION_PREVIOUS)
        override fun playPause() = act(PassengerFeed.ACTION_PLAY_PAUSE)
        override fun next() = act(PassengerFeed.ACTION_NEXT)
        override fun answer() = act(PassengerFeed.ACTION_ANSWER)
        override fun endCall() = act(PassengerFeed.ACTION_END)
    }

    private companion object {
        const val TAG = "DiPlayMusic"
    }
}
