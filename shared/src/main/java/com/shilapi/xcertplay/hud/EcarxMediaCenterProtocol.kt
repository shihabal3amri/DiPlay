package com.shilapi.xcertplay.hud

import android.os.IBinder
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.media.CarPlayNowPlaying

/**
 * ECARX's media center (ecarx.xsf.mediacenter, Geely Monjaro KX11): the binder protocol a music app speaks
 * to become the car's current music source. Recovered from the system APK; plain AIDL, no oneway methods,
 * every reply starts with writeNoException, booleans travel as ints.
 *
 * Sequence: bind [ACTION_BIND] in [PACKAGE] → [SVC_REGISTER_MUSIC] (package, client) returns a token →
 * [SVC_REQUEST_PLAY] (token) makes the client the current one → [SVC_UPDATE_PLAYBACK_STATE] (token, info)
 * on every change; the service then reads the info binder's getters. [SVC_UNREGISTER] at the end.
 * While a client is current the car routes the wheel, the cluster and voice control to it, and shows its
 * song on the cluster and the media widget.
 */
object EcarxMediaCenterProtocol {
    const val PACKAGE = "ecarx.xsf.mediacenter"
    const val ACTION_BIND = "ecarx.xsf.MEDIA_CENTER_SERVICE"

    const val SVC_DESCRIPTOR = "ecarx.xsf.mediacenter.IMediaCenterSvc"
    const val CLIENT_DESCRIPTOR = "ecarx.xsf.mediacenter.IMusicClient"
    const val INFO_DESCRIPTOR = "ecarx.xsf.mediacenter.IMusicPlaybackInfo"

    private fun code(n: Int) = IBinder.FIRST_CALL_TRANSACTION + n - 1

    // IMediaCenterSvc
    val SVC_UNREGISTER = code(4)
    val SVC_REQUEST_PLAY = code(5)
    val SVC_UPDATE_PLAYBACK_STATE = code(6)
    val SVC_UPDATE_SOURCE_TYPE_LIST = code(7)
    val SVC_UPDATE_CURRENT_SOURCE_TYPE = code(8)
    val SVC_UPDATE_PROGRESS = code(10)
    val SVC_REGISTER_MUSIC = code(19)

    // IMusicClient: the service calls these.
    val CLIENT_PLAY = code(1)
    val CLIENT_PAUSE = code(2)
    val CLIENT_NEXT = code(3)
    val CLIENT_PREVIOUS = code(4)
    val CLIENT_FAST_FORWARD = code(5)
    val CLIENT_REWIND = code(6)
    val CLIENT_GET_PLAYBACK_INFO = code(10)
    val CLIENT_GET_SOURCE_TYPE_LIST = code(11)
    val CLIENT_GET_CURRENT_SOURCE_TYPE = code(12)
    val CLIENT_GET_PROGRESS = code(13)
    val CLIENT_GET_PLAYLIST = code(14)
    val CLIENT_REPLAY = code(18)
    val CLIENT_FOCUS_LOST = code(25)
    val CLIENT_STOP = code(26)
    val CLIENT_GET_CONTENT_LIST = code(28)
    val CLIENT_GET_MULTI_MEDIA_LIST = code(29)
    val CLIENT_WIDGET_COLLECT = code(32)
    val CLIENT_SET_CTRL_SOURCE = code(33)
    val CLIENT_COLLECT_BY_UUID = code(34)
    val CLIENT_LAST = code(34)

    /** The service calls setCtrlSource with this before a command that came from the steering wheel. */
    const val CTRL_SOURCE_WHEEL = 2

    /**
     * The source type DiPlay reports: 6, ECARX's "online music", as the ECARX forks that show the song on the
     * cluster use it (jianyun8023/diplay-ecarx on a Lynk 05, otnep/coorlay on a Coolray). Every value must
     * match: Geely's cluster menu (com.ecarx.dimmenu MediaControlImpl.handlerInfoUpdate) drops playback info
     * of type -1, and the media center drops info whose type differs from the current one. Earlier KX11 builds
     * registered 6 but sent each song as -1, so the car listed the source and the cluster never showed a song.
     * The current type goes out only after [SVC_REQUEST_PLAY] succeeds, as those forks do.
     */
    const val SOURCE_TYPE_DIPLAY = 6

    const val STATUS_PLAYING = 1
    const val STATUS_PAUSED = 2

    /**
     * The CarPlay media button for a command the service sent, or null when DiPlay must not act on it.
     *
     * A steering-wheel command ([ctrlSource] == [CTRL_SOURCE_WHEEL]) is ignored: ECARX also broadcasts the
     * wheel key, and [EcarxWheelKeyPolicy] already sends it (and knows about ringing calls), so acting here
     * too would skip two tracks. Commands from the cluster, the media widget or voice control are sent.
     */
    fun buttonFor(code: Int, ctrlSource: Int): Int? {
        if (ctrlSource == CTRL_SOURCE_WHEEL) return null
        return when (code) {
            CLIENT_PLAY, CLIENT_REPLAY -> CarPlayMediaButton.PLAY
            CLIENT_PAUSE, CLIENT_STOP -> CarPlayMediaButton.PAUSE
            CLIENT_NEXT -> CarPlayMediaButton.NEXT
            CLIENT_PREVIOUS -> CarPlayMediaButton.PREVIOUS
            else -> null
        }
    }

    /** What the info binder answers: the song as the car shows it. */
    data class MusicInfo(
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val durationMillis: Long = 0L,
        val status: Int = STATUS_PAUSED,
        val uuid: String = "",
        val artwork: String? = null,
    ) {
        val hasTrack: Boolean get() = title.isNotEmpty() || artist.isNotEmpty()
    }

    /**
     * The song for [nowPlaying]. [uuid] changes with the track, so the service (which ignores an update
     * with no change in title, artist, artwork, duration, state or uuid) refreshes the cluster.
     */
    fun musicInfo(nowPlaying: CarPlayNowPlaying, artwork: String?): MusicInfo {
        val title = nowPlaying.title.orEmpty()
        val artist = nowPlaying.artist.orEmpty()
        val album = nowPlaying.album.orEmpty()
        return MusicInfo(
            title = title,
            artist = artist,
            album = album,
            durationMillis = nowPlaying.durationMillis?.coerceAtLeast(0L) ?: 0L,
            status = if (nowPlaying.playing) STATUS_PLAYING else STATUS_PAUSED,
            uuid = if (title.isEmpty() && artist.isEmpty()) "" else "carplay:" + listOf(title, artist, album).hashCode(),
            artwork = artwork,
        )
    }

    /**
     * Whether DiPlay should ask to become the car's current music source now: only while CarPlay plays,
     * so a radio or USB song the driver chose is not interrupted by a paused iPhone.
     */
    fun shouldRequestFocus(info: MusicInfo, current: Boolean): Boolean =
        !current && info.hasTrack && info.status == STATUS_PLAYING
}
