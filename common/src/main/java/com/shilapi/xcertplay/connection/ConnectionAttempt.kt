package com.shilapi.xcertplay.connection

import android.content.Context
import com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig
import com.shilapi.xcertplay.orchestration.CarPlayTransport
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.orchestration.progress.ConnectionChannel
import com.shilapi.xcertplay.orchestration.progress.ConnectionProgress
import com.shilapi.xcertplay.pioneer.PioneerLwipRuntime
import com.shilapi.xcertplay.pioneer.PioneerWiredBackend

/** Group retries of the same transport for the current session's diagnostic snapshot. */
internal fun CarPlayRuntimeConfig.newConnectionAttempt(
    context: Context,
    previous: ConnectionProgress?,
): ConnectionProgress {
    val wireless = transport == CarPlayTransport.WIRELESS
    val channel = when {
        wireless && wirelessHotspotMode == WirelessHotspotMode.PIONEER_VEHICLE -> ConnectionChannel.PIONEER_WIRELESS
        wireless -> ConnectionChannel.WIRELESS
        optimizedLwipEnabled || PioneerLwipRuntime.enabled(context) -> ConnectionChannel.LWIP
        wiredBackend == PioneerWiredBackend.Mode.VPN -> ConnectionChannel.VPN
        else -> ConnectionChannel.FRAMEWORK
    }
    val mode = if (wireless) wirelessHotspotMode else wiredBackend
    val profile = "$channel-$mode-$mfiTarget"
    val retry = previous?.takeIf { !it.hasRendered && it.profile == profile }
    return ConnectionProgress(
        profile = profile,
        wireless = wireless,
        attempt = (retry?.attempt ?: 0) + 1,
        overallStartedMillis = retry?.overallStartedMillis ?: ConnectionProgress.monotonicMillis(),
        channel = channel,
    )
}
