package com.shilapi.xcertplay.hud

import com.shilapi.xcertplay.media.CarPlayNowPlaying

/**
 * The call or song DiPlay's own cards show on the head unit's screens while CarPlay runs.
 * A call always wins over music.
 */
sealed class CallMusicCard {
    data class IncomingCall(val name: String) : CallMusicCard()
    data class OutgoingCall(val name: String) : CallMusicCard()
    data class InCall(val name: String, val activeSinceMillis: Long?) : CallMusicCard()
    data class Music(
        val title: String,
        val artist: String,
        val playing: Boolean,
        val revision: Long,
        val elapsedMillis: Long? = null,
        val durationMillis: Long? = null,
        val positionAtMillis: Long = 0L,
    ) : CallMusicCard() {
        /** Playback position on Android's monotonic clock; the passenger card redraws every second. */
        fun position(nowMillis: Long): Long? {
            val base = elapsedMillis ?: return null
            val advanced = if (playing && positionAtMillis > 0L) (nowMillis - positionAtMillis).coerceAtLeast(0L) else 0L
            return (base + advanced).coerceAtLeast(0L).let { value ->
                durationMillis?.takeIf { it > 0L }?.let(value::coerceAtMost) ?: value
            }
        }
    }

    val isCall: Boolean get() = this !is Music

    /** The screens a card can appear on. */
    enum class Screen { CENTER, PASSENGER, CLUSTER }

    companion object {
        /**
         * No screen gets DiPlay's floating card unless the driver asks for it: the passenger opens the
         * full-screen Now Playing page from their launcher instead of a card covering their apps, and on
         * the center screen and the cluster Geely's own music card shows the song through ECARX's media center.
         */
        @Suppress("UNUSED_PARAMETER")
        fun shownByDefault(screen: Screen): Boolean = false

        /** How long the cluster shows a new song before giving the panel back to the car. */
        const val CLUSTER_SONG_MILLIS = 8_000L

        /** The card for this moment, or null when there is nothing to show. */
        fun of(session: Boolean, call: CarPlayCallCard?, nowPlaying: CarPlayNowPlaying, revision: Long,
               positionAtMillis: Long = 0L): CallMusicCard? {
            if (!session) return null
            if (call != null) {
                val name = call.name.ifBlank { "Unknown" }
                return when (call.phase) {
                    CarPlayCallCard.Phase.RINGING -> IncomingCall(name)
                    CarPlayCallCard.Phase.DIALING -> OutgoingCall(name)
                    CarPlayCallCard.Phase.ACTIVE -> InCall(name, call.activeSinceMillis)
                }
            }
            val title = nowPlaying.title.orEmpty()
            val artist = nowPlaying.artist.orEmpty()
            if (title.isBlank() && artist.isBlank()) return null
            return Music(title, artist, nowPlaying.playing, revision,
                nowPlaying.elapsedMillis, nowPlaying.durationMillis, positionAtMillis)
        }

        /**
         * Whether [card] shows on [screen].
         * - Center: only while no DiPlay screen is in front (CarPlay itself shows calls and music there).
         * - Passenger: whenever there is something to show.
         * - Cluster (no touch, shares its panel with the car): calls, and a new song for [CLUSTER_SONG_MILLIS].
         */
        fun visible(
            screen: Screen,
            card: CallMusicCard?,
            diPlayInFront: Boolean,
            songChangedAtMillis: Long,
            nowMillis: Long,
        ): Boolean {
            card ?: return false
            return when (screen) {
                Screen.CENTER -> !diPlayInFront
                Screen.PASSENGER -> true
                Screen.CLUSTER -> card.isCall || nowMillis - songChangedAtMillis in 0 until CLUSTER_SONG_MILLIS
            }
        }

        /** "m:ss" or "h:mm:ss" for a call that has lasted [millis]. */
        fun duration(millis: Long): String {
            val total = (millis.coerceAtLeast(0L) / 1000L)
            val hours = total / 3600
            val minutes = (total % 3600) / 60
            val seconds = total % 60
            return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
        }
    }
}
