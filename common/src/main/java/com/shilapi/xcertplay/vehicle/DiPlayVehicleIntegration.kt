package com.shilapi.xcertplay.vehicle

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import com.shilapi.xcertplay.WheelZoomSettings
import com.shilapi.xcertplay.WheelKeyLog
import com.shilapi.xcertplay.inCall
import com.shilapi.xcertplay.pioneer.CamryAdaptation
import com.shilapi.xcertplay.pioneer.PioneerDebugRuntime
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.media.CarPlayNowPlaying
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.vehicle.api.MediaCommand
import com.shilapi.xcertplay.vehicle.api.NowPlayingSnapshot
import com.shilapi.xcertplay.vehicle.runtime.VehicleMediaRuntime

/** The application's only vehicle-extension assembly point. */
internal object DiPlayVehicleIntegration {
    /** One owner for both protection and source recovery; replacement retires both together. */
    private class Binding(
        val controller: CarPlayController,
        val runtime: VehicleMediaRuntime?,
        val voiceKey: CamryVoiceKey,
        private val recovery: com.shilapi.xcertplay.PioneerMediaSourceRecovery?,
    ) : java.io.Closeable {
        override fun close() {
            controller.vehicleSessionListener = null
            runtime?.close()
            recovery?.close()
        }
    }
    @Volatile private var binding: Binding? = null
    val ownsTrackKeys: Boolean get() = binding?.runtime?.hasActiveSession == true

    fun voiceKey(event: KeyEvent, assigned: Boolean): Boolean? =
        binding?.voiceKey?.onAndroid(event, assigned)

    @Synchronized
    fun attach(context: Context, next: CarPlayController) {
        if (binding?.controller === next) return
        binding?.close()
        binding = null
        val recovery = com.shilapi.xcertplay.PioneerMediaSourceRecovery.create(context, next)
        val app = context.applicationContext
        fun hasPhoneAudio() = com.shilapi.xcertplay.CarPlayBackgroundSession.snapshot()
            ?.takeIf { it.controller === next }?.sink?.hasTelephonyAudio() == true
        val voiceKey = CamryVoiceKey(
            session = next::activeSessionIdentity,
            enabled = {
                CamryAdaptation.enabled() && WheelZoomSettings.siriKey(app) &&
                    WheelZoomSettings.siriLongPressOnly(app) && !WheelZoomSettings.siriDoublePress(app)
            },
            calling = { inCall(app) || hasPhoneAudio() },
            request = next::requestSiri,
            report = { WheelKeyLog.note(it); Log.i("DiPlay-Vehicle", it) },
        )
        val extension = try {
            VehicleMediaRuntime.create(app, voiceKey::onPal, { input ->
                val command = input.command
                if (command == MediaCommand.PLAY && hasPhoneAudio() && com.shilapi.xcertplay.pioneer.PioneerAudioExperiments.current().blockCompanionPlay) {
                    PioneerDebugRuntime.log(app,
                        "Audio playback: companion PLAY ignored during telephony")
                    true
                } else next.sendMediaButton(when (command) {
                    MediaCommand.PLAY -> CarPlayMediaButton.PLAY
                    MediaCommand.PAUSE -> CarPlayMediaButton.PAUSE
                    MediaCommand.NEXT -> CarPlayMediaButton.NEXT
                    MediaCommand.PREVIOUS -> CarPlayMediaButton.PREVIOUS
                }, input.source.id)
            }, { message ->
                Log.e("DiPlay-Vehicle", message)
                PioneerDebugRuntime.log(app, message)
            })
        } catch (error: Throwable) {
            recovery?.close()
            throw error
        }
        binding = Binding(next, extension, voiceKey, recovery)
        next.vehicleSessionListener = extension?.let { selected ->
            { token, active ->
                selected.sessionChanged(token, active)
                if (active) selected.nowPlaying(snapshot(next.nowPlayingSnapshot()))
            }
        }
        next.activeSessionIdentity()?.let { next.vehicleSessionListener?.invoke(it, true) }
    }

    @Synchronized
    fun detach(expected: CarPlayController) {
        val current = binding?.takeIf { it.controller === expected } ?: return
        binding = null
        current.close()
    }

    @Synchronized
    fun nowPlaying(expected: CarPlayController, update: CarPlayNowPlaying) {
        binding?.takeIf { it.controller === expected }?.runtime?.nowPlaying(snapshot(update))
    }

    private fun snapshot(update: CarPlayNowPlaying) = NowPlayingSnapshot(
        title = update.title.orEmpty(), artist = update.artist.orEmpty(), album = update.album.orEmpty(),
        durationMillis = update.durationMillis?.coerceAtLeast(0) ?: 0,
        elapsedMillis = update.elapsedMillis?.coerceAtLeast(0) ?: 0, playing = update.playing,
        positionKnown = update.elapsedMillis != null,
    )
}
