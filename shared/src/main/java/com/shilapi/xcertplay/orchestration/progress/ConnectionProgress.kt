package com.shilapi.xcertplay.orchestration.progress

/** In-memory connection diagnostics, independent of the waiting screen. */
enum class ConnectionStep(val key: String) {
    PREPARATION("preparation"), PERMISSIONS("permissions"), DEVICE("device"), CONTROL("control"),
    NETWORK("network"), WIRELESS_BOOTSTRAP("wireless-bootstrap"), WIRELESS_JOIN("wireless-join"), CHANNEL("channel"), SESSION("session"), VIDEO("video"),
}

enum class ConnectionOutcome { CONNECTING, RETRYING, FAILED, COMPLETE, CANCELLED }

data class ConnectionProgressSnapshot(
    val steps: List<ConnectionStep>,
    val current: ConnectionStep,
    val durations: Map<ConnectionStep, Long>,
    val visited: Set<ConnectionStep>,
    val elapsedMillis: Long,
    val outcome: ConnectionOutcome,
    val waitingForUser: Boolean,
    val attempt: Int,
    val overallMillis: Long,
    val tasks: List<ConnectionTaskSnapshot> = emptyList(),
    val userWaitMillis: Long = 0,
    val failure: ConnectionFailure? = null,
    val facts: Map<String, String> = emptyMap(),
    val measuredTasks: List<ConnectionMeasuredTask> = emptyList(),
    val renderedConnectionReady: Boolean = false,
)

class ConnectionProgress(
    val profile: String,
    val wireless: Boolean,
    val attempt: Int = 1,
    val overallStartedMillis: Long = monotonicMillis(),
    private val clock: () -> Long = ::monotonicMillis,
    val channel: ConnectionChannel = if (wireless) ConnectionChannel.WIRELESS else ConnectionChannel.FRAMEWORK,
) {
    private var renderedReady = false
    /** Real frame + transport readiness, independently of a provisional UI failure/retry state. */
    @Synchronized fun renderedConnectionReady() {
        if (!hasRendered || outcome == ConnectionOutcome.CANCELLED || renderedReady) return
        renderedReady = true
    }
    private var failure: ConnectionFailure? = null
    private val facts = linkedMapOf<String, String>()
    private val measuredTasks = linkedMapOf<String, ConnectionMeasuredTask>()
    @Synchronized fun recordFailure(value: ConnectionFailure) {
        if (outcome != ConnectionOutcome.CONNECTING) return
        if (failure == null) failure = value
    }
    @Synchronized fun fact(key: String, value: String) {
        if (outcome != ConnectionOutcome.CONNECTING) return
        facts[key] = value
    }
    @Synchronized fun initialFact(key: String, value: String) {
        if (outcome != ConnectionOutcome.CONNECTING || key in facts) return
        facts[key] = value
    }
    @Synchronized fun measuredTask(id: String, durationMillis: Long, result: String) {
        if (outcome != ConnectionOutcome.CONNECTING) return
        measuredTasks[id] = ConnectionMeasuredTask(id, durationMillis.coerceAtLeast(0), result)
    }
    private data class TaskTiming(var state: ConnectionTaskState = ConnectionTaskState.PENDING,
        var start: Long? = null, var end: Long? = null, var detail: String = "", var eventAt: Long = -1, var observedStart: Boolean = false)
    private val taskTimings = connectionTasks(channel).associateWith { TaskTiming() }
    private val wirelessCompleted = mutableSetOf<ConnectionStep>()
    private val started = clock()
    private var entered = started
    private var ended: Long? = null
    private var current = stepsFor(wireless, channel).first()
    @Volatile private var outcome = ConnectionOutcome.CONNECTING
    private val durations = linkedMapOf<ConnectionStep, Long>()
    private val visited = linkedSetOf(current)
    private var waiting = false
    private var waitingSince = started
    private var userWaitMillis = 0L
    @Volatile var hasRendered: Boolean = false
        private set

    @Synchronized fun task(task: ConnectionTask, state: ConnectionTaskState, detail: String = "", at: Long = clock(), startedAt: Long = at) {
        if (outcome != ConnectionOutcome.CONNECTING && at > (ended ?: Long.MIN_VALUE)) return
        val timing = taskTimings[task] ?: return
        if (at < timing.eventAt || (at == timing.eventAt && timing.state == state)) return
        if (state in setOf(ConnectionTaskState.RUNNING, ConnectionTaskState.RETRYING) || startedAt < at) timing.observedStart = true
        timing.eventAt = at
        timing.state = state
        timing.detail = detail
        if (state != ConnectionTaskState.PENDING && timing.start == null) timing.start = startedAt
        timing.end = if (state in setOf(ConnectionTaskState.RUNNING, ConnectionTaskState.RETRYING)) null else at
    }

    @Synchronized fun step(next: ConnectionStep, waitingForUser: Boolean = false) {
        if (outcome != ConnectionOutcome.CONNECTING) return
        val now = clock()
        if (waiting) userWaitMillis += (now - waitingSince).coerceAtLeast(0)
        waiting = waitingForUser
        waitingSince = now
        if (next == current) return
        if (channel == ConnectionChannel.PIONEER_WIRELESS && current !in wirelessCompleted) return
        accrue(now)
        current = next
        visited += next
    }

    /** Parallel events can arrive out of order. Account for each phase after its prerequisites. */
    @Synchronized fun completeWirelessStep(completed: ConnectionStep) {
        if (channel != ConnectionChannel.PIONEER_WIRELESS || outcome != ConnectionOutcome.CONNECTING) return
        wirelessCompleted += completed
        while (current != ConnectionStep.VIDEO && current in wirelessCompleted) {
            val index = PIONEER_WIRELESS_STEPS.indexOf(current)
            if(index < 0 || index+1 >= PIONEER_WIRELESS_STEPS.size)break
            step(PIONEER_WIRELESS_STEPS[index+1])
        }
        if (hasRendered && current == ConnectionStep.VIDEO) firstFrame()
    }

    /** A prerequisite can fail before its displayed turn; never mark predecessors complete. */
    @Synchronized fun failWirelessStep(failed: ConnectionStep, detail: String = "") {
        if(channel!=ConnectionChannel.PIONEER_WIRELESS || outcome!=ConnectionOutcome.CONNECTING) return
        require(failed in PIONEER_WIRELESS_STEPS)
        accrue(clock())
        current=failed
        visited+=failed
        task(ConnectionTask.WIRELESS_LINK,ConnectionTaskState.FAILED,detail)
        stop(ConnectionOutcome.FAILED)
    }

    /** Failure freezes node timing; retry backoff remains visible in the overall wait. */
    @Synchronized fun stop(result: ConnectionOutcome) {
        if (outcome == ConnectionOutcome.CANCELLED) return
        if (outcome == ConnectionOutcome.COMPLETE && result != ConnectionOutcome.RETRYING && result != ConnectionOutcome.CANCELLED) return
        if (outcome == ConnectionOutcome.CONNECTING) {
            val now = clock()
            if (waiting) userWaitMillis += (now - waitingSince).coerceAtLeast(0)
            accrue(now)
            ended = now
        }
        taskTimings.values.filter { it.state in setOf(ConnectionTaskState.RUNNING, ConnectionTaskState.RETRYING) }.forEach {
            it.state = when (result) {
                ConnectionOutcome.CANCELLED -> ConnectionTaskState.CANCELLED
                else -> ConnectionTaskState.FAILED
            }
            it.end = clock()
            it.eventAt = it.end!!
        }
        waiting = false
        outcome = result
    }

    @Synchronized fun firstFrame() {
        if (outcome == ConnectionOutcome.CANCELLED) return
        // Share the monitor with completeWirelessStep so either callback can arrive first.
        hasRendered = true
        if (channel == ConnectionChannel.PIONEER_WIRELESS && current != ConnectionStep.VIDEO) return
        if (outcome != ConnectionOutcome.CONNECTING) return
        val now = clock()
        if (waiting) userWaitMillis += (now - waitingSince).coerceAtLeast(0)
        accrue(now)
        ended = now
        waiting = false
        task(ConnectionTask.VIDEO_RENDER, ConnectionTaskState.COMPLETE)
        outcome = ConnectionOutcome.COMPLETE
    }

    @Synchronized fun sessionRequested() {
        task(ConnectionTask.SESSION, ConnectionTaskState.RUNNING)
        if (current != ConnectionStep.VIDEO && channel != ConnectionChannel.PIONEER_WIRELESS) step(ConnectionStep.SESSION)
    }

    @Synchronized fun snapshot(): ConnectionProgressSnapshot {
        val now = clock()
        val end = ended ?: now
        val steps = stepsFor(wireless, channel)
        val measured = ConnectionStep.entries.associateWith { step ->
            (durations[step] ?: 0) + if (step == current && ended == null) (now - entered).coerceAtLeast(0) else 0
        }
        return ConnectionProgressSnapshot(
            steps,
            current, measured, visited.toSet(), (end - started).coerceAtLeast(0), outcome, waiting,
            attempt, ((if (outcome == ConnectionOutcome.RETRYING && !hasRendered) now else end) - overallStartedMillis).coerceAtLeast(0),
            taskTimings.map { (task, timing) -> ConnectionTaskSnapshot(task, timing.state,
                if (timing.start == null) 0 else ((timing.end ?: end) - timing.start!!).coerceAtLeast(0), timing.detail, timing.observedStart) },
            userWaitMillis + if (waiting && ended == null) (now - waitingSince).coerceAtLeast(0) else 0,
            failure, facts.toMap(), measuredTasks.values.toList(), renderedReady,
        )
    }

    private fun accrue(now: Long) {
        durations[current] = (durations[current] ?: 0) + (now - entered).coerceAtLeast(0)
        entered = now
    }

    companion object {
        fun stepsFor(wireless: Boolean, channel: ConnectionChannel): List<ConnectionStep> = when {
            channel == ConnectionChannel.PIONEER_WIRELESS -> PIONEER_WIRELESS_STEPS
            wireless -> listOf(ConnectionStep.PREPARATION, ConnectionStep.NETWORK,
                ConnectionStep.DEVICE, ConnectionStep.CONTROL, ConnectionStep.SESSION, ConnectionStep.VIDEO)
            else -> DEFAULT_STEPS
        }

        private val PIONEER_WIRELESS_STEPS = listOf(ConnectionStep.PREPARATION,ConnectionStep.NETWORK,
            ConnectionStep.DEVICE,ConnectionStep.CONTROL,ConnectionStep.WIRELESS_BOOTSTRAP,
            ConnectionStep.WIRELESS_JOIN,ConnectionStep.SESSION,ConnectionStep.VIDEO)
        private val DEFAULT_STEPS = listOf(ConnectionStep.PREPARATION, ConnectionStep.DEVICE,
            ConnectionStep.CONTROL, ConnectionStep.NETWORK, ConnectionStep.SESSION, ConnectionStep.VIDEO)

        fun monotonicMillis(): Long = System.nanoTime() / 1_000_000L
    }
}
