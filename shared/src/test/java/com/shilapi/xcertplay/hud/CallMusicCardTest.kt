package com.shilapi.xcertplay.hud

import com.shilapi.xcertplay.hud.CallMusicCard.Screen
import com.shilapi.xcertplay.media.CarPlayNowPlaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallMusicCardTest {
    private val song = CarPlayNowPlaying(title = "Song", artist = "Artist", playing = true)

    @Test fun aCallWinsOverMusicAndNothingShowsWithoutCarPlay() {
        assertEquals(CallMusicCard.IncomingCall("Alex"),
            CallMusicCard.of(true, CarPlayCallCard(CarPlayCallCard.Phase.RINGING, "Alex"), song, 1))
        assertEquals(CallMusicCard.OutgoingCall("Alex"),
            CallMusicCard.of(true, CarPlayCallCard(CarPlayCallCard.Phase.DIALING, "Alex"), song, 1))
        assertEquals(CallMusicCard.InCall("Alex", 5L),
            CallMusicCard.of(true, CarPlayCallCard(CarPlayCallCard.Phase.ACTIVE, "Alex", 5L), song, 1))
        assertEquals(CallMusicCard.IncomingCall("Unknown"),
            CallMusicCard.of(true, CarPlayCallCard(CarPlayCallCard.Phase.RINGING, " "), song, 1))
        assertEquals(CallMusicCard.Music("Song", "Artist", true, 7), CallMusicCard.of(true, null, song, 7))
        assertNull(CallMusicCard.of(true, null, CarPlayNowPlaying(), 1))
        assertNull(CallMusicCard.of(false, CarPlayCallCard(CarPlayCallCard.Phase.RINGING, "Alex"), song, 1))
    }

    @Test fun eachScreenShowsWhatSuitsIt() {
        val music = CallMusicCard.Music("Song", "Artist", true, 1)
        val ringing = CallMusicCard.IncomingCall("Alex")
        // Center: only while CarPlay is in the background.
        assertTrue(CallMusicCard.visible(Screen.CENTER, music, diPlayInFront = false, songChangedAtMillis = 0, nowMillis = 60_000))
        assertFalse(CallMusicCard.visible(Screen.CENTER, ringing, diPlayInFront = true, songChangedAtMillis = 0, nowMillis = 0))
        // Passenger: always.
        assertTrue(CallMusicCard.visible(Screen.PASSENGER, music, diPlayInFront = true, songChangedAtMillis = 0, nowMillis = 60_000))
        // Cluster: calls, and a new song for a few seconds only.
        assertTrue(CallMusicCard.visible(Screen.CLUSTER, ringing, diPlayInFront = true, songChangedAtMillis = 0, nowMillis = 60_000))
        assertTrue(CallMusicCard.visible(Screen.CLUSTER, music, diPlayInFront = true, songChangedAtMillis = 1_000, nowMillis = 5_000))
        assertFalse(CallMusicCard.visible(Screen.CLUSTER, music, diPlayInFront = true, songChangedAtMillis = 1_000,
            nowMillis = 1_000 + CallMusicCard.CLUSTER_SONG_MILLIS))
        assertFalse(CallMusicCard.visible(Screen.PASSENGER, null, diPlayInFront = false, songChangedAtMillis = 0, nowMillis = 0))
    }

    @Test fun callDurationReadsLikeAPhone() {
        assertEquals("0:00", CallMusicCard.duration(-5))
        assertEquals("1:05", CallMusicCard.duration(65_400))
        assertEquals("1:01:01", CallMusicCard.duration(3_661_000))
    }

    @Test fun passengerPlaybackPositionAdvancesOnlyWhilePlayingAndStopsAtDuration() {
        val playing = CallMusicCard.of(true, null,
            song.copy(elapsedMillis = 30_000L, durationMillis = 120_000L), 7,
            positionAtMillis = 10_000L) as CallMusicCard.Music
        assertEquals(30_000L, playing.position(10_000L))
        assertEquals(35_000L, playing.position(15_000L))
        assertEquals(120_000L, playing.position(120_000L))
        assertEquals(30_000L, playing.copy(playing = false).position(15_000L))
        assertNull(CallMusicCard.Music("Song", "Artist", true, 7).position(15_000L))
    }

    @Test fun onlyTheMeasuredMonjaroPanelsAreUsed() {
        assertEquals(Screen.CLUSTER, MonjaroScreens.screen(2, 1920, 1080))
        assertEquals(Screen.PASSENGER, MonjaroScreens.screen(3, 1920, 720))
        assertNull(MonjaroScreens.screen(1, 1920, 720))
        assertNull(MonjaroScreens.screen(3, 1920, 1080))
        assertNull(MonjaroScreens.screen(2, 1920, 720))
        val card = MonjaroScreens.clusterCard(1920, 1080)
        // Inside the cluster panel Geely's cluster menu uses (x 728..1568, y 720..1032).
        assertTrue(card.x >= 728 && card.x + card.width <= 1568)
        assertTrue(card.y >= 720 && card.y + card.height <= 1032)
    }

    @Test fun noScreenGetsDiPlaysFloatingCardByDefault() {
        assertFalse(CallMusicCard.shownByDefault(Screen.PASSENGER))
        assertFalse(CallMusicCard.shownByDefault(Screen.CENTER))
        assertFalse(CallMusicCard.shownByDefault(Screen.CLUSTER))
    }
}
