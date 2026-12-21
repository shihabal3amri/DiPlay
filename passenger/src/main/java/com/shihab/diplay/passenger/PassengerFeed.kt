package com.shihab.diplay.passenger

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle

/**
 * The client half of DiPlay's `PassengerFeedService` protocol (common/.../PassengerFeedService.kt).
 * The numbers and keys MUST match that file.
 */
internal object PassengerFeed {
    val SERVICE = ComponentName("com.shihab.diplay", "com.shilapi.xcertplay.PassengerFeedService")

    const val MSG_REGISTER = 1
    const val MSG_UNREGISTER = 2
    const val MSG_ACTION = 3
    const val MSG_STATE = 4

    const val ACTION_PREVIOUS = 1
    const val ACTION_PLAY_PAUSE = 2
    const val ACTION_NEXT = 3
    const val ACTION_ANSWER = 4
    const val ACTION_END = 5

    private const val KIND_MUSIC = 1
    private const val KIND_INCOMING = 2
    private const val KIND_OUTGOING = 3
    private const val KIND_IN_CALL = 4

    /** What the page shows, as DiPlay last sent it. */
    data class State(
        val session: Boolean = false,
        val card: Card? = null,
        val album: String? = null,
        val appName: String? = null,
        val queueIndex: Long? = null,
        val queueCount: Long? = null,
    )

    fun read(data: Bundle): State {
        val title = data.getString("title").orEmpty()
        val card = when (data.getInt("kind")) {
            KIND_MUSIC -> Card.Music(
                title = title,
                artist = data.getString("artist").orEmpty(),
                playing = data.getBoolean("playing"),
                elapsedMillis = data.long("elapsed"),
                durationMillis = data.long("duration"),
                positionAtMillis = data.getLong("positionAt"),
            )
            KIND_INCOMING -> Card.IncomingCall(title)
            KIND_OUTGOING -> Card.OutgoingCall(title)
            KIND_IN_CALL -> Card.InCall(title, data.long("activeSince"))
            else -> null
        }
        return State(
            session = data.getBoolean("session"),
            card = card,
            album = data.getString("album"),
            appName = data.getString("app"),
            queueIndex = data.long("queueIndex"),
            queueCount = data.long("queueCount"),
        )
    }

    /** The cover when this message carries one: null for "unchanged", [NO_ARTWORK] for "none". */
    fun artwork(data: Bundle): Artwork? {
        val bytes = data.getByteArray("artwork") ?: return null
        if (bytes.isEmpty()) return NO_ARTWORK
        return Artwork(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    }

    class Artwork(val bitmap: Bitmap?)
    val NO_ARTWORK = Artwork(null)

    private fun Bundle.long(key: String): Long? = if (containsKey(key)) getLong(key) else null
}

/** The page's subject: a call, or the song that plays. Mirrors DiPlay's `CallMusicCard`. */
internal sealed class Card {
    data class IncomingCall(val name: String) : Card()
    data class OutgoingCall(val name: String) : Card()
    data class InCall(val name: String, val activeSinceMillis: Long?) : Card()
    data class Music(
        val title: String,
        val artist: String,
        val playing: Boolean,
        val elapsedMillis: Long? = null,
        val durationMillis: Long? = null,
        /** When [elapsedMillis] was reported, on the elapsedRealtime clock. */
        val positionAtMillis: Long = 0L,
    ) : Card() {
        fun position(nowMillis: Long): Long? {
            val base = elapsedMillis ?: return null
            val advanced = if (playing && positionAtMillis > 0L) (nowMillis - positionAtMillis).coerceAtLeast(0L) else 0L
            return (base + advanced).coerceAtLeast(0L).let { value ->
                durationMillis?.takeIf { it > 0L }?.let(value::coerceAtMost) ?: value
            }
        }
    }

    val isCall: Boolean get() = this !is Music

    companion object {
        /** "m:ss" or "h:mm:ss". */
        fun duration(millis: Long): String {
            val total = millis.coerceAtLeast(0L) / 1000L
            val hours = total / 3600
            val minutes = (total % 3600) / 60
            val seconds = total % 60
            return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
        }
    }
}
