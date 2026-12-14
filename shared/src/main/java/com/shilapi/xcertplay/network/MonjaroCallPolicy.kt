package com.shilapi.xcertplay.network

/**
 * Transport policy for the KX11 phone stream.
 *
 * The stock KX11 receiver negotiates a call at the vocoder's own PCM rate when it is
 * wired.  Over Wi-Fi that same PCM-only offer makes iOS keep the call audio on the
 * phone, so wireless must retain the normal Opus offer.  An explicit user choice
 * always wins over the vehicle default.
 */
object MonjaroCallPolicy {
    fun callAtCallRate(
        wireless: Boolean,
        monjaroKx11: Boolean,
        explicitChoice: Boolean,
        savedChoice: Boolean,
    ): Boolean = if (explicitChoice) savedChoice else monjaroKx11 && !wireless
}
