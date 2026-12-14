package com.shilapi.xcertplay.hud

import android.view.KeyEvent
import com.shilapi.xcertplay.airplay.CarPlayMediaButton

/**
 * Steering-wheel keys on ECARX head units (Geely Monjaro KX11 and relatives) during CarPlay.
 *
 * ECARX's key service (ecarx.xsf.inputservice) does not hand media keys to the media session. It sends
 * each press as an implicit [ACTION_MEDIA_BUTTON] broadcast (category DEFAULT, the key event in
 * [EXTRA_KEY_EVENT], a down then an up) to Geely's own media apps, so DiPlay's session never sees them.
 * The call key arrives only as [ACTION_ECARX_CALL_KEY], once per press, after release, with
 * [EXTRA_ECARX_KEY_ACTION_TYPE] [ECARX_SHORT_PRESS] or [ECARX_LONG_PRESS].
 *
 * Outside a CarPlay session every key is left to the car.
 */
object EcarxWheelKeyPolicy {
    const val ECARX_INPUT_SERVICE_PACKAGE = "ecarx.xsf.inputservice"

    const val ACTION_MEDIA_BUTTON = "android.intent.action.MEDIA_BUTTON"
    const val EXTRA_KEY_EVENT = "android.intent.extra.KEY_EVENT"
    const val ACTION_ECARX_CALL_KEY = "ecarx.intent.action.ECARX_KEY_RCALL_EVENT"
    /**
     * The wheel's voice key, once per press after release. Ordered: Geely's voice assistant
     * (com.ecarx.xiaoka, receiver priority 10) starts listening on it unless an earlier receiver aborts it.
     */
    const val ACTION_ECARX_VOICE_KEY = "ecarx.intent.action.ECARX_KEY_RVOICEASSIST_EVENT"
    /** Ahead of Geely's voice assistant (10) so a CarPlay press can open Siri instead. */
    const val RECEIVER_PRIORITY = 100
    const val EXTRA_ECARX_KEY_ACTION_TYPE = "ecarx.extra.ECARX_KEY_ACTION_TYPE"
    const val ECARX_SHORT_PRESS = 0
    const val ECARX_LONG_PRESS = 1

    /**
     * Geely's driver-cluster menu (com.ecarx.dimmenu). While it shows one of its own pages on the
     * cluster, the wheel's keys move and select in that menu. ECARX's key service then sends them to
     * the menu instead of to media, but it re-reads the menu's page only when the menu key is pressed,
     * so a stale page can still turn a selection into a track change. DiPlay asks the menu itself.
     */
    const val DIM_MENU_PACKAGE = "com.ecarx.dimmenu"
    const val ACTION_DIM_SERVICE = "android.intent.action.START_DIM_SERVICE"
    const val CATEGORY_DIM = "android.intent.category.DIM"
    const val DIM_SERVICE_DESCRIPTOR = "com.ecarx.dimmenu.IExternalService"
    /** `int getTabIndex()`, the first method of [DIM_SERVICE_DESCRIPTOR]. */
    const val DIM_GET_TAB_INDEX = android.os.IBinder.FIRST_CALL_TRANSACTION

    /** Whether the cluster page [tab] is one of the menu's own, which owns the wheel (ECARX: 1 and 2). */
    fun clusterMenuHasWheel(tab: Int?): Boolean = tab == 1 || tab == 2

    sealed class Action {
        data object Pass : Action()
        /** Handled; nothing to send (the release of a press already acted on, or a key with no use now). */
        data object Consume : Action()
        data class Media(val button: Int) : Action()
        data object Answer : Action()
        data object End : Action()
        data object Siri : Action()

        /** Whether the car's own receivers must not also act on the key (Geely's assistant or phone). */
        val keepsFromCar: Boolean get() = this == Answer || this == End || this == Siri
    }

    /**
     * ECARX's voice key during CarPlay: a short press opens Siri, as the voice key does in native CarPlay.
     * A long press stays with Geely's voice assistant, so the driver can still reach it, and so does any
     * press during a CarPlay call.
     */
    fun onVoiceKey(actionType: Int, session: Boolean, call: CarPlayCallCard?): Action =
        if (session && call == null && actionType == ECARX_SHORT_PRESS) Action.Siri else Action.Pass

    /**
     * A media key from ECARX's broadcast. A press acts once, on its first down; ECARX sends every tap as
     * a down/up pair.
     *
     * With [carBluetoothAudio] ("CarPlay audio over the car's Bluetooth") the car's own AVRCP control
     * already drives the iPhone's music, so outside a call the media keys stay with the car, as on the
     * DesaySV Geely head unit ([com.shilapi.xcertplay.network.GeelyHeadUnit]).
     *
     * During a CarPlay call the media keys have no track to change. While a call rings, next and
     * play/pause answer and previous declines, as on wheels with no call key (#272). A connected call
     * is left alone so a stray press cannot hang up.
     *
     * With [clusterMenuOpen] the driver is moving through Geely's cluster menu, so outside a call the
     * key is the menu's and the music is left alone. A call still comes first, as in ECARX's own order.
     */
    fun onMediaKey(
        keyCode: Int,
        down: Boolean,
        repeatCount: Int,
        session: Boolean,
        call: CarPlayCallCard?,
        carBluetoothAudio: Boolean = false,
        clusterMenuOpen: Boolean = false,
    ): Action {
        if (!session) return Action.Pass
        val button = CarPlayMediaButton.forKeyCode(keyCode) ?: return Action.Pass
        if (call == null && (carBluetoothAudio || clusterMenuOpen)) return Action.Pass
        if (!down || repeatCount != 0) return Action.Consume
        if (call == null) return Action.Media(button)
        if (call.phase != CarPlayCallCard.Phase.RINGING) return Action.Consume
        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> Action.End
            KeyEvent.KEYCODE_MEDIA_NEXT -> Action.Answer
            else -> if (button == CarPlayMediaButton.PLAY_PAUSE) Action.Answer else Action.Consume
        }
    }

    /**
     * ECARX's call key during a CarPlay call: a short press answers a ringing call, a long press declines
     * it, and either press ends a call that is dialling or connected.
     */
    fun onCallKey(actionType: Int, session: Boolean, call: CarPlayCallCard?): Action {
        if (!session || call == null) return Action.Pass
        if (actionType != ECARX_SHORT_PRESS && actionType != ECARX_LONG_PRESS) return Action.Pass
        return if (call.phase == CarPlayCallCard.Phase.RINGING && actionType == ECARX_SHORT_PRESS) Action.Answer
        else Action.End
    }
}
