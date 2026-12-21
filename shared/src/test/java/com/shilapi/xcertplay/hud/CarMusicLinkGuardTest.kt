package com.shilapi.xcertplay.hud

import android.bluetooth.BluetoothProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarMusicLinkGuardTest {
    private val phone = "44:A7:F4:3D:E9:17"

    private class FakeJournal(
        var address: String? = null,
        var writable: Boolean = true,
        var held: HeldPriority? = null,
    ) : CarMusicLinkJournal {
        override fun dropped(): String? = address
        override fun write(address: String?): Boolean {
            if (!writable) return false
            this.address = address
            return true
        }
        override fun held(): HeldPriority? = held
        override fun writeHeld(held: HeldPriority?): Boolean {
            if (!writable) return false
            this.held = held
            return true
        }
    }

    private class FakeLink(
        var up: List<String>? = emptyList(),
        var disconnectResult: Boolean? = true,
        var connectResult: Boolean? = true,
        var paired: Boolean? = true,
        var priorities: MutableMap<String, Int>? = mutableMapOf(),
        var setPriorityResult: Boolean? = true,
        val calls: MutableList<String> = mutableListOf(),
    ) : CarMusicLink {
        val disconnected = mutableListOf<String>()
        val connectedAgain = mutableListOf<String>()
        // Bluetooth addresses are compared without case, as the car does.
        override fun priority(address: String): Int? = priorities?.let { it[address.uppercase()] ?: 100 }
        override fun setPriority(address: String, priority: Int): Boolean? {
            calls += "setPriority $address $priority"
            if (setPriorityResult == true) priorities?.set(address.uppercase(), priority)
            return setPriorityResult
        }
        override fun connected(): List<String>? = up
        override fun disconnect(address: String): Boolean? {
            disconnected += address
            return disconnectResult
        }
        override fun connect(address: String): Boolean? {
            connectedAgain += address
            calls += "connect $address"
            return connectResult
        }
        override fun bonded(address: String): Boolean? = paired
    }

    @Test
    fun onlyThisSessionsIphoneCountsAsItsLinkComingUp() {
        assertTrue(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTED, phone, phone))
        assertTrue(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTING, phone.lowercase(), phone))
        assertFalse(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTED, "11:22:33:44:55:66", phone))
        assertFalse(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_DISCONNECTED, phone, phone))
        assertFalse(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTED, null, phone))
        assertFalse(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTED, phone, null))
    }

    @Test
    fun theSwitchOffCarBluetoothAudioAndAnUnknownIphoneLeaveTheLinkAlone() {
        assertEquals("off in Settings", CarMusicLinkGuard.skipReason(enabled = false, carBluetoothAudio = false, address = phone))
        // With CarPlay audio over the car's Bluetooth, the music plays over this very link.
        assertTrue(CarMusicLinkGuard.skipReason(enabled = true, carBluetoothAudio = true, address = phone)!!
            .contains("CarPlay audio plays over the car's Bluetooth"))
        assertTrue(CarMusicLinkGuard.skipReason(enabled = true, carBluetoothAudio = false, address = null)!!
            .contains("no iPhone known"))
        assertNull(CarMusicLinkGuard.skipReason(enabled = true, carBluetoothAudio = false, address = phone))
    }

    @Test
    fun anUpLinkIsDroppedAfterTheRestoreNoteIsSaved() {
        val journal = FakeJournal()
        val link = FakeLink(up = listOf(phone.lowercase()))
        val guard = CarMusicLinkGuard(journal)
        val line = guard.drop(link, phone)
        assertEquals(listOf(phone), link.disconnected)
        assertEquals(phone, journal.address)
        assertTrue(line.startsWith("car Bluetooth music dropped"))
        assertTrue(guard.dropped)
    }

    @Test
    fun anotherDevicesLinkIsLeftAlone() {
        val journal = FakeJournal()
        val link = FakeLink(up = listOf("11:22:33:44:55:66"))
        assertTrue(CarMusicLinkGuard(journal).drop(link, phone).contains("nothing to drop"))
        assertTrue(link.disconnected.isEmpty())
        assertNull(journal.address)
    }

    @Test
    fun aRefusedOrMissingCallIsReportedAndLeavesNothingToRestore() {
        val refused = FakeJournal()
        val refusedGuard = CarMusicLinkGuard(refused)
        val refusedLine = refusedGuard.drop(FakeLink(up = listOf(phone), disconnectResult = false), phone)
        assertFalse(refusedGuard.dropped)
        assertTrue(refusedLine.contains("refused"))
        assertNull(refused.address)

        val missing = FakeJournal()
        val missingLine = CarMusicLinkGuard(missing).drop(FakeLink(up = listOf(phone), disconnectResult = null), phone)
        assertTrue(missingLine.contains("unavailable"))
        assertNull(missing.address)
    }

    @Test
    fun noDropWithoutTheRestoreNote() {
        val link = FakeLink(up = listOf(phone))
        val line = CarMusicLinkGuard(FakeJournal(writable = false)).drop(link, phone)
        assertTrue(link.disconnected.isEmpty())
        assertTrue(line.contains("restore note could not be saved"))
    }

    @Test
    fun theRestoreConnectsOnlyTheDroppedLinkOfAStillPairedIphone() {
        val journal = FakeJournal(address = phone)
        val link = FakeLink(up = emptyList())
        val line = CarMusicLinkGuard(journal).restore(link)
        assertEquals(listOf(phone), link.connectedAgain)
        assertNull(journal.address)
        assertEquals("car Bluetooth music reconnect requested", line)

        // Nothing dropped: nothing to do and nothing reported.
        val untouched = FakeLink()
        assertNull(CarMusicLinkGuard(FakeJournal()).restore(untouched))
        assertTrue(untouched.connectedAgain.isEmpty())
    }

    @Test
    fun theRestoreSkipsALinkAlreadyBackOrAnIphoneNoLongerPaired() {
        val back = FakeLink(up = listOf(phone))
        val backJournal = FakeJournal(address = phone)
        assertTrue(CarMusicLinkGuard(backJournal).restore(back)!!.contains("up again"))
        assertTrue(back.connectedAgain.isEmpty())
        assertNull(backJournal.address)

        val unpaired = FakeLink(paired = false)
        val unpairedJournal = FakeJournal(address = phone)
        assertTrue(CarMusicLinkGuard(unpairedJournal).restore(unpaired)!!.contains("no longer paired"))
        assertTrue(unpaired.connectedAgain.isEmpty())
        assertNull(unpairedJournal.address)
    }

    @Test
    fun anUnreadableStateOrARefusedReconnectKeepsTheNoteForTheNextAppOpen() {
        val unknown = FakeJournal(address = phone)
        assertTrue(CarMusicLinkGuard(unknown).restore(FakeLink(paired = null))!!.contains("postponed"))
        assertEquals(phone, unknown.address)

        val noProfile = FakeJournal(address = phone)
        assertTrue(CarMusicLinkGuard(noProfile).restore(FakeLink(up = null))!!.contains("postponed"))
        assertEquals(phone, noProfile.address)

        val refused = FakeJournal(address = phone)
        val line = CarMusicLinkGuard(refused).restore(FakeLink(up = emptyList(), connectResult = false))
        assertTrue(line!!.contains("reconnect refused"))
        // Kept: the iPhone rarely brings the link back by itself, so the next app open tries again.
        assertEquals(phone, refused.address)
    }

    @Test
    fun aMissingConnectCallClearsTheNoteInsteadOfRetryingForever() {
        // Seen on an ECARX KX11 (Android 9): disconnect() works, connect() throws NoSuchMethodException.
        val journal = FakeJournal(address = phone)
        val link = FakeLink(up = emptyList(), connectResult = null)
        val line = CarMusicLinkGuard(journal).restore(link)
        assertTrue(line!!.contains("can't be reconnected on this head unit"))
        assertNull(journal.address)
    }

    @Test
    fun aNoteLeftForAnotherIphoneIsHandedBackBeforeTheNewDrop() {
        val other = "11:22:33:44:55:66"
        val journal = FakeJournal(address = other)
        val link = FakeLink(up = listOf(phone))
        val line = CarMusicLinkGuard(journal).drop(link, phone)
        assertEquals(listOf(other), link.connectedAgain)
        assertEquals(listOf(phone), link.disconnected)
        assertEquals(phone, journal.address)
        // Both outcomes reach the report.
        assertTrue(line.startsWith("car Bluetooth music reconnect requested; car Bluetooth music dropped"))
    }

    @Test
    fun aHandBackThatCantGoThroughStillLetsThisSessionDrop() {
        // A refused or missing connect() for the other iPhone must not leave this iPhone paused.
        for (result in listOf(false, null)) {
            val other = "11:22:33:44:55:66"
            val journal = FakeJournal(address = other)
            val link = FakeLink(up = listOf(phone), connectResult = result)
            val line = CarMusicLinkGuard(journal).drop(link, phone)
            assertEquals(listOf(phone), link.disconnected)
            assertEquals(phone, journal.address)
            assertTrue(line.contains("car Bluetooth music dropped for this session's iPhone"))
        }
    }

    @Test
    fun theHoldNotesTheCarsSettingAndTurnsItOffOncePerIphone() {
        val journal = FakeJournal()
        val link = FakeLink(priorities = mutableMapOf(phone to 1000))
        val guard = CarMusicLinkGuard(journal)
        val line = guard.hold(link, phone)
        assertEquals(HeldPriority(phone, 1000), journal.held)
        assertEquals(CarMusicLinkGuard.PRIORITY_OFF, link.priorities!![phone])
        assertTrue(line!!.startsWith("car Bluetooth music held off for this session's iPhone"))
        assertTrue(line.contains("was 1000"))
        // A re-drop in the same session: the hold is in place, nothing is called or reported again.
        assertNull(guard.hold(link, phone.lowercase()))
        assertEquals(1, link.calls.size)
        assertEquals(HeldPriority(phone, 1000), journal.held)
    }

    @Test
    fun aSettingAlreadyOffIsNeitherNotedNorGivenBack() {
        val journal = FakeJournal()
        val link = FakeLink(priorities = mutableMapOf(phone to CarMusicLinkGuard.PRIORITY_OFF))
        assertTrue(CarMusicLinkGuard(journal).hold(link, phone)!!.contains("already off"))
        assertNull(journal.held)
        assertTrue(link.calls.isEmpty())
        assertFalse(CarMusicLinkGuard(journal).pending())
    }

    @Test
    fun anUnreadableSettingOrAnUnsavedNoteChangesNothing() {
        val unreadable = FakeLink(priorities = null)
        assertTrue(CarMusicLinkGuard(FakeJournal()).hold(unreadable, phone)!!.contains("can't be read"))
        assertTrue(unreadable.calls.isEmpty())

        val link = FakeLink()
        val line = CarMusicLinkGuard(FakeJournal(writable = false)).hold(link, phone)
        assertTrue(line!!.contains("restore note could not be saved"))
        assertTrue(link.calls.isEmpty())
    }

    @Test
    fun aRefusedOrMissingSetPriorityLeavesNoNote() {
        for (result in listOf(false, null)) {
            val journal = FakeJournal()
            val line = CarMusicLinkGuard(journal).hold(FakeLink(setPriorityResult = result), phone)
            assertNull(journal.held)
            assertTrue(line!!.contains(if (result == false) "refused" else "unavailable"))
            assertTrue(line.contains("dropped each time it comes back"))
        }
    }

    @Test
    fun theRestoreGivesTheSettingBackBeforeItReconnects() {
        // With the setting still off the car would refuse the link, so the order matters.
        val journal = FakeJournal(address = phone, held = HeldPriority(phone, 100))
        val link = FakeLink(up = emptyList(), priorities = mutableMapOf(phone to CarMusicLinkGuard.PRIORITY_OFF))
        val line = CarMusicLinkGuard(journal).restore(link)
        assertEquals(listOf("setPriority $phone 100", "connect $phone"), link.calls)
        assertNull(journal.held)
        assertNull(journal.address)
        assertEquals("car Bluetooth music setting given back (100); car Bluetooth music reconnect requested", line)
    }

    @Test
    fun aHeldSettingAloneIsGivenBackWithoutAReconnect() {
        // The link was never up in the session, so only the setting goes back.
        val journal = FakeJournal(held = HeldPriority(phone, 100))
        assertTrue(CarMusicLinkGuard(journal).pending())
        val link = FakeLink()
        assertEquals("car Bluetooth music setting given back (100)", CarMusicLinkGuard(journal).restore(link))
        assertTrue(link.connectedAgain.isEmpty())
        assertFalse(CarMusicLinkGuard(journal).pending())
    }

    @Test
    fun aRefusedGiveBackKeepsTheNoteForTheNextAppOpen() {
        val journal = FakeJournal(held = HeldPriority(phone, 100))
        val line = CarMusicLinkGuard(journal).restore(FakeLink(setPriorityResult = false))
        assertTrue(line!!.contains("give-back refused"))
        assertEquals(HeldPriority(phone, 100), journal.held)
    }

    @Test
    fun anotherIphonesHeldSettingIsGivenBackBeforeTheNewHold() {
        val other = "11:22:33:44:55:66"
        val journal = FakeJournal(held = HeldPriority(other, 1000))
        val link = FakeLink(priorities = mutableMapOf(other to 0, phone to 100))
        val line = CarMusicLinkGuard(journal).hold(link, phone)
        assertEquals(listOf("setPriority $other 1000", "setPriority $phone 0"), link.calls)
        assertEquals(HeldPriority(phone, 100), journal.held)
        assertTrue(line!!.startsWith("car Bluetooth music setting given back (1000); car Bluetooth music held off"))
    }

    @Test
    fun aNoteLeftByASwitchedOffDriveIsHeldAgainWhenTheCarSetItBack() {
        // The head unit went off mid-session, so the give-back never ran; at its next start the car put
        // its own setting back. The next session must turn it off again, not trust the old note.
        val journal = FakeJournal(held = HeldPriority(phone, 1000))
        val link = FakeLink(priorities = mutableMapOf(phone to 100))
        val line = CarMusicLinkGuard(journal).hold(link, phone)
        assertEquals(listOf("setPriority $phone 0"), link.calls)
        assertEquals(HeldPriority(phone, 100), journal.held)
        assertTrue(line!!.contains("held off again"))
        assertTrue(line.contains("set it back to 100"))
    }

    @Test
    fun anotherIphonesDroppedLinkIsHandedBackWithoutUndoingThisSessionsHold() {
        val other = "11:22:33:44:55:66"
        val journal = FakeJournal(address = other)
        val link = FakeLink(up = listOf(phone), priorities = mutableMapOf(phone to 100))
        val guard = CarMusicLinkGuard(journal)
        guard.hold(link, phone)
        guard.drop(link, phone)
        assertEquals(listOf("setPriority $phone 0", "connect $other"), link.calls)
        assertEquals(HeldPriority(phone, 100), journal.held)
        assertEquals(CarMusicLinkGuard.PRIORITY_OFF, link.priorities!![phone])
    }

    @Test
    fun theHandsFreeLinkIsHeldAndDroppedUnderItsOwnName() {
        val journal = FakeJournal()
        val link = FakeLink(up = listOf(phone))
        val guard = CarMusicLinkGuard(journal, "car Bluetooth calls", "calls may still go to the car's Bluetooth phone")
        val hold = guard.hold(link, phone)!!
        assertTrue(hold.startsWith("car Bluetooth calls held off for this session's iPhone"))
        assertEquals(HeldPriority(phone, 100), journal.held)
        val drop = guard.drop(link, phone)
        assertEquals("car Bluetooth calls dropped for this session's iPhone until CarPlay ends", drop)
        assertEquals(listOf(phone), link.disconnected)
        link.disconnectResult = false
        assertTrue(guard.drop(link, phone).endsWith("calls may still go to the car's Bluetooth phone"))
        assertEquals("car Bluetooth calls left on: no iPhone known for this session",
            CarMusicLinkGuard.skipReason(true, false, null, "car Bluetooth calls"))
    }

    @Test
    fun musicAndCallHoldsUseTheirOwnProfilesAndNotes() {
        assertTrue(CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS.all { "BluetoothA2dpSink" in it })
        assertTrue(CarCallLinkDrop.HIDDEN_API_EXEMPTIONS.all { "BluetoothHeadsetClient" in it })
        assertTrue(CarCallLinkDrop.HIDDEN_API_EXEMPTIONS.any { "->disconnect(" in it })
    }
}
