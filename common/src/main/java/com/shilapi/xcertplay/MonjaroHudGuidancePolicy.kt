package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.MonjaroHeadUnit

/** Exact physical KX11 profile for the short parked HUD preview only. */
internal object MonjaroHudGuidancePolicy {
    const val FINGERPRINT = MonjaroHeadUnit.TESTED_FINGERPRINT

    fun previewAllowed(sdk: Int, fingerprint: String, product: String, model: String,
                       displayId: Int, width: Int, height: Int, rotation: Int,
                       overlayAllowed: Boolean): Boolean =
        overlayAllowed && sdk == 28 && fingerprint == FINGERPRINT &&
            product.equals("kx11_high", true) && model.equals("KX11", true) &&
            displayId == 2 && width == 1920 && height == 1080 && rotation == 0

    fun showGuidance(liveEnabled: Boolean, connected: Boolean, hasManeuver: Boolean,
                     previewActive: Boolean): Boolean =
        (liveEnabled && connected && hasManeuver) || previewActive

    /** Apps that send CarPlay no turn data (Waze sends only its name); the HUD copies their turn card. */
    private val CARD_COPY_APPS = setOf("waze")

    /**
     * CarPlay's turn card on the KX11 centre screen (dock on the left), as fractions of the picture.
     * Its height changes with the rows Waze shows (road, exit, lanes, "and then"), so DiPlay finds the
     * bottom in each frame: the card is pure black and the map under it is not.
     */
    const val CARD_LEFT = 136f / 1920f
    const val CARD_RIGHT = 650f / 1920f
    const val CARD_SCAN_LEFT = 142f / 1920f
    const val CARD_SCAN_RIGHT = 644f / 1920f
    const val CARD_SCAN_BOTTOM = 0.65f
    const val CARD_MAX_TOP = 72f / 720f
    /** Lane gaps, the "and then" divider and icons at the scan columns. */
    const val CARD_MAX_GAP = 22f / 720f
    const val CARD_MIN_HEIGHT = 50f / 720f
    /** Keeps the rounded corners, and the map behind them, out of what is read. */
    const val CARD_INSET = 8f / 1920f

    fun copyTurnCard(liveEnabled: Boolean, connected: Boolean, hasManeuver: Boolean, routeApp: String): Boolean =
        liveEnabled && connected && !hasManeuver && routeApp.trim().lowercase() in CARD_COPY_APPS

    /** Where the card background is sampled: inside the card's first row, clear of its content. */
    const val CARD_REFERENCE_Y = 40f / 720f

    /**
     * The card's first and last rows from two pixel columns inside it, or null without a card. The
     * card is one solid colour (black at night, light by day) and the map around it is not: a row
     * belongs to the card when either column matches [reference], the card colour sampled near its top.
     */
    fun cardRows(left: IntArray, right: IntArray, reference: Int, maxGap: Int, maxTop: Int, minHeight: Int): IntRange? {
        var top = -1
        var last = -1
        for (y in 0 until minOf(left.size, right.size)) {
            val card = same(left[y], reference) || same(right[y], reference)
            if (top < 0) {
                if (!card) continue
                if (y > maxTop) return null
                top = y
                last = y
            } else if (card) {
                last = y
            } else if (y - last > maxGap) {
                break
            }
        }
        return if (top >= 0 && last - top + 1 >= minHeight) top..last else null
    }

    /** Both columns show the same colour at the reference row: a card, not two random map pixels. */
    fun cardReference(left: Int, right: Int): Int? = left.takeIf { same(left, right) }

    private fun same(a: Int, b: Int): Boolean = (0..2).all { shift ->
        kotlin.math.abs((a shr (shift * 8) and 0xff) - (b shr (shift * 8) and 0xff)) <= CARD_COLOR_TOLERANCE
    }

    private const val CARD_COLOR_TOLERANCE = 14
}
