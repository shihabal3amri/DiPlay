package com.shilapi.xcertplay.network

/**
 * How far an opted-in "send both addresses" attempt has to escalate for one hotspot.
 *
 * Sending both IPv4 and IPv6 in every StartSession is unsafe: iOS chooses among the addresses on
 * its own, and a car whose link-local IPv6 cannot be reached failed to connect every time both were
 * in the list, even when IPv4 alone had just worked. Keep single-family attempts first. Offer both
 * for one attempt only after single IPv4 and single IPv6 have failed; a failed both-address attempt
 * consumes the escalation and returns to single-family attempts. A successful session resets it.
 */
internal data class WirelessOfferAllProgress(
    val failedFamilies: Set<String> = emptySet(),
) {
    fun singleFamilyFailed(family: String): WirelessOfferAllProgress =
        if (HotspotAddressPolicy.parseFamily(family) == null || family in failedFamilies) this
        else copy(failedFamilies = failedFamilies + family)

    fun shouldOfferBoth(optIn: Boolean, servedFamilies: Set<String>): Boolean =
        optIn &&
            HotspotAddressPolicy.FAMILY_IPV4 in servedFamilies &&
            HotspotAddressPolicy.FAMILY_IPV6 in servedFamilies &&
            HotspotAddressPolicy.FAMILY_IPV4 in failedFamilies &&
            HotspotAddressPolicy.FAMILY_IPV6 in failedFamilies

    /** The both-address attempt has been handed to the iPhone; do not offer both again without new single failures. */
    fun bothAddressesAttempted(): WirelessOfferAllProgress = EMPTY

    fun sessionEstablished(): WirelessOfferAllProgress = EMPTY

    fun encode(): String = failedFamilies.sorted().joinToString(",")

    companion object {
        val EMPTY = WirelessOfferAllProgress()

        fun decode(saved: String?): WirelessOfferAllProgress =
            WirelessOfferAllProgress(
                saved.orEmpty().split(',').filter { HotspotAddressPolicy.parseFamily(it) != null }.toSet(),
            )
    }
}
