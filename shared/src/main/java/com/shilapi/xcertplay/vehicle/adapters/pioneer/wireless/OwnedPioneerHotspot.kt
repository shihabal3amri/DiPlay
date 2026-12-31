package com.shilapi.xcertplay.vehicle.adapters.pioneer.wireless

import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import android.content.Context
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.SupplicantState
import android.os.SystemClock
import android.system.Os
import com.shilapi.xcertplay.network.WirelessHotspotManager
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessHotspotBackend
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import java.io.File
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.channels.FileLock
import java.util.Collections
import java.util.UUID
import org.json.JSONObject

internal object HotspotTransitionRecovery {
    fun modeTransitionSettled(apState: Int, interfacePresent: Boolean, wifiState: Int): Boolean =
        (apState == 13 && interfacePresent) ||
            (apState == 11 && !interfacePresent &&
                wifiState !in setOf(WifiManager.WIFI_STATE_ENABLING, WifiManager.WIFI_STATE_DISABLING,
                    WifiManager.WIFI_STATE_UNKNOWN))

    fun staTransitionSettled(
        apState: Int,
        interfacePresent: Boolean,
        wifiState: Int,
        expectedWifiEnabled: Boolean,
    ): Boolean {
        if (apState != 11 || interfacePresent ||
            wifiState in setOf(WifiManager.WIFI_STATE_ENABLING, WifiManager.WIFI_STATE_DISABLING,
                WifiManager.WIFI_STATE_UNKNOWN)) return false
        return (wifiState == WifiManager.WIFI_STATE_ENABLED) == expectedWifiEnabled
    }
}

/** A vehicle AP lease; it never stops an AP borrowed from another owner. */
internal class OwnedPioneerHotspot(private val context: Context, @Volatile private var isCancelled: () -> Boolean,
    private var log: (String) -> Unit, private val reconcileBootHotspot: Boolean = false) : WirelessHotspotManager {
    @Volatile private var onTiming: (String, Long, String) -> Unit = { _, _, _ -> }
    fun bindTiming(observer: (String, Long, String) -> Unit) { onTiming = observer }
    private var onPreparation: (String) -> Unit = {}
    fun bindPreparation(observer: (String) -> Unit) { onPreparation=observer }
    private val token=UUID.randomUUID().toString().replace("-","")
    private val journal=File(context.filesDir,"pioneer-wireless-hotspot.json")
    private val lockFile=File(context.filesDir,PioneerBootApFrequency.HOTSPOT_LOCK)
    private var lockStream: FileOutputStream?=null
    private var leaseLock: FileLock?=null
    private var startupDeadline=Long.MAX_VALUE
    private val commands=RootCommand(context,token,{ closed || isCancelled() || SystemClock.elapsedRealtime()>=startupDeadline },{ log(it) },{ id, millis, result -> onTiming(id, millis, result) })
    private val operation=Any()
    @Volatile private var closed=false
    private var state: JSONObject?=null
    private var info: WirelessHotspotInfo?=null
    private var configuration: WifiConfiguration?=null
    private val wifi=context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    fun bindLog(logger: (String) -> Unit) { log=logger }
    fun retainable() = !closed && info!=null && state?.optBoolean("created")==true
    fun resume(timeoutMillis: Long): WirelessHotspotInfo = synchronized(operation) {
        startupDeadline=SystemClock.elapsedRealtime()+timeoutMillis.coerceIn(1,180000)
        try {
            validateReady()
            commands.run(if(state?.optBoolean("localOnly")==true) HotspotProbeAction.RESUME_LOCAL_ONLY else HotspotProbeAction.FIREWALL)
            validateReady()
            checkNotNull(info)
        } finally { startupDeadline=Long.MAX_VALUE }
    }
    fun bindCancellation(cancelled: () -> Boolean) { isCancelled=cancelled }
    fun prewarm() {
        if(!closed && !isCancelled()) commands.prewarm(if(localOnlyRequested())
            HotspotProbeAction.PREPARE_LOCAL_ONLY else HotspotProbeAction.PREPARE)
    }
    private fun localOnlyRequested()=PioneerLocalOnlyPolicy.enabled(true,
        File(context.filesDir,PioneerLocalOnlyPolicy.DISABLE_FILE).exists())
    private fun apState()=wifi.javaClass.getMethod("getWifiApState").invoke(wifi) as Int
    private fun apConfiguration()=wifi.javaClass.getMethod("getWifiApConfiguration").invoke(wifi) as? WifiConfiguration
        ?: error("Vehicle hotspot configuration unavailable")
    private fun boot()=File("/proc/sys/kernel/random/boot_id").readText().trim()
    private fun checkCurrent() { check(!closed && !isCancelled() && SystemClock.elapsedRealtime()<startupDeadline) { "Vehicle hotspot cancelled" } }
    override fun start(timeoutMillis: Long): WirelessHotspotInfo = synchronized(operation) {
        check(PioneerVehicleWireless.supported()) { "Vehicle hotspot unsupported on this firmware/ABI" }
        startupDeadline=SystemClock.elapsedRealtime()+timeoutMillis.coerceIn(1,180000)
        checkCurrent()
        lockStream=FileOutputStream(lockFile,true)
        try {
            while(leaseLock==null) {
                checkCurrent()
                leaseLock=try { lockStream!!.channel.tryLock() }
                    catch(_: java.nio.channels.OverlappingFileLockException) { null }
                if(leaseLock==null) Thread.sleep(100)
            }
        } catch(failure: Throwable) { releaseLock();throw failure }

        try {
            val recoveryStart = SystemClock.elapsedRealtime()
            var recoveryComplete = false
            val previous = try { recoverPrevious().also { recoveryComplete = true } } finally {
                runCatching { onTiming("hotspot_previous_cleanup", SystemClock.elapsedRealtime()-recoveryStart,
                    if (recoveryComplete) "complete" else "failed") }
            }
            checkCurrent()
            val observeUntil = minOf(startupDeadline, SystemClock.elapsedRealtime() + 20_000)
            var initial = apState()
            while (initial == 12 || initial == 10) {
                checkCurrent()
                check(SystemClock.elapsedRealtime() < observeUntil) { "Vehicle AP transition did not complete" }
                Thread.sleep(50)
                initial = apState()
            }
            check(initial==11 || initial==13) { "Vehicle hotspot is changing state; retry after it settles" }
            if (initial == 13 && PioneerHotspotConfiguration.needsSsidMigration(apConfiguration().SSID)) {
                log("Vehicle AP uses the retired Camery- name; restarting to persist Camry-")
                commands.run(HotspotProbeAction.STOP)
                initial = apState()
                check(initial == 11) { "Vehicle hotspot did not stop for SSID correction" }
            }
            val config=PioneerHotspotConfiguration.ensure(context, wifi)
            // SoftApManager on this verified firmware ignores allowedKeyManagement and always
            // configures WPA-PSK + proto WPA2 + CCMP. Verify the running supplicant instead.
            log("Vehicle AP saved keyManagement=${config.allowedKeyManagement}; validating live AP security")
            configuration=config
            var bootBandManaged = false
            if (initial == 13) {
                awaitEarlyInterface()
                val existing = radio()
                log("Vehicle existing AP frequencyMHz=${existing.frequency}")
                val savedAp = managedBootHotspot(previous, config)
                val knownBootAp = reconcileBootHotspot && savedAp != null && savedAp.optString("boot") != boot()
                if (existing.frequency !in 5000..5924) {
                    if (!switchManagedBootHotspot()) {
                        throw WirelessStartupException(WirelessStartupFailure.HOTSPOT_BAND_CONFLICT,
                            "Existing vehicle AP is not 5 GHz")
                    }
                }
                val currentBoot = boot()
                val confirmedEarlierSwitch = PioneerHotspotRetention.keepMode(context) &&
                    existing.frequency in 5000..5924 && previous != null &&
                    previous.optString("boot") == currentBoot && matchesHotspot(previous, config) &&
                    context.getSharedPreferences("camry-boot-hotspot", Context.MODE_PRIVATE)
                        .getString("bandSwitchBoot", null) == currentBoot
                bootBandManaged = knownBootAp || savedAp?.optString("boot") == currentBoot || confirmedEarlierSwitch
            }
            val localOnly=PioneerLocalOnlyPolicy.enabled(initial==11 || bootBandManaged,
                File(context.filesDir,PioneerLocalOnlyPolicy.DISABLE_FILE).exists())
            log("Vehicle AP localOnly=$localOnly owned=${initial==11} phoneCellular=UNVERIFIED")
            state=JSONObject().put("localOnly",localOnly).put("token",token).put("boot",boot()).put("created",initial==11)
                .put("creationStarted",false).put("ssid",config.SSID).put("bootBandManaged",bootBandManaged)
                .put("wifiWasEnabled",wifi.wifiState in listOf(WifiManager.WIFI_STATE_ENABLED,WifiManager.WIFI_STATE_ENABLING)).put("index",0).put("mac","")
            save()
            val early = if (initial == 11) {
                if (wifi.wifiState != WifiManager.WIFI_STATE_DISABLED) enterApMode()
                earlyStart()
            } else false
            if (early) {
                // earlyStart() only runs after observing AP_STATE_DISABLED and returns
                // only after the helper confirms AP enabled. This app now owns that AP.
                state!!.put("created", true).put("creationStarted", true).put("localOnly", localOnly)
                save()
            }
            if(initial==11 && !early) {
                var recoveries=0
                while(true) {
                    awaitWifiReady(if(recoveries==0)1_500 else 3_000)
                    onPreparation("")
                    try {
                        commands.run(if(localOnly) HotspotProbeAction.PREPARE_LOCAL_ONLY else HotspotProbeAction.PREPARE)
                        state!!.put("creationStarted",true)
                        break
                    } catch(failure: Throwable) {
                        if(failure is com.shilapi.xcertplay.pioneer.PioneerRootIpc.CompletionUnknown ||
                            failure.message?.contains("AP_START_INTERRUPTED")!=true || recoveries>=2)throw failure
                        checkCurrent()
                        recoveries++
                        log("Vehicle AP startup interrupted; recovering within network node recovery=$recoveries")
                        onPreparation("vehicle_wifi_wait")
                        // Helper has exited and detached the frequency gate. Release only
                        // this lease's rules/AP before reusing the same Bluetooth session.
                        commands.run(HotspotProbeAction.STOP_OWNED)
                        checkCurrent()
                        state!!.put("creationStarted",false).remove("creationRejected")
                        save()
                    }
                }
            }
            commands.cancelPrewarm() // A borrowed AP never authorizes the prepared request.
            checkCurrent()
            if (early) awaitEarlyInterface()
            val radio=radio()
            check(radio.frequency in 5000..5924 && radio.type==3) { "Vehicle 5GHz AP radio is not ready" }
            val iface=checkNotNull(NetworkInterface.getByName("bcm1"))
            val mac=checkNotNull(iface.hardwareAddress).joinToString(":") { "%02X".format(it.toInt() and 255) }
            state!!.put("index",iface.index).put("mac",mac);save()
            if ((early || initial == 13) && state!!.optBoolean("localOnly"))
                commands.run(HotspotProbeAction.RESUME_LOCAL_ONLY)
            else if (early || initial == 13) commands.run(HotspotProbeAction.FIREWALL)
            checkCurrent()
            val current=apConfiguration()
            check(current.SSID==config.SSID && current.preSharedKey==config.preSharedKey) { "Vehicle hotspot configuration changed" }
            val address=Collections.list(iface.inetAddresses).filterIsInstance<Inet4Address>().singleOrNull {
                !it.isLoopbackAddress && !it.isLinkLocalAddress
            } ?: error("Vehicle AP IPv4 address unavailable")
            persistOemMode(2, "hotspot-ready")
            WirelessHotspotInfo(config.SSID,config.preSharedKey,Iap2WirelessSecurity.WPA_WPA2,
                (radio.frequency-5000)/5,radio.frequency,mac,"bcm1",address,"5 GHz",
                WirelessHotspotBackend.PIONEER_VEHICLE, listOf(address),iface.hardwareAddress).also {
                if ((retainableOwner() || bootBandManaged) && PioneerHotspotRetention.keepMode(context)) {
                    val managedAp = JSONObject().put("boot", boot()).put("ssid", config.SSID)
                        .put("mac", mac).put("bootBandManaged", true)
                    context.getSharedPreferences("diplay_car_hotspot", Context.MODE_PRIVATE).edit()
                        .putString("camry_managed_boot_ap", managedAp.toString()).apply()
                }
                startupDeadline=Long.MAX_VALUE
                info=it;log("Vehicle AP ready frequencyMHz=${radio.frequency} channel=${it.channel} interface=bcm1")
            }
        } catch(failure: Throwable) {
            commands.cancelPrewarm()
            try { cleanup() } catch(cleanup: Throwable) { failure.addSuppressed(cleanup) }
            runCatching { releaseLock() }.onFailure { failure.addSuppressed(it) };throw failure
        }
    }

    private fun matchesHotspot(previous: JSONObject, config: WifiConfiguration): Boolean {
        val mac = NetworkInterface.getByName("bcm1")?.hardwareAddress
            ?.joinToString(":") { "%02X".format(it.toInt() and 255) } ?: return false
        return previous.optString("ssid") == config.SSID && previous.optString("mac").equals(mac, ignoreCase = true)
    }

    private fun retainableOwner(): Boolean =
        state?.optBoolean("created") == true && state?.optBoolean("creationStarted") == true

    private fun managedBootHotspot(previous: JSONObject?, config: WifiConfiguration): JSONObject? {
        if (!PioneerHotspotRetention.keepMode(context)) return null
        if (previous != null && (previous.optBoolean("staRestorePending") ||
                previous.optBoolean("modeTransitionPending"))) return null
        val saved = context.getSharedPreferences("diplay_car_hotspot", Context.MODE_PRIVATE)
            .getString("camry_managed_boot_ap", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        return listOfNotNull(previous, saved).firstOrNull {
            ((it.optBoolean("created") && it.optBoolean("creationStarted")) ||
                it.optBoolean("bootBandManaged")) && matchesHotspot(it, config)
        }
    }

    private fun switchManagedBootHotspot(): Boolean {
        checkCurrent()
        val root = com.shilapi.xcertplay.pioneer.PioneerRootSession
        val mode = root.request(context, "PROBE", JSONObject().put("action", "WIFI_POLICY"), 15_000) {
            !closed && !isCancelled() && SystemClock.elapsedRealtime() < startupDeadline
        }.getInt("mode")
        if (mode != 2) return false
        val boot = boot()
        val prefs = context.getSharedPreferences("camry-boot-hotspot", Context.MODE_PRIVATE)
        if (prefs.getString("bandSwitchBoot", null) == boot) return false
        checkCurrent()
        if (apState() != 13) return false
        check(prefs.edit().putString("bandSwitchBoot", boot).commit())
        log("Vehicle OEM boot AP band switch requested mode=$mode")
        commands.run(HotspotProbeAction.FIVE_GHZ)
        awaitEarlyInterface()
        val frequency = radio().frequency
        check(frequency in 5000..5924) { "OEM boot AP 5 GHz switch not confirmed" }
        log("Vehicle OEM boot AP band switch confirmed frequencyMHz=$frequency")
        return true
    }
    private fun earlyStart(allowModeCorrection: Boolean = true): Boolean {
        // Only confirmed pre-request deferrals may fall back to PREPARE.
        return try {
            commands.run(HotspotProbeAction.EARLY_AP_5GHZ)
            true
        } catch (error: IllegalStateException) {
            val reason = error.message.orEmpty()
            if (listOf("EARLY_AP_DEFERRED_POLICY", "EARLY_AP_DEFERRED_STA_ACTIVE",
                    "EARLY_AP_CONFIG_UNAVAILABLE", "First-select gate not ARMED").none(reason::contains)) throw error
            checkCurrent()
            check(apState() == 11) { "Vehicle AP changed during early-start deferral" }
            if (allowModeCorrection && (reason.contains("EARLY_AP_DEFERRED_POLICY") ||
                    reason.contains("EARLY_AP_DEFERRED_STA_ACTIVE"))) {
                enterApMode()
                earlyStart(allowModeCorrection = false)
            } else false
        }
    }

    private fun enterApMode() {
        checkCurrent()
        check(apState() == 11) { "Vehicle AP started before STA transition" }
        val root = com.shilapi.xcertplay.pioneer.PioneerRootSession
        val saved = checkNotNull(state)
        saved.put("modeTransitionPending", true)
        save()
        if (wifi.wifiState != WifiManager.WIFI_STATE_DISABLED) {
            root.request(context, "PROBE", JSONObject().put("action", "WIFI_STA_OFF"), 20_000)
            val deadline = minOf(startupDeadline, SystemClock.elapsedRealtime() + 15_000)
            while (wifi.wifiState != WifiManager.WIFI_STATE_DISABLED) {
                checkCurrent()
                check(SystemClock.elapsedRealtime() < deadline) { "STA disable did not settle" }
                Thread.sleep(50)
            }
        }
        checkCurrent()
        check(apState() == 11) { "Vehicle AP appeared during STA transition" }
        root.request(context, "PROBE", JSONObject().put("action", "WIFI_POLICY").put("arg", "2"), 15_000)
        saved.remove("modeTransitionPending")
        saved.put("modeChanged", true)
        save()
    }

    private fun awaitEarlyInterface() {
        val deadline = minOf(startupDeadline, SystemClock.elapsedRealtime() + 12_000)
        while (true) {
            checkCurrent()
            check(apState() == 13) { "Early vehicle AP is no longer enabled" }
            val iface = NetworkInterface.getByName("bcm1")
            if (iface != null && iface.isUp && Collections.list(iface.inetAddresses)
                    .any { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }) return
            check(SystemClock.elapsedRealtime() < deadline) { "Early vehicle AP IPv4 address unavailable" }
            Thread.sleep(50)
        }
    }

    private fun awaitWifiReady(quietMillis: Long=1_500) {
        val started=SystemClock.elapsedRealtime()
        val deadline=minOf(startupDeadline,started+45_000)
        var stableSince=0L
        var previous=""
        var enableRequested=false
        var completed=false
        try {
            while(SystemClock.elapsedRealtime()<deadline) {
                checkCurrent()
                val stateNow=wifi.wifiState
                if(stateNow==WifiManager.WIFI_STATE_DISABLED && !enableRequested) {
                    // Persist before changing the switch, including for startup cancellation.
                    state!!.put("wifiReadinessEnabled",true);save()
                    onPreparation("vehicle_wifi_enabling")
                    check(wifi.setWifiEnabled(true)) { "车机 Wi-Fi 开启未受理" }
                    enableRequested=true
                    log("Vehicle Wi-Fi readiness requested enable; originalEnabled=${state!!.getBoolean("wifiWasEnabled")}")
                }
                onPreparation(if(stateNow==WifiManager.WIFI_STATE_ENABLING ||
                    (stateNow==WifiManager.WIFI_STATE_DISABLED && enableRequested)) "vehicle_wifi_enabling" else "vehicle_wifi_wait")
                @Suppress("DEPRECATION")
                val supplicant=wifi.connectionInfo?.supplicantState
                val phase=when(supplicant) {
                    SupplicantState.COMPLETED -> "connected"
                    SupplicantState.DISCONNECTED,SupplicantState.INACTIVE,SupplicantState.SCANNING,
                    SupplicantState.DORMANT -> "idle"
                    else -> "changing"
                }
                val sample="$stateNow/$phase"
                if(sample!=previous) { previous=sample;stableSince=0;log("Vehicle Wi-Fi readiness state=$stateNow phase=$phase supplicant=$supplicant") }
                if(stateNow==WifiManager.WIFI_STATE_ENABLED && phase!="changing") {
                    val now=SystemClock.elapsedRealtime()
                    if(stableSince==0L)stableSince=now
                    if(now-stableSince>=quietMillis) {
                        completed=true
                        log("Vehicle Wi-Fi ready elapsedMs=${now-started} phase=$phase quietMs=${now-stableSince}")
                        return
                    }
                } else stableSince=0
                Thread.sleep(200)
            }
            throw com.shilapi.xcertplay.network.WirelessStartupException(
                com.shilapi.xcertplay.network.WirelessStartupFailure.HOTSPOT_NOT_READY,"Wi-Fi 未就绪，请重试",45_000)
        } finally {
            runCatching { onTiming("hotspot_wifi_readiness",SystemClock.elapsedRealtime()-started,if(completed) "complete" else "failed") }
        }
    }
    private data class Radio(val index: Int,val type: Int,val frequency: Int)
    private val radioBinary: File by lazy {
        val binary=File(context.codeCacheDir,"pioneer-wifi-audit")
        val temp=File(context.codeCacheDir,"wifi-audit-${UUID.randomUUID()}")
        try {
            context.assets.open("pioneer-wifi-audit").use { input -> temp.outputStream().use { input.copyTo(it) } }
            Os.chmod(temp.path,448)
            check(temp.renameTo(binary)) { "Cannot publish vehicle radio audit" }
            binary
        } finally { temp.delete() }
    }
    private fun radio(): Radio {
        // nl80211 omits WIPHY_FREQ while Broadcom is settling its channel. Missing
        // data is not a changed radio: re-query briefly without tearing down AP/SPP.
        // A real frequency/identity mismatch still fails in validateReady below.
        val deadline=minOf(startupDeadline,SystemClock.elapsedRealtime()+3_000)
        var samples=0
        while(true) {
            checkCurrent()
            val remaining=deadline-SystemClock.elapsedRealtime()
            check(remaining>0) { "Vehicle radio audit did not confirm frequency_mhz" }
            val process=ProcessBuilder(radioBinary.path).redirectErrorStream(true).start()
            val text=BoundedProcessOutput.read(process,remaining,{ closed || isCancelled() || SystemClock.elapsedRealtime()>=startupDeadline })
            fun number(key: String)=Regex("(?m)^$key=(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
            val index=checkNotNull(number("bcm1_ifindex")) { "Vehicle radio audit did not confirm bcm1_ifindex" }
            val type=checkNotNull(number("iftype")) { "Vehicle radio audit did not confirm iftype" }
            val frequency=number("frequency_mhz")
            if(frequency!=null) {
                if(samples>0)log("Vehicle AP channel audit settled rechecks=$samples frequencyMHz=$frequency")
                return Radio(index,type,frequency)
            }
            check(index>0 && type==3) { "Vehicle AP radio is not ready" }
            if(samples++==0)log("Vehicle AP channel audit temporarily unavailable; rechecking same AP without reconnecting")
            Thread.sleep(minOf(150,(deadline-SystemClock.elapsedRealtime()).coerceAtLeast(1)))
        }
    }
    override fun validateReady() {
        val t0=SystemClock.elapsedRealtime()
        checkCurrent()
        val t1=SystemClock.elapsedRealtime()
        check(apState()==13) { "Vehicle hotspot is not enabled" }
        val t2=SystemClock.elapsedRealtime()
        val expected=checkNotNull(info) { "Vehicle AP not prepared" }
        val iface=NetworkInterface.getByName("bcm1") ?: error("Vehicle AP interface disappeared")
        check(iface.isUp && iface.index==state!!.getInt("index") &&
            iface.hardwareAddress?.joinToString(":") { "%02X".format(it.toInt() and 255) }==expected.bssid &&
            Collections.list(iface.inetAddresses).contains(expected.hostAddress)) { "Vehicle AP interface identity changed" }
        val t3=SystemClock.elapsedRealtime()
        val current=apConfiguration()
        check(current.SSID==configuration!!.SSID && current.preSharedKey==configuration!!.preSharedKey) { "Vehicle AP credentials changed" }
        val t4=SystemClock.elapsedRealtime()
        val radio=radio()
        check(radio.index==iface.index && radio.type==3 && radio.frequency==expected.frequencyMHz) { "Vehicle AP radio changed" }
        val t5=SystemClock.elapsedRealtime()
        log("hotspot validate parts current=${t1-t0} ap=${t2-t1} iface=${t3-t2} config=${t4-t3} radio=${t5-t4}")
    }
    override fun connectionDiagnosticSnapshot()="vehicle_ap=${if(info!=null) "prepared" else "pending"} localOnly=${state?.optBoolean("localOnly")==true} phoneCellular=UNVERIFIED"
    fun closeRetained() = closeWithMode(returnToSta = true)

    fun closeAndRestoreSta() = closeWithMode(returnToSta = true)

    private fun closeWithMode(returnToSta: Boolean) {
        closed = true
        commands.cancelPrewarm()
        synchronized(operation) {
            try { cleanup(returnToSta = returnToSta) } finally { releaseLock() }
        }
    }

    override fun close() = closeWithMode(returnToSta = false)
    private fun cleanup(returnToSta: Boolean = false) {
        val saved=state ?: return
        try { release(saved,commands,returnToSta) } catch(failure: Throwable) {
            runCatching { File(context.filesDir,"pioneer-wireless-cleanup-error.txt").writeText(
                "${System.currentTimeMillis()} ${failure.javaClass.simpleName}: ${failure.message}") }
            throw failure
        }
        check(journal.delete() || !journal.exists()) { "Vehicle hotspot recovery record retained" }
        runCatching { File(context.filesDir,"pioneer-wireless-cleanup-error.txt").delete() }
        state=null;info=null
    }
    private fun release(saved: JSONObject, runner: RootCommand, returnToSta: Boolean = false) {
        if(saved.getString("boot")==boot()) {
            reconcilePendingTransitions(saved)
            check(!saved.optBoolean("staRestorePending") && !saved.optBoolean("modeTransitionPending")) {
                "Previous vehicle Wi-Fi mode transition is unconfirmed"
            }
            if(saved.getBoolean("created")) {
                // Re-read creation proof under the root operation lock. A late PREPARE can
                // still be finishing; app-side state alone cannot decide whether AP is ours.
                val result=runner.run(HotspotProbeAction.STOP_OWNED,true)
                if(result.contains("localOnly=AP_NOT_ACQUIRED")) {
                    // FAILED(14) is a terminal firmware state with no usable AP. It is safe to
                    // continue into STA restoration; enabled/transitional states are not.
                    if (apState() !in setOf(11, 14)) return
                }
            } else runner.run(HotspotProbeAction.RELEASE,true)
            // STOP_OWNED confirms AP-off and removes all lease rules under the root lock.
            if (saved.getBoolean("created")) {
                if (returnToSta || (saved.optBoolean("modeChanged") && saved.optBoolean("wifiWasEnabled"))) {
                    // Persist before either mutation. A lost acknowledgement is never replayed.
                    saved.put("staRestorePending", true)
                    saveLease(saved)
                    val root = com.shilapi.xcertplay.pioneer.PioneerRootSession
                    val policy = root.request(context, "PROBE",
                        JSONObject().put("action", "WIFI_POLICY").put("arg", "1"), 15_000)
                    check(policy.getInt("mode") == 1) { "OEM STA policy readback failed" }
                    if (wifi.wifiState != WifiManager.WIFI_STATE_ENABLED) {
                        root.request(context, "PROBE", JSONObject().put("action", "WIFI_STA_ON"), 25_000)
                    }
                    log("Vehicle AP released; STA ready")
                } else restoreWifiSwitch(saved)
            }
        }
    }

    private fun reconcilePendingTransitions(saved: JSONObject) {
        if (!saved.optBoolean("staRestorePending") && !saved.optBoolean("modeTransitionPending")) return
        val deadline = minOf(startupDeadline, SystemClock.elapsedRealtime() + 5_000)
        while (true) {
            val ap = runCatching { apState() }.getOrDefault(-1)
            val interfacePresent = NetworkInterface.getByName("bcm1") != null
            val wifiState = runCatching { wifi.wifiState }.getOrDefault(WifiManager.WIFI_STATE_UNKNOWN)
            var changed = false
            if (saved.optBoolean("modeTransitionPending") &&
                HotspotTransitionRecovery.modeTransitionSettled(ap, interfacePresent, wifiState)) {
                saved.remove("modeTransitionPending")
                if (ap == 13) saved.put("modeChanged", true)
                log("Vehicle hotspot recovery: cleared settled mode transition ap=$ap interface=$interfacePresent wifi=$wifiState")
                changed = true
            }
            if (saved.optBoolean("staRestorePending") &&
                HotspotTransitionRecovery.staTransitionSettled(
                    ap,
                    interfacePresent,
                    wifiState,
                    saved.optBoolean("wifiWasEnabled"),
                )) {
                saved.remove("staRestorePending")
                log("Vehicle hotspot recovery: cleared settled STA transition ap=$ap interface=$interfacePresent wifi=$wifiState")
                changed = true
            }
            if (changed) saveLease(saved)
            if (!saved.optBoolean("staRestorePending") && !saved.optBoolean("modeTransitionPending")) return
            if (SystemClock.elapsedRealtime() >= deadline) {
                throw IllegalStateException(
                    "Previous vehicle Wi-Fi transition remains unconfirmed " +
                        "ap=$ap interface=$interfacePresent wifi=$wifiState",
                )
            }
            Thread.sleep(100)
        }
    }
    private fun restoreWifiSwitch(saved: JSONObject) {
        val original=saved.optBoolean("wifiWasEnabled")
        val currentlyEnabled=wifi.wifiState in listOf(WifiManager.WIFI_STATE_ENABLED,WifiManager.WIFI_STATE_ENABLING)
        if((original || saved.optBoolean("wifiReadinessEnabled")) && currentlyEnabled!=original) {
            @Suppress("DEPRECATION")
            check(wifi.setWifiEnabled(original)) { "Vehicle Wi-Fi switch restore rejected" }
            log("Vehicle Wi-Fi switch restore requested enabled=$original")
        }
    }

    private fun persistOemMode(mode: Int, reason: String) {
        runCatching {
            checkCurrent()
            val result = com.shilapi.xcertplay.pioneer.PioneerRootSession.request(
                context,
                "PROBE",
                JSONObject().put("action", "WIFI_POLICY").put("arg", mode.toString()),
                15_000,
            ) { !closed && !isCancelled() && SystemClock.elapsedRealtime() < startupDeadline }
            val confirmed = result.optInt("mode", -1)
            check(confirmed == mode) { "OEM Wi-Fi policy readback failed expected=$mode actual=$confirmed" }
            log("Vehicle OEM Wi-Fi policy=$mode confirmed reason=$reason")
        }.onFailure {
            log("Vehicle OEM Wi-Fi policy=$mode persist failed reason=$reason error=${it.javaClass.simpleName}:${it.message}")
        }
    }
    private fun recoverPrevious(): JSONObject? {
        if(!journal.isFile)return null
        val old=JSONObject(journal.readText())
        check(old.getString("token").matches(Regex("[0-9a-f]{32}")))
        val prefix="pioneer-hotspot-${old.getString("token")}-"
        context.filesDir.listFiles().orEmpty().filter { old.getString("boot")==boot() &&
            it.name.startsWith(prefix) && it.extension=="txt" }.forEach { output ->
            if(!output.readText().contains("\nRESULT:")) {
                File(output.path+".cancel").writeText("cancel")
                val running=File(output.path+".running")
                fun alive()=HotspotRequestIdentity.running(running)
                val end=SystemClock.elapsedRealtime()+15000
                while(alive() && !output.readText().contains("\nRESULT:") && SystemClock.elapsedRealtime()<end) Thread.sleep(100)
                check(!alive() || output.readText().contains("\nRESULT:")) { "Previous AP helper is still recovering" }
            }
        }
        val previous = RootCommand(context, old.getString("token"), { false }, log)
        val retainedKeep = old.optBoolean("retainedKeep")
        val keep = PioneerHotspotRetention.keepMode(context)
        if (retainedKeep && keep && old.getString("boot") == boot() &&
            !old.optBoolean("staRestorePending") && !old.optBoolean("modeTransitionPending")) {
            // The app may have been restarted while an intentionally retained AP
            // was still serving clients. Release old rules and adopt the live AP.
            previous.run(HotspotProbeAction.RELEASE, true)
        } else release(old, previous, returnToSta = retainedKeep && !keep)
        check(journal.delete()) { "Could not retire previous vehicle hotspot lease" }
        return old
    }
    fun releasePersistedRetention() {
        // An empty slot can mean process death or a live connection. Acquire
        // the connection lock without waiting, then inspect only the idle marker.
        if (isCancelled() || !journal.isFile || !PioneerVehicleWireless.supported()) return
        FileOutputStream(lockFile, true).channel.use { file ->
            val lock = try { file.tryLock() }
                catch (_: java.nio.channels.OverlappingFileLockException) { null } ?: return
            lock.use {
                if (isCancelled() || !journal.isFile) return
                val old = JSONObject(journal.readText())
                if (!old.optBoolean("retainedKeep") || !old.optBoolean("created") || old.optString("boot") != boot()) return
                val oldToken = old.getString("token")
                check(oldToken.matches(Regex("[0-9a-f]{32}")))
                release(old, RootCommand(context, oldToken, { false }, log), returnToSta = true)
                check(journal.delete() || !journal.exists()) { "Vehicle hotspot recovery record retained" }
            }
        }
    }

    fun markRetainedKeep(keep: Boolean = true) = synchronized(operation) {
        val lease = state ?: return@synchronized
        if (lease.optBoolean("retainedKeep") == keep) return@synchronized
        lease.put("retainedKeep", keep)
        save()
    }

    private fun save() = saveLease(checkNotNull(state))
    private fun saveLease(lease: JSONObject) {
        val tmp=File(journal.path+".tmp")
        // A root-side write killed before its chown leaves a foreign-owned tmp that the app
        // cannot truncate; unlink needs only directory permission, so delete any stale file first.
        check(tmp.delete() || !tmp.exists()) { "Stale vehicle hotspot lease temp cannot be removed" }
        FileOutputStream(tmp).use { it.write(lease.toString().toByteArray());it.fd.sync() }
        Os.chmod(tmp.path,384);check(tmp.renameTo(journal)) { "Cannot persist vehicle hotspot lease" }
        val directory = Os.open(journal.parentFile!!.path, android.system.OsConstants.O_RDONLY, 0)
        try { Os.fsync(directory) } finally { Os.close(directory) }
    }
    private fun releaseLock() { leaseLock?.release();leaseLock=null;lockStream?.close();lockStream=null }
}
