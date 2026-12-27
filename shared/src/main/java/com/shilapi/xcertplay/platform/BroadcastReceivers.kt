package com.shilapi.xcertplay.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler

/**
 * Shared runtime BroadcastReceiver registration handling Android 13+'s explicit
 * export flags without duplicating SDK-version checks across modules.
 */
object BroadcastReceivers {
    fun register(
        context: Context,
        receiver: BroadcastReceiver,
        filter: IntentFilter,
        exported: Boolean,
        permission: String? = null,
        handler: Handler? = null,
    ): Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val flags = if (exported) Context.RECEIVER_EXPORTED else Context.RECEIVER_NOT_EXPORTED
        if (permission != null || handler != null) {
            context.registerReceiver(receiver, filter, permission, handler, flags)
        } else {
            context.registerReceiver(receiver, filter, flags)
        }
    } else {
        @Suppress("DEPRECATION")
        if (permission != null || handler != null) {
            context.registerReceiver(receiver, filter, permission, handler)
        } else {
            context.registerReceiver(receiver, filter)
        }
    }
}
