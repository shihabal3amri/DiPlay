package com.shilapi.xcertplay.vehicle.runtime

import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.vehicle.api.VehicleMediaInput

/** Only explicit playback commands from the vehicle bridge are controlled by this setting. */
internal object VehicleMediaCommandPolicy {
    fun isVehiclePlayback(index: Int, source: String): Boolean =
        source == VehicleMediaInput.Source.COMPANION.id &&
            (index == CarPlayMediaButton.PLAY || index == CarPlayMediaButton.PAUSE)

}
