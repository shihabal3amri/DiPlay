package com.shilapi.xcertplay.hud

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Synthetic CarPlay route frames for local testing when the iPhone and KX11 are unavailable.
 * The iAP2 route format does not identify Waze in the maneuver frame, so this verifies the
 * navigation path and renderer inputs, not Waze's entitlement or live app behavior.
 */
class MonjaroWazeHudFixtureTest {
    @Test
    fun leftTurnCarriesDistanceAndRoadIntoTheHudModel() {
        val state = route(type = 1, distance = 180, road = "Main Street")

        assertEquals(
            BydHudGuidance(distanceMeters = 180, maneuver = 1, gaode = 1, road = "Main Street"),
            state.current(),
        )
    }

    @Test
    fun rightTurnUsesTheRightHudArrow() {
        val state = route(type = 2, distance = 60, road = "Harbor Road")

        assertEquals(2, state.current()!!.maneuver)
        assertEquals(2, state.current()!!.gaode)
        assertEquals(60, state.current()!!.distanceMeters)
    }

    @Test
    fun arrivalClearsThePreview() {
        val state = route(type = 3, distance = 20, road = "Destination")

        assertEquals(BydHudRouteChange.CLEAR, state.accept(BydHudRouteState.ROUTE_GUIDANCE_UPDATE, tlvs(tlv(0x01, 2))))
        assertNull(state.current())
    }

    @Test
    fun wazeNamesItselfButSendsNoTurn() {
        // Captured on the KX11 at 17:57:35: Waze sends only the display id, its name and an empty field.
        val state = BydHudRouteState()
        state.accept(BydHudRouteState.ROUTE_GUIDANCE_UPDATE, tlvs(tlv(0x00, 0, 42), tlv(0x01)))
        state.accept(BydHudRouteState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x00, 0, 42), tlv(0x13, *utf8z("Waze")), tlv(0x14)))

        assertEquals("Waze", state.routeApp)
        assertNull(state.current())
    }

    @Test
    fun anotherAppReplacesTheRouteAppAndArrivalKeepsItsName() {
        val state = route(type = 2, distance = 40, road = "")
        state.accept(BydHudRouteState.ROUTE_GUIDANCE_UPDATE, tlvs(tlv(0x01, 1), tlv(0x13, *utf8z("2GIS"))))
        assertEquals("2GIS", state.routeApp)

        state.accept(BydHudRouteState.ROUTE_GUIDANCE_UPDATE, tlvs(tlv(0x01, 2), tlv(0x13, *utf8z("Waze"))))
        assertEquals("Waze", state.routeApp)
        state.accept(BydHudRouteState.ROUTE_GUIDANCE_UPDATE, tlvs(tlv(0x01, 1), tlv(0x13)))
        assertEquals("Waze", state.routeApp)
    }

    private fun route(type: Int, distance: Int, road: String): BydHudRouteState = BydHudRouteState().also { state ->
        state.accept(
            BydHudRouteState.ROUTE_GUIDANCE_MANEUVER_UPDATE,
            tlvs(tlv(0x01, 0, 0), tlv(0x03, type), tlv(0x04, *utf8z(road)), tlv(0x08, 0)),
        )
        state.accept(
            BydHudRouteState.ROUTE_GUIDANCE_UPDATE,
            tlvs(tlv(0x01, 1), tlv(0x0a, 0, 0, 0, distance), tlv(0x0d, 0, 0)),
        )
    }

    private fun utf8z(value: String): IntArray =
        (value.toByteArray(Charsets.UTF_8).map { it.toInt() and 0xff } + 0).toIntArray()

    private fun tlv(type: Int, vararg value: Int): ByteArray = ByteArrayOutputStream().apply {
        val length = value.size + 4
        write(length ushr 8)
        write(length)
        write(type ushr 8)
        write(type)
        value.forEach(::write)
    }.toByteArray()

    private fun tlvs(vararg values: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        values.forEach(::write)
    }.toByteArray()
}
