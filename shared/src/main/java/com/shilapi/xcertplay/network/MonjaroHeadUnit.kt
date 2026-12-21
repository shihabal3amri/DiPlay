package com.shilapi.xcertplay.network

import android.os.Build

/** Narrow KX11 gate for defaults validated on the Monjaro test car. */
object MonjaroHeadUnit {
    const val TESTED_FINGERPRINT = "qti/kx11_high/kx11_high:9/20.24.10.23024.51631/811:userdebug/test-keys"
    fun matches(product: String?, model: String?): Boolean =
        product.equals("kx11_high", ignoreCase = true) &&
            model.equals("kx11", ignoreCase = true)

    val detected: Boolean get() = matches(Build.PRODUCT, Build.MODEL)
}
