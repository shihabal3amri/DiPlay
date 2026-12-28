package com.shilapi.xcertplay.network

import android.os.Build
import android.os.ResultReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks [CarHotspotStartMain.supported] against the platform's own classes, which the helper reaches by reflection. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class CarHotspotStartSupportTest {
    @Test
    @Config(sdk = [25, 26, 27, 28, 29])
    fun connectivityStartIsSupportedOnlyWhereItTakesTheCallerPackage() {
        val methods = Class.forName("android.net.IConnectivityManager").methods
        val start = methods.any {
            it.name == "startTethering" && it.parameterTypes.contentEquals(arrayOf(
                Int::class.javaPrimitiveType, ResultReceiver::class.java, Boolean::class.javaPrimitiveType, String::class.java))
        }
        val stop = methods.any {
            it.name == "stopTethering" && it.parameterTypes.contentEquals(arrayOf(
                Int::class.javaPrimitiveType, String::class.java))
        }
        assertEquals("Android ${Build.VERSION.SDK_INT}", start, CarHotspotStartMain.supported())
        assertEquals("Android ${Build.VERSION.SDK_INT} stop", start, stop)
    }

    @Test
    @Config(sdk = [30, 33])
    fun tetheringManagerServesAndroid11AndLater() {
        val managerType = Class.forName("android.net.TetheringManager")
        assertNotNull(Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
            .getConstructor(Int::class.javaPrimitiveType))
        assertNotNull(managerType.getMethod("stopTethering", Int::class.javaPrimitiveType))
        assertEquals(true, CarHotspotStartMain.supported())
    }

    @Test
    fun stopCommandAppendsStopSubcommand() {
        assertEquals(
            "${CarHotspotStartMain.command("/data/app/diplay/base.apk")} stop",
            CarHotspotStartMain.stopCommand("/data/app/diplay/base.apk"),
        )
    }
}
