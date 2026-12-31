package com.shilapi.xcertplay.pioneer

import android.content.ComponentName
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Handler
import android.os.Parcel
import android.os.SystemClock
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*
import org.robolectric.shadow.api.Shadow
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25], manifest = Config.NONE, shadows = [PioneerRootPlaybackGuardTest.Sessions::class,
    PioneerRootPlaybackGuardTest.Player::class, PioneerRootPlaybackGuardTest.Controls::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class PioneerRootPlaybackGuardTest {
    @Implements(MediaSessionManager::class)
    class Sessions {
        @Implementation fun getActiveSessions(component: ComponentName?): List<MediaController> = controllers
        @Implementation fun addOnActiveSessionsChangedListener(
            listener: MediaSessionManager.OnActiveSessionsChangedListener, component: ComponentName?, handler: Handler
        ) { check(active.add(listener)) }
        @Implementation fun removeOnActiveSessionsChangedListener(
            listener: MediaSessionManager.OnActiveSessionsChangedListener
        ) { active.remove(listener) }
    }

    @Implements(MediaController.TransportControls::class)
    class Controls {
        var pauses = 0
        @Implementation fun pause() { pauses++ }
    }

    @Implements(MediaController::class)
    class Player {
        var owner = "com.tencent.wecarflow"
        var callback: MediaController.Callback? = null
        private val token = Parcel.obtain().let {
            try {
                it.writeStrongBinder(Binder().apply { attachInterface(null, "test.session") })
                it.setDataPosition(0)
                MediaSession.Token.CREATOR.createFromParcel(it)
            } finally { it.recycle() }
        }
        private val controls = Shadow.newInstanceOf(MediaController.TransportControls::class.java)
        val pauses get() = Shadow.extract<Controls>(controls).pauses
        var playing = true
        @Implementation fun getPackageName() = owner
        @Implementation fun getSessionToken(): MediaSession.Token = token
        @Implementation fun getTransportControls(): MediaController.TransportControls = controls
        @Implementation fun getPlaybackState(): PlaybackState = PlaybackState.Builder().setState(
            if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, 0L, 1f).build()
        @Implementation fun registerCallback(listener: MediaController.Callback, handler: Handler) { callback = listener }
        @Implementation fun unregisterCallback(listener: MediaController.Callback) { callback = null }
    }

    companion object {
        val controllers = mutableListOf<MediaController>()
        val active = mutableSetOf<MediaSessionManager.OnActiveSessionsChangedListener>()
    }
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var guard: PioneerRootPlaybackGuard
    private val first = UUID.randomUUID().toString()
    private val second = UUID.randomUUID().toString()
    private fun request(action: String, session: String = first) =
        JSONObject().put("action", action).put("session", session)

    @Before fun setup() {
        PioneerUsbPolicy.setMode(app, "ON")
        guard = PioneerRootPlaybackGuard(app, 10001)
    }
    @After fun cleanup() {
        guard.close()
        active.clear()
        controllers.clear()
        PioneerUsbPolicy.setMode(app, "AUTO")
    }
    @Test fun pausesOnlyFactoryMusicAndIgnoresCallbacksAfterRelease() {
        fun player(): Player {
            val controller = Shadow.newInstanceOf(MediaController::class.java)
            controllers.add(controller)
            return Shadow.extract(controller)
        }
        val radio = player().apply { owner = "other.player" }
        val factory = player()
        assertEquals(1, guard.handle(request("START")).getInt("sessions"))
        assertEquals(0, radio.pauses)
        assertEquals(1, factory.pauses)
        val callback = requireNotNull(factory.callback)
        callback.onPlaybackStateChanged(factory.getPlaybackState())
        assertEquals(1, factory.pauses)
        factory.playing = false
        callback.onPlaybackStateChanged(factory.getPlaybackState())
        factory.playing = true
        callback.onPlaybackStateChanged(factory.getPlaybackState())
        assertEquals(2, factory.pauses)
        guard.handle(request("RELEASE"))
        assertNull(factory.callback)
        callback.onPlaybackStateChanged(null)
        assertEquals(2, factory.pauses)
    }
    @Test fun replacementSurvivesOldReleaseAndRejectsLateRenewal() {
        assertTrue(guard.handle(request("START")).getBoolean("listening"))
        guard.handle(request("START", second))
        guard.handle(request("RELEASE"))
        assertEquals(1, active.size)
        assertThrows(IllegalStateException::class.java) { guard.handle(request("RENEW")) }
        assertTrue(guard.handle(request("RENEW", second)).getBoolean("listening"))
        guard.handle(request("RELEASE", second))
        assertTrue(active.isEmpty())
    }
    @Test fun expiredLeaseCannotBeResurrected() {
        guard.handle(request("START"))
        SystemClock.sleep(PioneerRootPlaybackGuard.LEASE_MS + 1)
        assertThrows(IllegalStateException::class.java) { guard.handle(request("RENEW")) }
    }
    @Test fun rejectsOtherUsersTargetsAndDisabledAdaptation() {
        assertThrows(IllegalArgumentException::class.java) {
            guard.handle(request("START").put("package", "other.player"))
        }
        assertThrows(IllegalStateException::class.java) {
            PioneerRootPlaybackGuard(app, 110001).handle(request("START"))
        }
        PioneerUsbPolicy.setMode(app, "OFF")
        assertThrows(IllegalStateException::class.java) { guard.handle(request("START")) }
        assertTrue(active.isEmpty())
    }
}
