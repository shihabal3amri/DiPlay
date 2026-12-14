package com.shilapi.xcertplay

/** A profile is approved only after a parked, physical HUD check on that exact firmware. */
internal object MonjaroHudPolicy {
    data class Identity(val sdk: Int, val fingerprint: String, val device: String, val product: String, val model: String)
    data class Panel(val id: Int, val width: Int, val height: Int, val rotation: Int)
    data class Rect(val x: Int, val y: Int, val width: Int, val height: Int) {
        fun fitsInside(other: Rect): Boolean =
            x >= other.x && y >= other.y && width > 0 && height > 0 &&
                x.toLong() + width <= other.x.toLong() + other.width &&
                y.toLong() + height <= other.y.toLong() + other.height
    }
    data class Profile(
        val identity: Identity, val panel: Panel, val approvedRegion: Rect,
        val window: Rect, val scale: Int,
    ) {
        val streamWidth get() = window.width * scale
        val streamHeight get() = window.height * scale
        fun valid(): Boolean =
            identity.sdk == 28 && listOf(identity.fingerprint, identity.device, identity.product, identity.model).all { it.isNotBlank() } &&
                panel.id > 0 && panel.width == 1920 && panel.height == 1080 && panel.rotation == 0 &&
                // Never draw in the top 720 pixels (the cluster portion of the reference canvas).
                approvedRegion.fitsInside(Rect(0, 720, panel.width, panel.height - 720)) &&
                window.fitsInside(approvedRegion) && scale in 1..4 &&
                window.width % 8 == 0 && window.height % 8 == 0 &&
                streamWidth <= 1280 && streamHeight <= 720
    }

    // Intentionally empty: a KX11 label alone is not evidence that the physical HUD is safe.
    val approvedProfiles: List<Profile> = emptyList()

    fun select(identity: Identity, panels: List<Panel>, optedIn: Boolean, overlayAllowed: Boolean,
               profiles: List<Profile> = approvedProfiles): Profile? {
        if (!optedIn || !overlayAllowed) return null
        return profiles.singleOrNull { p ->
            p.valid() && p.identity == identity &&
                panels.count { it.id == p.panel.id } == 1 && p.panel in panels
        }
    }
}
