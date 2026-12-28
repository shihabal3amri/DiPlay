package com.shilapi.xcertplay.network

import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Starts the saved hotspot with a firmware-advertised command or, when [start] gets a [helper], with the platform's own
 * tethering call run by the shell ([CarHotspotStartMain]); never configures a replacement AP.
 */
internal object CarHotspotAdbFallback {
    private const val EXIT = "DIPLAY_HOTSPOT_EXIT:"

    fun start(deadline: Long, cancelled: () -> Boolean, state: () -> Boolean?,
        shell: (String, Int) -> String?, log: (String) -> Unit, helper: String? = null): Boolean {
        fun remaining() = ((deadline - System.nanoTime()) / 1_000_000L).coerceAtMost(30_000).toInt()
        fun stopped() = cancelled() || Thread.currentThread().isInterrupted || remaining() <= 0
        fun read(command: String): String? = if (stopped()) null else shell(command, remaining().coerceAtLeast(1))
        fun observed(): Boolean? = state() ?: apState(read("dumpsys wifi"))
        if (stopped()) return false
        // No blind mutation when no AP state can be observed.
        val initial = observed() ?: return false.also { log("car hotspot: ADB cannot read the AP state; not starting it") }
        if (stopped()) return false
        if (initial) return true
        var command: String? = null
        for (service in listOf("connectivity", "tethering")) {
            command = advertisedCommand(service, read("cmd $service help"))
            if (command != null) break
        }
        if (stopped()) return false
        if (command == null) {
            log("car hotspot: firmware lists no hotspot start command in cmd connectivity/tethering help")
            if (helper == null) return false
            // #616: an Android 10 head unit had no such command, and its app-side call was blocked.
            val reply = CarHotspotStartMain.parse(read(helper))
            if (stopped()) return false
            if (!CarHotspotStartMain.accepted(reply)) {
                log("car hotspot: shell tethering request failed: ${reply ?: "no reply"}")
                return false
            }
            log("car hotspot: shell tethering request $reply; waiting for AP enabled state")
        } else {
            val output = read("$command 2>&1; printf '\\n$EXIT%s\\n' \"\$?\"")
            if (stopped()) return false
            if (!accepted(output)) {
                log("car hotspot: firmware rejected '$command': " +
                    output.orEmpty().lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }.orEmpty().take(120))
                return false
            }
            log("car hotspot: firmware ADB start request accepted; waiting for AP enabled state")
        }
        while (!stopped()) {
            if (observed() == true && !stopped()) {
                log("car hotspot: AP enabled state confirmed after local ADB request")
                return true
            }
            try {
                Thread.sleep(minOf(250, remaining().coerceAtLeast(1)).toLong())
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    fun stop(
        deadline: Long,
        cancelled: () -> Boolean,
        state: () -> Boolean?,
        disabledState: () -> Boolean? = { state()?.let { !it } },
        shell: (String, Int) -> String?,
        log: (String) -> Unit,
        helper: String? = null,
    ): Boolean {
        fun remaining() = ((deadline - System.nanoTime()) / 1_000_000L).coerceAtMost(30_000).toInt()
        fun stopped() = cancelled() || Thread.currentThread().isInterrupted || remaining() <= 0
        fun read(command: String): String? = if (stopped()) null else shell(command, remaining().coerceAtLeast(1))
        fun observedDisabled(): Boolean? = disabledState() ?: apDisabled(read("dumpsys wifi"))
        if (stopped()) return false
        val initialDisabled = disabledState()
        if (stopped()) return false
        if (initialDisabled == true) return true
        if (initialDisabled == null) {
            val initialEnabled = state()
            if (stopped()) return false
            if (initialEnabled == null) {
                val dump = read("dumpsys wifi")
                if (stopped()) return false
                val dumpDisabled = apDisabled(dump)
                if (dumpDisabled == true) return true
                // No blind mutation when no AP state can be observed.
                if (dumpDisabled == null && apState(dump) == null) {
                    return false.also { log("car hotspot: ADB cannot read the AP state; not stopping it") }
                }
            }
        }
        var command: String? = null
        for (service in listOf("connectivity", "tethering")) {
            command = advertisedStopCommand(service, read("cmd $service help"))
            if (command != null) break
        }
        if (stopped()) return false
        if (command == null) {
            log("car hotspot: firmware lists no hotspot stop command in cmd connectivity/tethering help")
            if (helper == null) return false
            val reply = CarHotspotStartMain.parse(read(helper))
            if (stopped()) return false
            if (!CarHotspotStartMain.accepted(reply)) {
                log("car hotspot: shell tethering stop request failed: ${reply ?: "no reply"}")
                return false
            }
            log("car hotspot: shell tethering stop request $reply; waiting for AP disabled state")
        } else {
            val output = read("$command 2>&1; printf '\\n$EXIT%s\\n' \"\$?\"")
            if (stopped()) return false
            if (!accepted(output)) {
                log("car hotspot: firmware rejected '$command': " +
                    output.orEmpty().lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }.orEmpty().take(120))
                return false
            }
            log("car hotspot: firmware ADB stop request accepted; waiting for AP disabled state")
        }
        while (!stopped()) {
            if (observedDisabled() == true && !stopped()) {
                log("car hotspot: AP disabled state confirmed after local ADB stop request")
                return true
            }
            try {
                Thread.sleep(minOf(250, remaining().coerceAtLeast(1)).toLong())
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        return false
    }

    /** The PR's command forms are vendor extensions, not generic Android commands. */
    internal fun advertisedCommand(service: String, help: String?): String? {
        if (service !in listOf("connectivity", "tethering") || help == null || rejected(help)) return null
        for (line in help.lineSequence()) {
            val form = Regex("^\\s*(start-tethering|start)\\s+(wifi|[<\\[(][^>\\])]*\\bwifi\\b[^>\\])]*[>\\])])(?:\\s*\\[[^\\n]*])?\\s*$")
                .matchEntire(line) ?: continue
            val verb = form.groupValues[1]
            if (service == "connectivity" && verb != "start-tethering") continue
            return "cmd $service $verb wifi"
        }
        return null
    }

    internal fun advertisedStopCommand(service: String, help: String?): String? {
        if (service !in listOf("connectivity", "tethering") || help == null || rejected(help)) return null
        for (line in help.lineSequence()) {
            val form = Regex("^\\s*(stop-tethering|stop)\\s+(wifi|[<\\[(][^>\\])]*\\bwifi\\b[^>\\])]*[>\\])])(?:\\s*\\[[^\\n]*])?\\s*$")
                .matchEntire(line) ?: continue
            val verb = form.groupValues[1]
            if (service == "connectivity" && verb != "stop-tethering") continue
            return "cmd $service $verb wifi"
        }
        return null
    }

    internal fun accepted(output: String?): Boolean = output != null && !rejected(output) &&
        Regex("(?m)^$EXIT(\\d+)\\s*$").findAll(output).lastOrNull()?.groupValues?.get(1) == "0"

    private fun rejected(output: String): Boolean = Regex(
        "unknown command|permission denied|securityexception|(?:^|\\n)\\s*error:|failed|can't find service|not found|not supported|unsupported",
        RegexOption.IGNORE_CASE).containsMatchIn(output)

    /** Read current AP fields only, never a past log, station Wi-Fi state or an interface address. */
    internal fun apState(dump: String?): Boolean? {
        if (dump == null) return null
        val managers = dump.split(Regex("(?m)^\\s*(?:--)?Dump of SoftApManager(?:--| id=\\S+)?\\s*$")).drop(1)
        if (managers.isEmpty()) {
            val numeric = Regex("(?m)^\\s*(?:mWifiApState|mSoftApState|mTetheredSoftApState)\\s*[:=]\\s*(\\d+)\\s*$")
                .findAll(dump).map { CarHotspotStatus.stateEnabled(it.groupValues[1].toIntOrNull()) }.toList()
            return if (numeric.any { it == null }) null else numeric.distinct().singleOrNull()
        }
        val tethered = managers.filter { block ->
            val mode = Regex("(?m)^\\s*(?:mMode|mOriginalModeConfiguration\\.targetMode):\\s*(\\d+)\\s*$").find(block)?.groupValues?.get(1)
            mode == "1"
        }
        val states = tethered.map { block ->
            val current = Regex("(?m)^\\s*current StateMachine mode:\\s*(\\w+)\\s*$").find(block)?.groupValues?.get(1)
            val up = Regex("(?m)^\\s*mIfaceIsUp:\\s*(true|false)\\s*$").find(block)?.groupValues?.get(1)
            when {
                current == "StartedState" && up == "true" -> true
                current == "IdleState" && up == "false" -> false
                else -> null
            }
        }
        return if (states.any { it == null }) null else states.distinct().singleOrNull()
    }

    /** True only when tethered AP state is fully stopped (IdleState/DISABLED/FAILED). */
    internal fun apDisabled(dump: String?): Boolean? {
        if (dump == null) return null
        val managers = dump.split(Regex("(?m)^\\s*(?:--)?Dump of SoftApManager(?:--| id=\\S+)?\\s*$")).drop(1)
        if (managers.isEmpty()) {
            val numeric = Regex("(?m)^\\s*(?:mWifiApState|mSoftApState|mTetheredSoftApState)\\s*[:=]\\s*(\\d+)\\s*$")
                .findAll(dump).map { CarHotspotStatus.stateDisabled(it.groupValues[1].toIntOrNull()) }.toList()
            return if (numeric.any { it == null }) null else numeric.distinct().singleOrNull()
        }
        val tethered = managers.filter { block ->
            val mode = Regex("(?m)^\\s*(?:mMode|mOriginalModeConfiguration\\.targetMode):\\s*(\\d+)\\s*$").find(block)?.groupValues?.get(1)
            mode == "1"
        }
        val states = tethered.map { block ->
            val current = Regex("(?m)^\\s*current StateMachine mode:\\s*(\\w+)\\s*$").find(block)?.groupValues?.get(1)
            val up = Regex("(?m)^\\s*mIfaceIsUp:\\s*(true|false)\\s*$").find(block)?.groupValues?.get(1)
            when {
                current == "StartedState" && up == "true" -> false
                current == "IdleState" && up == "false" -> true
                else -> null
            }
        }
        return if (states.any { it == null }) null else states.distinct().singleOrNull()
    }

    /** Deadline includes connection, capability reads, writes and AP-state polling. Cancellation aborts I/O. */
    internal fun bounded(deadline: Long, cancelled: () -> Boolean, abort: () -> Unit, action: () -> Boolean): Boolean {
        if (cancelled() || Thread.currentThread().isInterrupted || System.nanoTime() >= deadline) return false
        val task = FutureTask(action)
        Thread(task, "diplay-hotspot-adb").apply { isDaemon = true; start() }
        try {
            while (!cancelled() && !Thread.currentThread().isInterrupted) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) return false
                try {
                    return task.get(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS)
                } catch (_: TimeoutException) { }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: java.util.concurrent.ExecutionException) { }
        finally {
            if (!task.isDone) { abort(); task.cancel(true) }
        }
        return false
    }
}
