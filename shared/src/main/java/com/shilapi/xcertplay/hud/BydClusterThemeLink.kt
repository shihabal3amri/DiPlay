package com.shilapi.xcertplay.hud

import android.os.Binder
import android.os.IBinder
import android.os.Parcel

/**
 * The cluster's resource channel on the AutoContainer binder, spoken from the shell user. The service takes
 * `sendInfo2(8, message)` and answers on the callback registered with `registerCallback`, both on the interface that
 * ClusterDebug and BYD's own tools use (see [BydClusterThemeMessage]); `sendInfo(1000, code, "")` asks the cluster
 * to reload its interface. Transaction numbers are read from the firmware's own interface classes, because BYD
 * renumbers them between releases. The shell user is not an app: hidden framework classes are reachable from it.
 */
internal class BydClusterThemeLink private constructor(
    private val service: IBinder,
    private val sendInfo2: Int,
    private val sendInfo: Int,
    private val registerCallback: Int,
    private val receivedInfo2: Int,
) : BydClusterThemeChannel {
    private val replies = BydClusterThemeReplies()
    private var activeReply: BydClusterThemeMessage.Reply? = null
    private var selectReply: BydClusterThemeMessage.Reply? = null
    private var selectSent = false

    /**
     * The last answers as the cluster sent them, for the log and the report; [active] and [select] keep only their
     * sense. `none` is no answer in time, and `other` is what came instead.
     */
    val heard: String
        get() = "active[${activeReply?.text() ?: "none"}]" +
            (if (selectSent) " select[${selectReply?.text() ?: "none"}]" else "") +
            replies.others.let { if (it.isEmpty()) "" else " other$it" }

    private val callback: Binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != receivedInfo2) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK)
            val type = data.readInt()
            val bytes = data.createByteArray()
            if (type == BydClusterThemeMessage.TYPE) replies.offer(bytes)
            reply?.writeNoException()
            return true
        }
    }.apply { attachInterface(null, CALLBACK) }

    override fun active(): BydClusterThemeChannel.Active? {
        replies.clear()
        send(BydClusterThemeMessage.queryActive())
        activeReply = replies.await(BydClusterThemeMessage.QUERY_REPLY, BydClusterThemeMessage.QUERY_ACTIVE, REPLY_WAIT_MILLIS)
        return activeReply?.active()
    }

    override fun select(name: String?): Boolean {
        replies.clear()
        send(if (name == null) BydClusterThemeMessage.selectDefault() else BydClusterThemeMessage.select(name))
        selectSent = true
        selectReply = replies.await(BydClusterThemeMessage.SELECT_REPLY, null, REPLY_WAIT_MILLIS)
        return selectReply != null
    }

    override fun refresh(code: Int): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(SERVICE)
            data.writeInt(REFRESH_TYPE)
            data.writeInt(code)
            data.writeString("")
            if (!service.transact(sendInfo, data, reply, 0)) return false
            reply.readException()
            true
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun register() = call(registerCallback, callback, null)

    private fun send(message: ByteArray) = call(sendInfo2, null, message)

    /** The same parcel layout as the helper that already selects a theme on a Han: token, [binder], type, bytes. */
    private fun call(code: Int, binder: IBinder?, message: ByteArray?): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(SERVICE)
            if (binder != null) data.writeStrongBinder(binder)
            data.writeInt(BydClusterThemeMessage.TYPE)
            data.writeByteArray(message)
            check(service.transact(code, data, reply, 0)) { "Unsupported transaction" }
            reply.readException()
            return reply.readInt()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    companion object {
        private const val SERVICE = "android.os.IAutoContainer"
        private const val CALLBACK = "android.os.IContainerCallback"
        private const val REFRESH_TYPE = 1000
        private const val REPLY_WAIT_MILLIS = 6_000L

        /** Connects and registers for replies; null when the head unit has no such service or interface. */
        fun connect(): BydClusterThemeLink? = try {
            val service = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
                .invoke(null, "AutoContainer") as? IBinder
            if (service == null) {
                null
            } else {
                BydClusterThemeLink(
                    service,
                    transaction("android.os.IAutoContainer\$Stub", "sendInfo2"),
                    transaction("android.os.IAutoContainer\$Stub", "sendInfo"),
                    transaction("android.os.IAutoContainer\$Stub", "registerCallback"),
                    transaction("android.os.IContainerCallback\$Stub", "receivedInfo2"),
                ).also { link ->
                    startBinderThread()
                    link.register()
                }
            }
        } catch (_: Throwable) {
            null
        }

        private fun transaction(stub: String, method: String): Int =
            Class.forName(stub).getDeclaredField("TRANSACTION_$method").apply { isAccessible = true }.getInt(null)

        /** Replies come in on binder threads; one is kept to serve them, as the framework's own tools do. */
        private fun startBinderThread() {
            Thread({
                runCatching { Class.forName("com.android.internal.os.BinderInternal").getMethod("joinThreadPool").invoke(null) }
            }, "adas-theme-binder").apply { isDaemon = true; start() }
        }
    }
}
