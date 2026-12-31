package com.shilapi.xcertplay

/** Experimental workaround for the Geome Starwish head unit that removes stopped tasks after 30 s. */
internal object FlymeSessionPolicy {
    const val HOME = "com.flyme.auto.launcher"
    private const val TESTED_BUILD = "2.0.0.(e22h)(25120121)(174c170)"

    fun applies(sdk: Int, home: String?, version: String?): Boolean =
        sdk == 28 && home == HOME && version == TESTED_BUILD
}
