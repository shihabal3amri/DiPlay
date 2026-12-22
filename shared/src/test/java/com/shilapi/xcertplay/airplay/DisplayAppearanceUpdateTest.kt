package com.shilapi.xcertplay.airplay

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #1445: with the experimental switch on, each declared display's UI and map appearance follows every
 * setNightMode, on the event channel, as CarPlaySDK's per-display appearance updates.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class DisplayAppearanceUpdateTest {
    private val logs = CopyOnWriteArrayList<String>()

    private fun session(
        updates: Boolean = true,
        declare: Boolean = true,
        cluster: Boolean = true,
    ): AirPlaySession = AirPlaySession(
        socket = Socket(),
        config = AirPlayConfig(deviceName = "test", deviceId = "02:00:00:00:00:02", btMac = "02:00:00:00:00:01",
            sourceVersion = "1", main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
            cluster = if (cluster) AirPlayDisplayConfig(widthPixels = 1600, heightPixels = 600) else null,
            declareAutomaticAppearance = declare, displayAppearanceUpdates = updates),
        identity = AirPlayIdentity.generate(), pairings = PairingStore(), mfi = null,
        listener = object : AirPlaySessionListener {
            override fun onDebugLog(message: String) { logs += message }
        },
        media = object : AirPlayMediaHandler {},
    )

    private class EventSocket : Socket() {
        val bytes = ByteArrayOutputStream()
        override fun getOutputStream(): OutputStream = bytes
    }

    private fun eventReady(session: AirPlaySession): EventSocket {
        val event = EventSocket()
        for ((name, value) in listOf("eventSocket" to event, "eventCipher" to ControlCipher(ByteArray(32), ByteArray(32)))) {
            session.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(session, value)
        }
        return event
    }

    /** The iPhone's side of the event channel: its read counter runs on across calls, as the session's write counter does. */
    private val iphone = ControlCipher(ByteArray(32), ByteArray(32))

    /** The commands written since the last call. */
    @Suppress("UNCHECKED_CAST")
    private fun commands(event: EventSocket): List<Map<String, Any?>> {
        val plaintext = iphone.decrypt(event.bytes.toByteArray()).data
        event.bytes.reset()
        return RtspMessage.parseMessages(plaintext).messages.map { BplistCodec.decode(it.body) as Map<String, Any?> }
    }

    private fun Map<String, Any?>.param(name: String): Any? = (this["params"] as Map<*, *>)[name]

    private fun Map<String, Any?>.int(name: String): Int = (param(name) as Number).toInt()

    @Test fun eachDisplaysUiAndMapFollowTheNightModeAfterSetNightMode() {
        val session = session()
        try {
            val event = eventReady(session)
            assertTrue(session.setNightMode(true))
            val night = commands(event)
            assertEquals(
                listOf("setNightMode", "uiAppearanceUpdate", "mapAppearanceUpdate", "uiAppearanceUpdate", "mapAppearanceUpdate"),
                night.map { it["type"] },
            )
            assertEquals(true, night[0].param("nightMode"))
            val updates = night.drop(1)
            assertEquals(
                listOf(AirPlayInfoPlist.MAIN_UUID, AirPlayInfoPlist.MAIN_UUID, AirPlayInfoPlist.ALT_UUID, AirPlayInfoPlist.ALT_UUID),
                updates.map { it.param("uuid") },
            )
            assertEquals(listOf(1, 1, 1, 1), updates.map { it.int("appearanceMode") })
            assertEquals(listOf(0, 0, 0, 0), updates.map { it.int("appearanceSetting") })
            assertTrue(logs.toString(), logs.contains("airplay appearance updates mode=dark displays=main,cluster written=4/4"))

            assertTrue(session.setNightMode(false))
            val day = commands(event)
            assertEquals(5, day.size)
            assertEquals(false, day[0].param("nightMode"))
            assertEquals(listOf(0, 0, 0, 0), day.drop(1).map { it.int("appearanceMode") })
        } finally { session.close() }
    }

    @Test fun withoutAClusterOnlyTheMainDisplayIsUpdated() {
        val session = session(cluster = false)
        try {
            val event = eventReady(session)
            assertTrue(session.setNightMode(true))
            val sent = commands(event)
            assertEquals(listOf("setNightMode", "uiAppearanceUpdate", "mapAppearanceUpdate"), sent.map { it["type"] })
            assertEquals(listOf(AirPlayInfoPlist.MAIN_UUID, AirPlayInfoPlist.MAIN_UUID), sent.drop(1).map { it.param("uuid") })
            assertTrue(logs.toString(), logs.contains("airplay appearance updates mode=dark displays=main written=2/2"))
        } finally { session.close() }
    }

    /** Off, the event channel carries exactly what every earlier release sent. */
    @Test fun offOnlySetNightModeIsSent() {
        val session = session(updates = false)
        try {
            val event = eventReady(session)
            assertTrue(session.setNightMode(true))
            assertEquals(listOf("setNightMode"), commands(event).map { it["type"] })
            assertTrue(logs.toString(), logs.none { it.startsWith("airplay appearance updates") })
        } finally { session.close() }
    }

    /** No display declares an appearance when the declaration is off, so there is nothing to update. */
    @Test fun withTheDeclarationOffOnlySetNightModeIsSent() {
        val session = session(declare = false)
        try {
            val event = eventReady(session)
            assertTrue(session.setNightMode(true))
            assertEquals(listOf("setNightMode"), commands(event).map { it["type"] })
        } finally { session.close() }
    }

    @Test fun aNightModeSetBeforeTheEventChannelIsReadyIsSentWithItsUpdatesOnceItIs() {
        val session = session()
        try {
            assertFalse(session.setNightMode(true)) // No event connection yet.
            val event = eventReady(session)
            val sendPending = session.javaClass.getDeclaredMethod("sendPendingNightModeLocked").apply { isAccessible = true }
            assertTrue(sendPending.invoke(session) as Boolean)
            assertEquals(
                listOf("setNightMode", "uiAppearanceUpdate", "mapAppearanceUpdate", "uiAppearanceUpdate", "mapAppearanceUpdate"),
                commands(event).map { it["type"] },
            )
            assertTrue("nothing is pending once all of it was written", sendPending.invoke(session) as Boolean)
            assertEquals(0, event.bytes.size())
        } finally { session.close() }
    }
}
