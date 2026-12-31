package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

/** One idle lease. All take/expiry/close transitions share the same monitor. */
internal class HotspotRetentionSlot<T>(private val now: () -> Long,
    private val schedule: (Long, () -> Unit) -> Unit, private val close: (T) -> Unit) {
    private class Idle<T>(val value: T, val stoppedAt: Long, var deadline: Long)
    @Volatile private var idle: Idle<T>?=null
    @Synchronized fun take(): T? {
        val entry=idle ?: return null
        idle=null
        if(now()>=entry.deadline) { close(entry.value);return null }
        return entry.value
    }
    @Synchronized fun retain(value: T, seconds: Int, keep: Boolean = false) {
        clear()
        if(!keep && seconds<=0) { close(value);return }
        val start=now()
        val entry=Idle(value,start,if(keep) Long.MAX_VALUE else start+seconds.coerceAtMost(60)*1000L)
        idle=entry
        if (!keep) arm(entry)
    }
    @Synchronized fun reschedule(seconds: Int) {
        val entry=idle ?: return
        entry.deadline=entry.stoppedAt+seconds.coerceIn(0,60)*1000L
        expire(entry)
    }
    @Synchronized fun keep(onKeep: (T) -> Unit) {
        idle?.let { entry ->
            entry.deadline = Long.MAX_VALUE
            onKeep(entry.value)
        }
    }
    @Synchronized fun hasIdle() = idle!=null
    fun clearAction(): () -> Unit {
        val expected = idle
        return { clearIfCurrent(expected) }
    }
    fun clearIdleAction(): Runnable? {
        val expected = idle ?: return null
        return Runnable { clearIfCurrent(expected) }
    }
    @Synchronized private fun clearIfCurrent(expected: Idle<T>?) {
        if (idle === expected) clear()
    }
    @Synchronized fun clear() {
        val entry=idle ?: return
        idle=null
        close(entry.value)
    }
    private fun arm(entry: Idle<T>) { schedule((entry.deadline-now()).coerceAtLeast(0)) { expire(entry) } }
    @Synchronized private fun expire(entry: Idle<T>) {
        if(idle!==entry) return
        if(entry.deadline==Long.MAX_VALUE) return
        if(now()<entry.deadline) { arm(entry);return }
        idle=null
        close(entry.value)
    }
}
