package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

object PioneerFieldSerialDiagnostics {
    fun read(context: Context, cancelled: AtomicBoolean): String {
        check(com.shilapi.xcertplay.pioneer.PioneerDebugRuntime.automaticStartEnabled(context))
        check(PioneerVehicleWireless.supported() && !com.shilapi.xcertplay.pioneer.PioneerWiredSession.active)
        val snapshot = PioneerCallbackRepair(context, cancelled, {}).audit()
        return buildString {
            appendLine("status=${snapshot.status} registered=${snapshot.registered}")
            for (port in snapshot.ports) {
                appendLine("index=${port.index} cached=${port.cached} lower=${port.lowerStatus} connected=${port.connected}")
            }
        }
    }

}
