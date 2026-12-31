package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.content.Context
import android.os.SystemClock
import com.shilapi.xcertplay.pioneer.PioneerRootSession
import org.json.JSONObject

/** Requests are never replayed after submission: the shared root owns execution and cancellation. */
internal object HotspotRootWorker {
    fun execute(context: Context, payload: JSONObject, current: () -> Boolean): JSONObject {
        val deadline = SystemClock.elapsedRealtime() + 180_000
        while (true) {
            try {
                return PioneerRootSession.request(context, "HOTSPOT", payload, 180_000, current)
            } catch (busy: IllegalStateException) {
                if (busy.message?.contains("HOTSPOT_BUSY") != true) throw busy
                if (!current()) throw java.io.InterruptedIOException("Hotspot operation cancelled while busy")
                if (SystemClock.elapsedRealtime() >= deadline) throw busy
                SystemClock.sleep(100)
            }
        }
    }
}
