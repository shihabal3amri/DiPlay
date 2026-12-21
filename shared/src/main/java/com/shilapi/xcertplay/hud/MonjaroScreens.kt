package com.shilapi.xcertplay.hud

/**
 * The Geely Monjaro KX11's extra displays, measured on the car (Android 9, 2 Dec 2026):
 * display 2 is 1920x1080 and carries the cluster's lower panel (Geely's cluster menu draws an app overlay
 * there); display 3 is the 1920x720 passenger screen. Matched by id and real size together, so another
 * firmware's layout never gets a card drawn on the wrong panel.
 */
object MonjaroScreens {
    const val CLUSTER_ID = 2
    const val PASSENGER_ID = 3

    /** Which card screen a non-default display is, or null when it is neither. */
    fun screen(id: Int, width: Int, height: Int): CallMusicCard.Screen? = when {
        id == CLUSTER_ID && width == 1920 && height == 1080 -> CallMusicCard.Screen.CLUSTER
        id == PASSENGER_ID && width == 1920 && height == 720 -> CallMusicCard.Screen.PASSENGER
        else -> null
    }

    data class Rect(val x: Int, val y: Int, val width: Int, val height: Int)

    /**
     * Where the cluster card goes on display 2: inside the panel area Geely's cluster menu uses
     * (x 728..1568, y 720..1032 at 1920x1080), at its top.
     */
    fun clusterCard(width: Int, height: Int): Rect = Rect(
        x = (width * 0.39f).toInt(),
        y = (height * 0.68f).toInt(),
        width = (width * 0.41f).toInt(),
        height = (height * 0.12f).toInt(),
    )
}
