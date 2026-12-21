package com.shilapi.xcertplay.hud

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The cluster's answers for [BydClusterThemeLink]: they come in on binder threads and are waited for on the helper's own.
 * An answer that is not the one waited for, comes too late or cannot be read is not used, only noted in [others], so
 * the log can tell a cluster that says nothing from one that says something DiPlay does not know.
 */
internal class BydClusterThemeReplies {
    private val queue = LinkedBlockingQueue<BydClusterThemeMessage.Reply>()
    private val unused = ArrayDeque<String>()

    /** The latest unused answers, oldest first; empty when there was none. */
    val others: String get() = synchronized(unused) { unused.joinToString(" ") }

    fun offer(bytes: ByteArray?) {
        val reply = bytes?.let(BydClusterThemeMessage::parse)
        if (reply != null) queue.offer(reply) else note("unread ${bytes?.size ?: 0} bytes")
    }

    /** Before a new question: what is still here came too late for the last one. */
    fun clear() {
        while (true) note((queue.poll() ?: return).label())
    }

    /** The next answer to [cmd], and to [sub] unless that is null; null when none comes in [waitMillis]. */
    fun await(cmd: Int, sub: Int?, waitMillis: Long): BydClusterThemeMessage.Reply? {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis)
        while (true) {
            val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (left <= 0) return null
            val reply = queue.poll(left, TimeUnit.MILLISECONDS) ?: return null
            if (reply.cmd == cmd && (sub == null || reply.sub == sub)) return reply
            note(reply.label())
        }
    }

    private fun BydClusterThemeMessage.Reply.label() = "cmd=$cmd ${text()}"

    private fun note(text: String) = synchronized(unused) {
        unused.addLast("[$text]")
        if (unused.size > MAX_NOTED) unused.removeFirst()
    }

    private companion object {
        const val MAX_NOTED = 3
    }
}
