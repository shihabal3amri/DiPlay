package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import com.shilapi.xcertplay.hud.BydNavigationOutputs
import com.shilapi.xcertplay.hud.EcarxWheelKeyPolicy
import com.shilapi.xcertplay.orchestration.CarPlayController

/**
 * Steering-wheel media and call keys on ECARX head units (Geely Monjaro KX11), see [EcarxWheelKeyPolicy].
 *
 * ECARX's key service broadcasts the wheel's keys instead of giving them to the media session, so
 * DiPlay listens for the same broadcasts as Geely's own media apps while a CarPlay session runs.
 * Media keys go to the iPhone through [CarPlayMediaKeys.onExternalMediaKey]; the call key answers,
 * declines or ends a CarPlay call; a short press of the voice key opens Siri instead of Geely's assistant.
 * While Geely's cluster menu shows one of its pages, the media keys are left to that menu.
 *
 * The DesaySV Geely head unit has its own route ([GeelyWheelKeys]). Silently does nothing on a head
 * unit without ECARX's key service.
 */
internal object EcarxWheelKeys {
    private const val TAG = "DiPlay-EcarxWheel"
    // Held by ECARX's key service (system uid), so no other app can press the wheel for the driver.
    private const val SENDER_PERMISSION = "android.permission.INJECT_EVENTS"

    private var appContext: Context? = null
    private var controller: CarPlayController? = null
    private var receiver: BroadcastReceiver? = null
    @Volatile private var clusterMenu: IBinder? = null
    private var clusterMenuBound = false

    private val clusterMenuConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            clusterMenu = service
            note("cluster menu connected tab=${clusterTab()}")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            // The menu is persistent; the system reconnects this binding when it restarts.
            clusterMenu = null
        }
    }

    /** Listens while [next]'s CarPlay connection is attached; safe to call repeatedly. */
    @Synchronized
    fun start(context: Context, next: CarPlayController) {
        controller = next
        if (receiver != null) return
        val app = context.applicationContext
        if (!hasEcarxKeyService(app)) return
        val registered = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onBroadcast(this, context, intent)
        }
        val filter = IntentFilter().apply {
            addAction(EcarxWheelKeyPolicy.ACTION_MEDIA_BUTTON)
            addAction(EcarxWheelKeyPolicy.ACTION_ECARX_CALL_KEY)
            addAction(EcarxWheelKeyPolicy.ACTION_ECARX_VOICE_KEY)
            // ECARX adds this category; a filter without it would not match.
            addCategory(Intent.CATEGORY_DEFAULT)
            // The call and voice keys are ordered broadcasts: go before Geely's assistant and phone.
            priority = EcarxWheelKeyPolicy.RECEIVER_PRIORITY
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                app.registerReceiver(registered, filter, SENDER_PERMISSION, null, Context.RECEIVER_EXPORTED)
            } else {
                app.registerReceiver(registered, filter, SENDER_PERMISSION, null)
            }
        }.onSuccess {
            appContext = app
            receiver = registered
            note("listening for ECARX wheel keys")
            bindClusterMenu(app)
        }.onFailure { Log.w(TAG, "ECARX wheel key broadcasts unavailable", it) }
    }

    /** Stops listening when [expected]'s connection ends; a newer controller is left alone. */
    @Synchronized
    fun stop(expected: CarPlayController?) {
        if (expected == null || controller !== expected) return
        controller = null
        receiver?.let { registered -> runCatching { appContext?.unregisterReceiver(registered) } }
        receiver = null
        if (clusterMenuBound) runCatching { appContext?.unbindService(clusterMenuConnection) }
        clusterMenuBound = false
        clusterMenu = null
    }

    private fun bindClusterMenu(context: Context) {
        val intent = Intent(EcarxWheelKeyPolicy.ACTION_DIM_SERVICE)
            .addCategory(EcarxWheelKeyPolicy.CATEGORY_DIM)
            .setPackage(EcarxWheelKeyPolicy.DIM_MENU_PACKAGE)
        clusterMenuBound = runCatching { context.bindService(intent, clusterMenuConnection, Context.BIND_AUTO_CREATE) }
            .getOrDefault(false)
        if (!clusterMenuBound) note("cluster menu unavailable; media keys always go to CarPlay")
    }

    /** The cluster page Geely's menu shows now, or null when the menu cannot be asked. */
    private fun clusterTab(): Int? {
        val binder = clusterMenu ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(EcarxWheelKeyPolicy.DIM_SERVICE_DESCRIPTOR)
            if (!binder.transact(EcarxWheelKeyPolicy.DIM_GET_TAB_INDEX, data, reply, 0)) return null
            reply.readException()
            reply.readInt()
        } catch (e: Exception) {
            Log.w(TAG, "cluster menu tab unavailable", e)
            null
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private fun onBroadcast(receiver: BroadcastReceiver, context: Context, intent: Intent) {
        val active = synchronized(this) { controller } ?: return
        val session = active.activeAirPlaySessionToken() != null
        val call = BydNavigationOutputs.carPlayCall()
        val action = when (intent.action) {
            EcarxWheelKeyPolicy.ACTION_MEDIA_BUTTON -> {
                val event = IntentCompat.getParcelableExtra(intent, EcarxWheelKeyPolicy.EXTRA_KEY_EVENT, KeyEvent::class.java)
                    ?: return
                // Ask the menu only for a fresh press outside a call: that is the one case it changes.
                val tab = if (call == null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    clusterTab()
                } else {
                    null
                }
                EcarxWheelKeyPolicy.onMediaKey(
                    event.keyCode,
                    down = event.action == KeyEvent.ACTION_DOWN,
                    repeatCount = event.repeatCount,
                    session = session,
                    call = call,
                    carBluetoothAudio = AirPlayPersistence.loadCarBluetoothAudio(context),
                    clusterMenuOpen = EcarxWheelKeyPolicy.clusterMenuHasWheel(tab),
                ).also {
                    if (it != EcarxWheelKeyPolicy.Action.Consume) note("media key ${event.keyCode} tab=$tab -> $it")
                }
            }
            EcarxWheelKeyPolicy.ACTION_ECARX_CALL_KEY -> {
                val type = intent.getIntExtra(EcarxWheelKeyPolicy.EXTRA_ECARX_KEY_ACTION_TYPE, -1)
                EcarxWheelKeyPolicy.onCallKey(type, session, call).also { note("call key type=$type -> $it") }
            }
            EcarxWheelKeyPolicy.ACTION_ECARX_VOICE_KEY -> {
                val type = intent.getIntExtra(EcarxWheelKeyPolicy.EXTRA_ECARX_KEY_ACTION_TYPE, -1)
                EcarxWheelKeyPolicy.onVoiceKey(type, session, call).also { note("voice key type=$type -> $it") }
            }
            else -> return
        }
        when (action) {
            EcarxWheelKeyPolicy.Action.Pass, EcarxWheelKeyPolicy.Action.Consume -> Unit
            is EcarxWheelKeyPolicy.Action.Media -> CarPlayMediaKeys.onExternalMediaKey(action.button)
            EcarxWheelKeyPolicy.Action.Answer -> note("answer CarPlay call sent=${active.answerCall()}")
            EcarxWheelKeyPolicy.Action.End -> note("end CarPlay call sent=${active.endCall()}")
            EcarxWheelKeyPolicy.Action.Siri -> note("Siri requested=${CarPlayMediaKeys.onExternalSiriKey()}")
        }
        // Keep Geely's assistant and phone from acting on a key CarPlay used. Only ordered broadcasts
        // can be stopped; the media keys are not ordered and Geely's media center ignores them anyway.
        if (action.keepsFromCar && receiver.isOrderedBroadcast) receiver.abortBroadcast()
    }

    private fun hasEcarxKeyService(context: Context): Boolean = runCatching {
        context.packageManager.getApplicationInfo(EcarxWheelKeyPolicy.ECARX_INPUT_SERVICE_PACKAGE, 0)
    }.isSuccess

    private fun note(message: String) {
        Log.i(TAG, message)
        WheelKeyLog.note("ECARX $message")
    }
}
