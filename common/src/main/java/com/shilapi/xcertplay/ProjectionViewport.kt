package com.shilapi.xcertplay

// One coherent sample from the last host size callback, even if the user has returned to Settings.
// The video view can already exclude bars. Never subtract insets from it or use this to resize.
internal data class ProjectionViewport(
    val windowWidth: Int,
    val windowHeight: Int,
    val videoWidth: Int,
    val videoHeight: Int,
    val insets: Edges?,
) {
    data class Edges(val left: Int, val top: Int, val right: Int, val bottom: Int)

    fun report(): String? {
        if (windowWidth <= 0 || windowHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) return null
        val sizes = "Last CarPlay layout (px): window=${windowWidth}x$windowHeight videoView=${videoWidth}x$videoHeight"
        val edges = insets ?: return "$sizes insets=unknown"
        val (left, top, right, bottom) = edges
        val width = windowWidth.toLong() - left - right
        val height = windowHeight.toLong() - top - bottom
        if (minOf(left, top, right, bottom) < 0 || width <= 0 || height <= 0) return "$sizes insets=unknown"
        return "$sizes insetsLTRB=$left,$top,$right,$bottom insetWindow=${width}x$height"
    }

    companion object {
        @Volatile var last: ProjectionViewport? = null
    }
}
