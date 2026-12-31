package com.shilapi.xcertplay.pioneer

import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.Closeable
import java.util.UUID

/** One listener per root owner. Only the authenticated app can acquire or renew a session. */
internal class PioneerRootPlaybackGuard(private val context: Context, private val uid: Int) : Closeable {
    private var active: Watch? = null
    private val sessions by lazy {
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    }

    @Synchronized
    fun handle(payload: JSONObject): JSONObject {
        PioneerRootSessionHelper.checkTask()
        val token = payload.getString("session")
        require(payload.length() == 2 && UUID.fromString(token).toString() == token)
        val watch = active
        when (payload.getString("action")) {
            "RELEASE" -> if (watch?.token == token) close()
            "START", "RENEW" -> {
                // The root system context observes user 0. Never control another user's music.
                check(uid / 100000 == 0 && CamryAdaptation.enabled())
                if (payload.getString("action") == "START") {
                    close()
                    val next = Watch(token)
                    active = next
                    try {
                        next.start()
                        PioneerRootSessionHelper.checkTask()
                    } catch (failure: Exception) {
                        close()
                        throw failure
                    }
                } else {
                    check(watch != null && watch.token == token && watch.live())
                    watch.renew()
                }
            }
            else -> error("INVALID_PLAYBACK_ACTION")
        }
        val current = active?.takeIf { it.token == token }
        return JSONObject().put("listening", current != null)
            .put("sessions", current?.targets?.size ?: 0)
            .put("pauses", current?.pauses ?: 0)
    }

    @Synchronized
    override fun close() {
        val old = active ?: return
        active = null
        old.stop()
    }

    private inner class Watch(val token: String) {
        private val thread = HandlerThread("root-wecarflow-media").apply { start() }
        private val handler = Handler(thread.looper)
        val targets = mutableMapOf<MediaSession.Token, Target>()
        var pauses = 0L
        private var until = 0L
        private val expire = Runnable {
            synchronized(this@PioneerRootPlaybackGuard) {
                if (active === this && !live()) close()
            }
        }
        private val listener = MediaSessionManager.OnActiveSessionsChangedListener {
            event { refresh() }
        }

        fun live() = active === this && SystemClock.elapsedRealtime() < until

        fun renew() {
            until = SystemClock.elapsedRealtime() + LEASE_MS
            handler.removeCallbacks(expire)
            handler.postDelayed(expire, LEASE_MS)
        }

        fun start() {
            renew()
            sessions.addOnActiveSessionsChangedListener(listener, null, handler)
            refresh()
        }

        fun stop() {
            handler.removeCallbacksAndMessages(null)
            runCatching { sessions.removeOnActiveSessionsChangedListener(listener) }
            targets.values.forEach { it.detach() }
            targets.clear()
            thread.quitSafely()
        }

        private fun event(action: () -> Unit) = synchronized(this@PioneerRootPlaybackGuard) {
            if (live()) try {
                action()
            } catch (failure: Exception) {
                Log.w("DiPlayRoot", "WeCarFlow listener failed", failure)
                close()
            }
        }

        private fun refresh() {
            val current = sessions.getActiveSessions(null)
                .filter { it.packageName == PLAYER }.associateBy { it.sessionToken }
            for (key in targets.keys - current.keys) targets.remove(key)?.detach()
            for ((key, controller) in current) {
                if (key in targets) continue
                val target = Target(controller)
                targets[key] = target
                controller.registerCallback(target, handler)
                target.inspect()
            }
        }

        inner class Target(private val controller: MediaController) : MediaController.Callback() {
            private var requested = false
            override fun onPlaybackStateChanged(state: PlaybackState?) = event {
                if (targets[controller.sessionToken] === this) {
                    if (state?.state != PlaybackState.STATE_PLAYING) requested = false
                    inspect()
                }
            }
            override fun onSessionDestroyed() = event {
                if (targets[controller.sessionToken] === this) targets.remove(controller.sessionToken)?.detach()
            }
            fun inspect() {
                // Re-read instead of acting on a queued PLAYING callback after a pause.
                val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
                if (!playing) requested = false
                if (playing && !requested && live()) {
                    controller.transportControls.pause()
                    requested = true
                    pauses++
                }
            }
            fun detach() { runCatching { controller.unregisterCallback(this) } }
        }
    }

    companion object {
        private const val PLAYER = "com.tencent.wecarflow"
        const val LEASE_MS = 15_000L
    }
}
