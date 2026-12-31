package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure

/** Synchronous assertion of the single readiness predicate. Never drives the OEM state machine. */
internal object PioneerBluetoothLink {
    fun requireConnected(adapter: PioneerAdapter, device: PairedDevice) {
        if(PioneerBluetoothReadiness.isReady(adapter,device))return
        throw WirelessStartupException(WirelessStartupFailure.BLUETOOTH_NOT_CONNECTED,
            "蓝牙未连接，请连接后重试")
    }
}
