package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import android.content.Context
import android.os.SystemClock
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream

/** Owns the Pioneer serial connection used during Bluetooth bootstrap. */
internal class PioneerSerialConnection(
    private val context: Context,
    private val readiness: PioneerBluetoothReadiness,
    private val cancelled: AtomicBoolean,
    private val log: (String) -> Unit,
    private var device: PairedDevice,
) : Closeable {
    private val adapter = readiness.adapter
    private val adaptationAuthorized=com.shilapi.xcertplay.pioneer.CamryAdaptation.enabled()
    private val binder=PioneerBinder(log)
    private val repair=PioneerCallbackRepair(context,cancelled,log)
    private val serialJournal=context.getSharedPreferences("pioneer-wireless-serial-lease",Context.MODE_PRIVATE)
    private var owned=false
    private var bootstrapReleased=false
    private var released=false
    private var closed=false
    private var stream: BlockingDuplexByteStream?=null
    private fun idle()=(0..8).all { binder.query(134,it)==listOf(0,0) }
    private fun selected(device: PairedDevice)=PioneerBlueforceNative.sameAddress(PioneerBlueforceNative.address(),device.address)

    private data class ProfileChange(
        val handle: Int,
        val address: String,
        val before: Int,
        val after: Int,
    )

    /**
     * The vendor SPP selector considers every paired phone's Apple serial bit.
     * Leaving 0x80 on another phone makes index0 select that phone again even
     * after stopCandidate(), and can crash sppcConnectionHandler. Clear only the
     * Apple bit on non-target phones; keep HFP/A2DP and all other low bits.
     */
    private fun clearForeignAppleSerialProfiles(paired: List<PairedDevice>): List<ProfileChange> {
        val changes = mutableListOf<ProfileChange>()
        for (other in paired) {
            if (PioneerBlueforceNative.sameAddress(other.address, device.address)) continue
            val before = binder.output(81, other.handle)
                ?: profileConflict("无法读取其他配对手机蓝牙配置")
            if (PioneerAppleSerialProfilePolicy.hasAppleSerial(before)) {
                changes += ProfileChange(other.handle, other.address, before,
                    PioneerAppleSerialProfilePolicy.withoutAppleSerial(before))
            }
        }
        if (changes.isEmpty()) {
            log("其他配对手机无 Apple 串口候选")
            return changes
        }

        if (!idle()) {
            if (binder.stopCandidate() != listOf(0)) profileConflict("非目标手机 Apple 串口释放未受理")
            waitFor("非目标手机 Apple 串口释放", 8000) { idle() }
            if (!idle()) runCatching { repair.clearIdle() }
                .onFailure { profileConflict("非目标手机 Apple 串口缓存清理失败：${it.cause ?: it}") }
        }

        for (change in changes) {
            val other = paired.first { it.handle == change.handle && it.address == change.address }
            val cleared = PioneerAppleSerialProfilePolicy.withoutAppleSerial(change.before)
            log("清理非目标手机 Apple 串口：handle=${change.handle} profile=${change.before}->${cleared}")
            readiness.invalidate()
            if (!adapter.connectProfiles(other, cleared)) profileConflict("非目标手机 Apple 串口配置清除未受理")
            waitFor("非目标手机 Apple 串口配置清除", 15_000) {
                binder.output(81, other.handle) == cleared && adapter.query("isConnecting") == false
            }
            val readback = binder.output(81, other.handle)
                ?: profileConflict("无法回读非目标手机蓝牙配置")
            if (readback != cleared || PioneerAppleSerialProfilePolicy.hasAppleSerial(readback)) {
                profileConflict("非目标手机仍保留 Apple 串口配置：handle=${change.handle} readback=$readback")
            }
        }

        if (!idle()) {
            if (binder.stopCandidate() != listOf(0)) profileConflict("清理配置后的非目标手机串口释放未受理")
            waitFor("清理配置后的非目标手机串口释放", 10_000) { idle() }
            if (!idle()) runCatching { repair.clearIdle() }
                .onFailure { profileConflict("清理配置后的非目标手机串口缓存清理失败：${it.cause ?: it}") }
        }
        log("非目标手机 Apple 串口候选已清理：count=${changes.size}")
        return changes
    }

    private fun ensureSelectedPhoneAppleSerial() {
        val current = binder.output(81, device.handle)
            ?: profileConflict("无法读取目标手机蓝牙配置")
        if (PioneerAppleSerialProfilePolicy.hasAppleSerial(current)) return
        check((binder.output(79, device.handle) ?: 0) and APPLE_SERIAL_PROFILE != 0) {
            "目标不支持 0x80 配置位"
        }
        val requested = PioneerAppleSerialProfilePolicy.withoutAppleSerial(current) or APPLE_SERIAL_PROFILE
        log("为所选 iPhone 启用 Apple 串口：原配置=$current 请求配置=$requested")
        owned = true
        readiness.invalidate()
        check(adapter.connectProfiles(device, requested)) { "所选 iPhone 的 connectProfile 未受理" }
        waitFor("所选 iPhone 串口配置完成", 30_000) {
            binder.output(81, device.handle) == requested && adapter.query("isConnecting") == false
        }
        // Re-resolve the device after the write. Some firmware publishes the new mask
        // before it finishes the corresponding connection state transition.
        refreshStableDevice()
        if (binder.output(81, device.handle) != requested)
            profileConflict("目标手机串口配置在连接过程中变化")
        if (!idle()) {
            if (!selected(device)) log("配置阶段连接到了非所选手机；释放 Apple 串口")
            check(binder.stopCandidate() == listOf(0)) { "配置阶段串口断开未受理" }
            waitFor("配置阶段串口释放", 10_000) { idle() }
            readiness.invalidate()
            refreshStableDevice()
        }
        owned = false
    }

    private fun preparePhoneProfiles() {
        val paired = adapter.paired()
        check(paired.any { PioneerBlueforceNative.sameAddress(it.address, device.address) }) {
            "目标配对已变化"
        }
        clearForeignAppleSerialProfiles(paired)
        check(idle()) { "清理非目标手机 Apple 串口后 index0 仍被占用" }
        refreshStableDevice()
        ensureSelectedPhoneAppleSerial()
        check(adapter.query("getSppEnableApple") == true) { "系统 Apple 串口开关关闭；未修改全局开关" }
        check(idle()) { "连接前串口已被占用" }
        check(!cancelled.get()) { "Pioneer connection cancelled" }
    }

    private fun refreshStableDevice() {
        device = readiness.awaitStable(device.address, timeoutMillis = 30_000L)
    }

    private fun profileConflict(message: String): Nothing =
        throw com.shilapi.xcertplay.network.WirelessStartupException(
            com.shilapi.xcertplay.network.WirelessStartupFailure.BLUETOOTH_CONFIGURATION_CONFLICT,
            message,
        )
    fun connect(): BlockingDuplexByteStream {
        PioneerBlueforceNative.configure(context,log)
        PioneerBlueforceNative.verifyRuntime()
        repair.prepareBaseline(device, binder, readiness::invalidate)
        check(serialJournal.edit().putString("phone",device.address).putString("boot",PioneerCallbackRepair.boot()).commit()) { "Cannot persist serial ownership" }
        check(PioneerBlueforceNative.open()=="OK")
        try {
            check(idle()) { "存在占用串口；仅允许从全部端口空闲开始" }
            preparePhoneProfiles()
            log("连接前回调统计 ${PioneerBlueforceNative.stats()}；清空旧流，避免配置阶段残留字节")
            check(PioneerBlueforceNative.close() == 0) { "连接前注销失败" }
            check(PioneerBlueforceNative.open() == "OK") { "连接前重新注册失败" }
            check(!cancelled.get()) { "Pioneer connection cancelled" }
            owned = true // Even a timed-out/rejected IPC may have changed the server.
            check(binder.startCandidate() == listOf(0)) { "index0 连接未受理；-109 表示选择阶段没有目标" }
            var cacheReady = runCatching {
                waitFor("index0 连接", 20000) { binder.query(134, 0) == listOf(0, 1) }
            }
            if (cancelled.get()) error("测试已停止")
            // index0 can be connected to another paired phone. That is not a valid CarPlay
            // owner: release the Apple candidate, wait for idle, then let the selected phone
            // claim index0 again. No other phone's HFP/A2DP is disconnected here.
            var audited = awaitCandidateIdentity()
            var port = audited?.ports?.firstOrNull { it.index == 0 }
            val foreignByPort = port != null && port.connected &&
                !PioneerBlueforceNative.sameAddress(port.address, device.address)
            val foreignByHost = !selected(device) && binder.query(134, 0) != listOf(0, 0)
            if (foreignByPort || foreignByHost) {
                if (port != null && !PioneerSerialOwnership.isAppleCandidate(port.uuid, port.index)) {
                    error("index0 不是 Apple 串口：uuid=${port.uuid}；禁止断开")
                }
                log("index0 连接到了非所选手机；释放 Apple 串口后重新连接")
                check(binder.stopCandidate() == listOf(0)) { "非所选手机 index0 串口断开未受理" }
                waitFor("非所选手机 index0 串口释放", 8000) { binder.query(134, 0) == listOf(0, 0) }
                if (!idle()) repair.clearIdle()
                // The selected profile can be cleared by the vendor when another
                // phone's profile changes. Re-establish both invariants before retry.
                readiness.invalidate()
                preparePhoneProfiles()
                owned = true
                check(binder.startCandidate() == listOf(0)) { "index0 重连未受理" }
                cacheReady = runCatching {
                    waitFor("index0 重连", 20000) { binder.query(134, 0) == listOf(0, 1) }
                }
                if (cancelled.get()) error("测试已停止")
                audited = awaitCandidateIdentity()
                port = audited?.ports?.singleOrNull { it.index == 0 }
            }
            val confirmed = checkNotNull(audited) { "index0 串口审计不可用" }
            val confirmedPort = checkNotNull(port) { "index0 串口审计缺少 port0" }
            check(PioneerSerialOwnership.confirmed(device.address, confirmed)) {
                "index0 底层连接未确认：cache=${confirmedPort.cached} native=${confirmedPort.connected}/${confirmedPort.lowerStatus} target=${confirmedPort.address}；${cacheReady.exceptionOrNull()?.message}"
            }

            if (cacheReady.isFailure) log("上层状态未更新；已核对底层目标、UUID、连接标志。继续一次真实 iAP2 验证，不把该状态当作成功")
            check(selected(device)) { "串口地址与所选 iPhone 不符，禁止发送" }
            check(!cancelled.get()) { "Pioneer connection cancelled" }
            log("index0 已连接，地址=${PioneerBlueforceNative.address()}；开始 DiPlay iAP2 链路验证")

            return PioneerBlueforceNative.stream(device.address,cancelled,log).also { stream=it }
        } catch (failure: Throwable) {
            runCatching { close() }.onFailure { failure.addSuppressed(it) }
            throw failure
        }
    }
    /** A connected port stays busy. Wait for its identity, not for disconnection. */
    private fun awaitCandidateIdentity(): PioneerCallbackRepair.Result? {
        val started = SystemClock.elapsedRealtime()
        var checkedEarly = false
        while (SystemClock.elapsedRealtime() - started < ADDRESS_TIMEOUT_MILLIS) {
            check(!cancelled.get()) { "Pioneer connection cancelled" }
            if (!checkedEarly && selected(device)) {
                checkedEarly = true
                val audit = runCatching { repair.audit() }.getOrNull()
                if (audit != null && PioneerSerialOwnership.confirmed(device.address, audit)) {
                    log("CAMRY_TIMING task=serial_identity elapsedMs=${SystemClock.elapsedRealtime()-started} early=true")
                    return audit
                }
            }
            if (binder.query(134, 0) == listOf(0, 0)) break
            Thread.sleep(PORT_POLL_MILLIS)
        }
        check(!cancelled.get()) { "Pioneer connection cancelled" }
        val audit = runCatching { repair.audit() }.getOrNull()
        log("CAMRY_TIMING task=serial_identity elapsedMs=${SystemClock.elapsedRealtime()-started} early=false")
        return audit
    }

    @Synchronized fun closeBootstrap() {
        if(bootstrapReleased) { return }
        stream?.close()
        val cleanupRepair=PioneerCallbackRepair(context,AtomicBoolean(false),log,cleanupAuthorized=adaptationAuthorized)
        released=!owned
        try {
            if(owned) {
                val audited = runCatching { cleanupRepair.audit() }.getOrNull()
                val port = audited?.ports?.firstOrNull { it.index == 0 }
                if(port != null && (port.connected || port.lowerStatus!=0)) {
                    val sameOwner = PioneerSerialOwnership.matchesPort(device.address,port.address,port.uuid,port.index)
                    val foreignAppleCandidate = PioneerSerialOwnership.isAppleCandidate(port.uuid, port.index)
                    check(sameOwner || foreignAppleCandidate) {
                        "Pioneer port identity changed; not disconnecting"
                    }
                    if (!sameOwner) log("关闭阶段释放非所选手机/旧连接的 index0 Apple 串口")
                    check(binder.stopCandidate()==listOf(0)) { "Pioneer disconnect rejected" }
                    waitFor("Pioneer native disconnect",8000,true) {
                        binder.query(134,0)==listOf(0,0)
                    }
                } else if (port == null && binder.query(134,0)!=listOf(0,0)) {
                    // Callback audit can be unavailable after a partial vendor-service
                    // repair. With multi-phone CarPlay unsupported, releasing index0 is
                    // still safer than leaving the selected phone permanently blocked.
                    log("串口审计不可用，直接释放 index0 Apple 串口")
                    check(binder.stopCandidate()==listOf(0)) { "Pioneer disconnect rejected" }
                    waitFor("Pioneer native disconnect",8000,true) {
                        binder.query(134,0)==listOf(0,0)
                    }
                }
                if(!idle()) runCatching { cleanupRepair.clearIdle() }
                    .onFailure { log("清理残留缓存失败：${it.cause ?: it}") }
                waitFor("Pioneer disconnect",8000,true) { idle() }
            }
            released=idle() && adapter.query("isConnecting")==false
            check(released) { "Pioneer serial release unconfirmed" }
            check(serialJournal.edit().remove("phone").commit()) { "Cannot retire serial ownership" }
            bootstrapReleased=true
        } finally { PioneerBlueforceNative.close() }
    }
    @Synchronized override fun close() {
        if(closed)return
        try {
            closeBootstrap()
            closed=true
        } finally { PioneerBlueforceNative.close() }
    }
    private fun waitFor(description: String, timeout: Long, cleanup: Boolean=false, ready: () -> Boolean) {
        val end=SystemClock.elapsedRealtime()+timeout
        while(true) {
            check(cleanup || !cancelled.get()) { "Pioneer connection cancelled" }
            if(ready())return
            check(SystemClock.elapsedRealtime()<end) { "$description timed out" }
            Thread.sleep(PORT_POLL_MILLIS)
        }
    }

    private companion object {
        const val ADDRESS_TIMEOUT_MILLIS = 3_000L
        const val PORT_POLL_MILLIS = 250L
        const val APPLE_SERIAL_PROFILE = PioneerAppleSerialProfilePolicy.APPLE_SERIAL_BIT
    }
}
