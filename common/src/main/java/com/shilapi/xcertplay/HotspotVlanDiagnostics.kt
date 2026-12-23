package com.shilapi.xcertplay

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException

// Read only for the manual hotspot dialog or a report. Addresses do not prove phone reachability.
internal object HotspotVlanDiagnostics {
    private val candidates = listOf("eth0.3", "eth0.11")

    internal data class State(val label: String, val hasAddress: Boolean = false)

    fun available(read: (String) -> State? = ::readState): List<String> =
        snapshot(read).filterValues { it?.hasAddress == true }.keys.toList()

    fun report(read: (String) -> State? = ::readState): String? {
        val states = snapshot(read)
        if (states.values.all { it == null }) return null
        return states.entries.joinToString(", ", "Car hotspot VLANs at export: ") { (name, state) ->
            "$name=${state?.label ?: "not visible"}"
        }
    }

    private fun snapshot(read: (String) -> State?) =
        candidates.associateWith { name ->
            try {
                read(name)
            } catch (_: SocketException) {
                State("unknown")
            } catch (_: RuntimeException) {
                State("unknown")
            }
        }

    private fun readState(name: String): State? {
        val nic = NetworkInterface.getByName(name) ?: return null
        if (!nic.isUp) return State("down")
        return describe(nic.inetAddresses.toList())
    }

    internal fun describe(addresses: List<InetAddress>): State {
        val families = linkedSetOf<String>()
        for (address in addresses) {
            if (address.isLoopbackAddress || address.isAnyLocalAddress || address.isMulticastAddress) continue
            when (address) {
                is Inet4Address -> if (!address.isLinkLocalAddress) families.add("IPv4")
                is Inet6Address -> families.add(if (address.isLinkLocalAddress) "IPv6-LL" else "IPv6")
            }
        }
        return if (families.isEmpty()) State("up without usable address")
        else State(families.joinToString("+"), hasAddress = true)
    }
}
