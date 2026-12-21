package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BydClusterThemeRepliesTest {
    private val replies = BydClusterThemeReplies()

    private fun offer(cmd: Int, sub: Int, text: String = "") = replies.offer(BydClusterThemeMessage.packet(cmd, sub, 1, text))

    @Test fun onlyTheAnswerThatWasAskedForIsUsedAndTheOthersAreNoted() {
        offer(1001, 7, "x")
        replies.offer(ByteArray(3))
        offer(1001, 4, "path")
        assertEquals("path", replies.await(1001, 4, 1_000L)!!.strings[0])
        assertEquals("[unread 3 bytes] [cmd=1001 sub=7 ints=1,0,0,0,0 strings=x;;;;]", replies.others)
    }

    @Test fun aSubCommandThatDoesNotMatterIsNotCompared() {
        offer(1005, 9)
        assertEquals(9, replies.await(1005, null, 1_000L)!!.sub)
        assertEquals("", replies.others)
    }

    @Test fun anAnswerThatCameTooLateIsNotedAndNotTakenForTheNextOne() {
        assertNull(replies.await(1005, null, 1L))
        offer(1005, 0)
        replies.clear()
        assertNull(replies.await(1005, null, 1L))
        assertEquals("[cmd=1005 sub=0 ints=1,0,0,0,0 strings=;;;;]", replies.others)
    }

    @Test fun onlyTheLatestUnusedAnswersAreKept() {
        for (sub in 1..5) offer(7, sub)
        replies.clear()
        assertEquals(listOf(3, 4, 5), Regex("sub=(\\d+)").findAll(replies.others).map { it.groupValues[1].toInt() }.toList())
    }
}
