package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

/** Keeps the Apple iAP2 serial bit isolated to the selected phone. */
internal object PioneerAppleSerialProfilePolicy {
    const val APPLE_SERIAL_BIT = 0x80

    fun hasAppleSerial(profile: Int): Boolean = profile and APPLE_SERIAL_BIT != 0

    /** Clear only 0x80; preserve HFP/A2DP and every other low bit. */
    fun withoutAppleSerial(profile: Int): Int = profile and 0x7F
}
