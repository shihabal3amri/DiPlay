package com.shilapi.xcertplay.vehicle.adapters.pioneer

import android.content.Context
import android.os.SystemClock
import com.shilapi.xcertplay.pioneer.CamryAdaptation
import com.shilapi.xcertplay.pioneer.PioneerRootSession
import com.shilapi.xcertplay.vehicle.api.LocalPlaybackGuardClient
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** All calls, including renewal and release, are serialized on the media protection worker. */
internal class PioneerPlaybackGuardClient(
    private val context: Context,
    private val worker: ScheduledExecutorService,
    private val current: () -> Boolean,
    private val lost: () -> Unit,
    private val report: (String) -> Unit,
) : LocalPlaybackGuardClient {
    private val token = UUID.randomUUID().toString()
    private var renewal: ScheduledFuture<*>? = null
    private var previousStatus: String? = null
    private var started = false

    override fun acquire(): Boolean {
        check(!started)
        started = true
        if (!listen("START")) return false
        renewal = worker.scheduleWithFixedDelay({
            if (!current() || !listen("RENEW")) {
                lost()
                close()
            }
        }, RENEW_MS, RENEW_MS, TimeUnit.MILLISECONDS)
        return true
    }

    private fun listen(action: String): Boolean = runCatching {
        val response = request(action)
        check(response.getBoolean("listening"))
        val status = "sessions=${response.getInt("sessions")} pausesRequested=${response.getLong("pauses")}"
        if (previousStatus != status) report("Vehicle: WeCarFlow media listener $status")
        previousStatus = status
        true
    }.getOrElse {
        report("Vehicle: WeCarFlow media listener $action unavailable: ${it.message}")
        false
    }

    private fun request(action: String): JSONObject {
        val deadline = SystemClock.elapsedRealtime() + REQUEST_MS
        return PioneerRootSession.request(context, "PLAYBACK_GUARD",
            JSONObject().put("action", action).put("session", token), REQUEST_MS) {
            SystemClock.elapsedRealtime() < deadline &&
                (action == "RELEASE" || (current() && CamryAdaptation.enabled(context)))
        }
    }

    override fun close() {
        if (!started) return
        started = false
        renewal?.cancel(false)
        runCatching { request("RELEASE") }
            .onFailure { report("Vehicle: WeCarFlow release unconfirmed, lease will expire: ${it.message}") }
    }

    private companion object {
        const val REQUEST_MS = 3500L
        const val RENEW_MS = 5000L
    }
}
