package com.shilapi.xcertplay.hud

import android.os.IBinder
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.hud.EcarxMediaCenterProtocol as P
import com.shilapi.xcertplay.media.CarPlayNowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcarxMediaCenterProtocolTest {
    @Test fun transactionCodesMatchTheRecoveredAidlOrder() {
        val first = IBinder.FIRST_CALL_TRANSACTION
        assertEquals(first + 18, P.SVC_REGISTER_MUSIC)
        assertEquals(first + 4, P.SVC_REQUEST_PLAY)
        assertEquals(first + 5, P.SVC_UPDATE_PLAYBACK_STATE)
        assertEquals(first + 9, P.SVC_UPDATE_PROGRESS)
        assertEquals(first + 3, P.SVC_UNREGISTER)
        assertEquals(first + 2, P.CLIENT_NEXT)
        assertEquals(first + 9, P.CLIENT_GET_PLAYBACK_INFO)
        assertEquals(first + 32, P.CLIENT_SET_CTRL_SOURCE)
        assertEquals(first + 6, P.SVC_UPDATE_SOURCE_TYPE_LIST)
        assertEquals(first + 7, P.SVC_UPDATE_CURRENT_SOURCE_TYPE)
        // ECARX "online music", as the forks that show the song on the cluster use; the cluster drops -1.
        assertEquals(6, P.SOURCE_TYPE_DIPLAY)
    }

    @Test fun carCommandsReachCarPlayButWheelCommandsAreLeftToTheWheelRoute() {
        val widget = 1
        assertEquals(CarPlayMediaButton.NEXT, P.buttonFor(P.CLIENT_NEXT, widget))
        assertEquals(CarPlayMediaButton.PREVIOUS, P.buttonFor(P.CLIENT_PREVIOUS, widget))
        assertEquals(CarPlayMediaButton.PLAY, P.buttonFor(P.CLIENT_PLAY, widget))
        assertEquals(CarPlayMediaButton.PAUSE, P.buttonFor(P.CLIENT_PAUSE, widget))
        assertEquals(CarPlayMediaButton.PAUSE, P.buttonFor(P.CLIENT_STOP, -1))
        // The wheel key is also broadcast and EcarxWheelKeys already sends it: no double skip.
        assertNull(P.buttonFor(P.CLIENT_NEXT, P.CTRL_SOURCE_WHEEL))
        assertNull(P.buttonFor(P.CLIENT_GET_PLAYBACK_INFO, widget))
    }

    @Test fun songInfoFollowsTheIphoneAndItsIdChangesWithTheTrack() {
        val playing = CarPlayNowPlaying(title = "Song", artist = "Artist", album = "Album", durationMillis = 200_000L, playing = true)
        val info = P.musicInfo(playing, "content://cover")
        assertEquals("Song", info.title)
        assertEquals("Artist", info.artist)
        assertEquals("Album", info.album)
        assertEquals(200_000L, info.durationMillis)
        assertEquals(P.STATUS_PLAYING, info.status)
        assertEquals("content://cover", info.artwork)
        assertEquals(P.STATUS_PAUSED, P.musicInfo(playing.copy(playing = false), null).status)
        assertEquals(info.uuid, P.musicInfo(playing.copy(playing = false), null).uuid)
        assertNotEquals(info.uuid, P.musicInfo(playing.copy(title = "Other"), null).uuid)
        assertEquals("", P.musicInfo(CarPlayNowPlaying(), null).uuid)
    }

    @Test fun focusIsRequestedOnlyWhileCarPlayPlaysAndNotTwice() {
        val playing = P.musicInfo(CarPlayNowPlaying(title = "Song", playing = true), null)
        assertTrue(P.shouldRequestFocus(playing, current = false))
        assertFalse(P.shouldRequestFocus(playing, current = true))
        assertFalse(P.shouldRequestFocus(playing.copy(status = P.STATUS_PAUSED), current = false))
        assertFalse(P.shouldRequestFocus(P.MusicInfo(status = P.STATUS_PLAYING), current = false))
    }
}
