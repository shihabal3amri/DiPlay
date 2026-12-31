package com.shilapi.xcertplay.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class UpdateSecurityMockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateSecurityMock.ACTION) return
        val mode = intent.getStringExtra(UpdateSecurityMock.EXTRA_MODE)
        val saved = UpdateSecurityMock.setMode(context, mode)
        Log.i(
            "DiPlay-Update",
            if (saved) "security mock mode=${mode ?: "missing"}" else "rejected security mock mode=$mode",
        )
    }
}
