package com.shilapi.xcertplay.media

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.shilapi.xcertplay.compat.HiddenApiExemptions
import com.shilapi.xcertplay.network.MonjaroHeadUnit

/**
 * A CarPlay call on the Geely Monjaro KX11 the way factory CarPlay runs one.
 *
 * Factory CarPlay (ts-carplay-adapter, AudioAdapter.initPhoneRequest) first takes transient audio focus with
 * ECARX's `CP_PHONE_FACETIME_WIRELESS` attributes; that puts the car in its CarPlay phone state. It then plays
 * the call with `CP_PHONE_FB_WIRELESS` (usage 51, content type 36 at 48 kHz, libCarPlayPlatformMedia) and records
 * with the car's CarPlay call microphone ([EcarxCallMicrophone]). Without the focus, the car kept its call path
 * closed (no sound either way) and its call microphone treated the driver's voice as noise (speech only 8 dB over
 * the background, against 25 dB on Android's recognition source).
 *
 * Usages as the KX11's AudioAttributes names them (51 `USAGE_CP_PHONE_FB_WIRELESS`, 53
 * `USAGE_CP_PHONE_FACETIME_WIRELESS`). Android 9 rejects them in the public builder, so they are set on the built
 * attributes. Only calls use them: CarPlay's media usage made the car's multimedia app expect factory CarPlay
 * to be connected, and it fought DiPlay for the audio.
 */
object EcarxCarPlayCall {
    private const val TAG = "xcertplay-usb"
    private const val USAGE_PHONE_FB_WIRELESS = 51
    private const val USAGE_PHONE_FACETIME_WIRELESS = 53
    private const val CONTENT_PHONE_WIRELESS = 36

    /** [microphoneSource] value for factory CarPlay's own call microphone recipe. */
    const val FACTORY_MICROPHONE = 0

    /**
     * The call microphone source on the Monjaro: [FACTORY_MICROPHONE], factory CarPlay's recipe (AAudio device
     * 1 with ECARX's preset for the call rate, see [EcarxCallMicrophone.factoryCallPreset]). The private
     * preference `monjaro_call_mic_source` can force another source for tests. Set by the host when CarPlay starts.
     */
    @Volatile var microphoneSource: Int = FACTORY_MICROPHONE

    fun enabled(): Boolean = MonjaroHeadUnit.detected && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    private val fields by lazy {
        runCatching {
            HiddenApiExemptions.add(arrayOf("Landroid/media/AudioAttributes;->mUsage:I", "Landroid/media/AudioAttributes;->mContentType:I"))
            val usage = AudioAttributes::class.java.getDeclaredField("mUsage").apply { isAccessible = true }
            val content = AudioAttributes::class.java.getDeclaredField("mContentType").apply { isAccessible = true }
            usage to content
        }.onFailure { Log.w(TAG, "ECARX CarPlay call usages unavailable", it) }.getOrNull()
    }

    private fun attributes(usage: Int, content: Int): AudioAttributes? {
        val (usageField, contentField) = fields ?: return null
        val built = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        return runCatching {
            usageField.setInt(built, usage)
            contentField.setInt(built, content)
            built.takeIf { it.usage == usage }
        }.getOrNull()
    }

    /**
     * Factory CarPlay's wireless call playback usage and content type for a call rate (setPhoneUsage in
     * libCarPlayPlatformMedia.so): 8 kHz 45/30, 16 kHz 47/32, 32 kHz 49/34, 48 kHz 51/36. The car runs its
     * call processing for the matching rate, so a 16 kHz call must not play as the 48 kHz phone stream.
     */
    internal fun factoryPlayback(callRate: Int): Pair<Int, Int> = when (callRate) {
        8_000 -> 45 to 30
        16_000 -> 47 to 32
        32_000 -> 49 to 34
        else -> USAGE_PHONE_FB_WIRELESS to CONTENT_PHONE_WIRELESS
    }

    /** The call track's attributes on this car for a call at [callRate], or null to keep the generic ones. */
    internal fun playbackAttributes(callRate: Int): AudioAttributes? =
        if (enabled()) factoryPlayback(callRate).let { (usage, content) -> attributes(usage, content) } else null

    private var focus: AudioFocusRequest? = null

    /** Puts the car in its CarPlay phone state for a call, as factory CarPlay does; no-op elsewhere. */
    @Synchronized
    fun begin(manager: AudioManager?) {
        if (!enabled() || manager == null || focus != null) return
        val attrs = attributes(USAGE_PHONE_FACETIME_WIRELESS, CONTENT_PHONE_WIRELESS) ?: return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { change -> Log.i(TAG, "Audio: car CarPlay phone focus change=$change") }
            .build()
        val result = runCatching { manager.requestAudioFocus(request) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = request
        Log.i(TAG, "Audio: car CarPlay phone focus requested result=$result")
    }

    /** Gives the car's phone state back when the call's microphone stops. */
    @Synchronized
    fun end(manager: AudioManager?) {
        val request = focus ?: return
        focus = null
        runCatching { manager?.abandonAudioFocusRequest(request) }
        Log.i(TAG, "Audio: car CarPlay phone focus released")
    }
}
