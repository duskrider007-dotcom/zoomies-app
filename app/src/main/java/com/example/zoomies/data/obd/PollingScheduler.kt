package com.example.zoomies.data.obd

import android.util.Log
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.PidPriority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.example.zoomies.data.power.PowerPolicy
import java.util.concurrent.ConcurrentHashMap

/** One decoded PID value with the time its reply was received. */
data class PidSample(val value: Float, val timestampMs: Long)

/**
 * Everything decoded during one polling cycle. Consumers compute derived values
 * (fuel flow, lugging, trip distance) once per snapshot, using per-value timestamps
 * to judge freshness and time-coherence.
 */
data class CycleSnapshot(
    val startMs: Long,
    val endMs: Long,
    val samples: Map<ObdPid, PidSample>
)

/**
 * Single polling loop for the lifetime of the app. It idles while the link is down,
 * probes the vehicle while the bus is silent, and polls PIDs while data flows.
 * [start] is idempotent, so connect/reconnect paths never create a second poller.
 */
class PollingScheduler(
    private val connectionManager: ObdConnectionManager,
    private val onPidReceived: suspend (ObdPid, Float, Long) -> Unit,
    private val onCycleComplete: suspend (CycleSnapshot) -> Unit = {}
) {

    private var pollingJob: Job? = null
    private val jobLock = Any()

    @Volatile var pollingIntervalMs: Long = 0L // 0 = as fast as the adapter allows
    @Volatile var prioritizeFastPids: Boolean = true

    private val _enabledPids = MutableStateFlow<Set<ObdPid>>(DEFAULT_ENABLED_PIDS)
    val enabledPids: StateFlow<Set<ObdPid>> = _enabledPids.asStateFlow()

    private val unsupportedPids: MutableSet<ObdPid> = ConcurrentHashMap.newKeySet()
    private val pidFailureCount = ConcurrentHashMap<ObdPid, Int>()
    private var cycleCounter = 0L
    @Volatile private var supportCheckDone = false
    /** When the bus went silent (engine off) in the current link; null while data flows. */
    private var silentSinceMs: Long? = null

    val unsupportedPidCodes: List<String> get() = unsupportedPids.map { "${it.code} (${it.pidName})" }

    /**
     * The Mode 01 supported-PID bitmap read on this connection, or null before the first read.
     * One-time ECU status reads consult it so they never poke a PID the car does not have.
     */
    @Volatile private var supportedPidNumbers: Set<Int>? = null

    /** True/false when the bitmap is known and covers this PID; null when unknown or not Mode 01. */
    fun isPidSupportedByBitmap(pid: ObdPid): Boolean? = isPidCodeSupportedByBitmap(pid.code)

    /** Same check for a raw Mode 01 code (used by the one-time ECU status reads). */
    fun isPidCodeSupportedByBitmap(code: String): Boolean? {
        val supported = supportedPidNumbers ?: return null
        if (!code.startsWith("01")) return true // Mode 22 etc. are not in the Mode 01 bitmap.
        return code.substring(2).toIntOrNull(16)?.let { it in supported }
    }

    fun setPidEnabled(pid: ObdPid, enabled: Boolean) {
        if (enabled) {
            unsupportedPids.remove(pid)
            pidFailureCount.remove(pid)
            _enabledPids.value = _enabledPids.value + pid
        } else {
            _enabledPids.value = _enabledPids.value - pid
        }
    }

    fun setEnabledPids(pids: Set<ObdPid>) {
        _enabledPids.value = pids
    }

    /** Restores the built-in default enabled-PID set (used after clearing all app data). */
    fun resetEnabledPids() {
        _enabledPids.value = DEFAULT_ENABLED_PIDS
    }

    fun isPidEnabled(pid: ObdPid): Boolean = _enabledPids.value.contains(pid)

    fun start(scope: CoroutineScope) {
        synchronized(jobLock) {
            if (pollingJob?.isActive == true) return
            pollingJob = scope.launch(Dispatchers.IO) { runLoop() }
        }
    }

    fun stop() {
        synchronized(jobLock) {
            pollingJob?.cancel()
            pollingJob = null
        }
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.runLoop() {
        var lastProbeTime = 0L
        while (isActive) {
            try {
                when (connectionManager.connectionState.value) {
                    ConnectionState.CONNECTED -> {
                        silentSinceMs = null
                        if (!supportCheckDone) {
                            connectionManager.withExclusiveSession { checkSupportedPids() }
                        }
                        val cycleStart = System.currentTimeMillis()
                        val snapshot = connectionManager.withExclusiveSession { pollCycle(cycleStart) }
                        if (snapshot.samples.isNotEmpty()) onCycleComplete(snapshot)

                        val elapsed = System.currentTimeMillis() - cycleStart
                        val interval = pollingIntervalMs
                        if (interval > 0 && elapsed < interval) delay(interval - elapsed) else delay(10L)
                    }
                    ConnectionState.CONNECTED_NO_DATA -> {
                        // Ignition off / bus silent: probe every 3 s at first, then every 30 s,
                        // and after 10 min drop the link so the adapter can sleep.
                        val now = System.currentTimeMillis()
                        val silentSince = silentSinceMs ?: now.also { silentSinceMs = it }
                        val silentFor = now - silentSince
                        if (PowerPolicy.shouldDisconnectParked(silentFor)) {
                            silentSinceMs = null
                            connectionManager.sleepWhileParked()
                            connectionManager.connectionState.first { it != ConnectionState.CONNECTED_NO_DATA }
                        } else {
                            val wait = lastProbeTime + PowerPolicy.probeIntervalMs(silentFor) - now
                            if (wait <= 0) {
                                lastProbeTime = now
                                connectionManager.withExclusiveSession { connectionManager.probeVehicle() }
                            } else {
                                // Sleep until the next probe, or wake early if the state changes.
                                withTimeoutOrNull(wait) {
                                    connectionManager.connectionState.first { it != ConnectionState.CONNECTED_NO_DATA }
                                }
                            }
                        }
                    }
                    else -> {
                        supportCheckDone = false
                        supportedPidNumbers = null
                        silentSinceMs = null
                        // Nothing to do until a link is up: suspend instead of waking on a timer.
                        connectionManager.connectionState.first {
                            it == ConnectionState.CONNECTED || it == ConnectionState.CONNECTED_NO_DATA
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected exception in polling cycle", e)
                delay(500L)
            }
        }
    }

    /**
     * Reads the Mode 01 "PIDs supported" bitmaps once per connection and disables
     * PIDs the ECU says it does not have, instead of discovering that by trial and error.
     */
    private suspend fun checkSupportedPids() {
        val supported = mutableSetOf<Int>()
        var anyBitmap = false
        for (base in listOf("00", "20", "40")) {
            val reply = connectionManager.execute("01$base")
            if (!reply.isData) break
            val set = Elm327Protocol.parseSupportedPids(reply.raw, base)
            if (set.isEmpty()) break
            anyBitmap = true
            supported.addAll(set)
            // Bit 0x20 of each block says whether the next block exists.
            if (!set.contains(base.toInt(16) + 0x20)) break
        }
        if (anyBitmap) {
            supportedPidNumbers = supported
            for (pid in ObdPid.entries) {
                if (!pid.code.startsWith("01")) continue
                val number = pid.code.substring(2).toInt(16)
                if (number !in supported && unsupportedPids.add(pid)) {
                    _enabledPids.value = _enabledPids.value - pid
                    Log.d(TAG, "ECU reports ${pid.code} (${pid.pidName}) unsupported; disabled")
                }
            }
        }
        supportCheckDone = true
    }

    private suspend fun pollCycle(cycleStart: Long): CycleSnapshot {
        val samples = LinkedHashMap<ObdPid, PidSample>()
        val noDataThisCycle = mutableListOf<ObdPid>()

        for (pid in getPidsForCycle(cycleCounter)) {
            if (!connectionManager.isDataFlowing) break

            if (pid.code.startsWith("22")) connectionManager.ensureHeader("7E0")
            val reply = connectionManager.execute(pid.code)

            when (reply.kind) {
                ElmReplyKind.DATA -> {
                    val bytes = Elm327Protocol.parsePidResponse(reply.raw, pid.code)
                    val value = bytes?.let { pid.parseResponse(it) }
                    if (value != null) {
                        val ts = System.currentTimeMillis()
                        pidFailureCount[pid] = 0
                        samples[pid] = PidSample(value, ts)
                        onPidReceived(pid, value, ts)
                    }
                }
                ElmReplyKind.NEGATIVE -> {
                    if (Elm327Protocol.isPermanentNegativeResponse(reply.raw)) markUnsupported(pid, "negative response")
                }
                ElmReplyKind.NO_DATA, ElmReplyKind.UNKNOWN_COMMAND -> noDataThisCycle.add(pid)
                // STOPPED / TIMEOUT / bus errors / link down are never the PID's fault.
                else -> Unit
            }
            if (reply.kind == ElmReplyKind.LINK_DOWN) break
        }

        // Only blame PIDs for "NO DATA" when other PIDs answered in the same cycle;
        // otherwise the whole bus went quiet (ignition off) and nothing should be dropped.
        if (samples.isNotEmpty()) {
            for (pid in noDataThisCycle) {
                val fails = (pidFailureCount[pid] ?: 0) + 1
                pidFailureCount[pid] = fails
                if (fails >= 3) markUnsupported(pid, "3 consecutive NO DATA")
            }
        }

        cycleCounter++
        return CycleSnapshot(cycleStart, System.currentTimeMillis(), samples)
    }

    private fun markUnsupported(pid: ObdPid, reason: String) {
        if (unsupportedPids.add(pid)) {
            _enabledPids.value = _enabledPids.value - pid
            Log.d(TAG, "Auto-dropped unsupported PID ${pid.code} (${pid.pidName}): $reason")
        }
    }

    private fun getPidsForCycle(cycle: Long): List<ObdPid> {
        val currentSet = _enabledPids.value
        val selected = if (!prioritizeFastPids) {
            currentSet.toList()
        } else {
            currentSet.filter {
                when (it.priority) {
                    PidPriority.HIGH -> true
                    PidPriority.MEDIUM -> cycle % 2L == 0L
                    PidPriority.LOW -> cycle % 8L == 0L
                }
            }
        }
        // Read the values that are combined with each other back-to-back, so derived
        // calculations (load vs RPM for lugging, MAF vs speed for economy) use samples
        // taken within a few tens of milliseconds of each other.
        return selected.sortedBy { COHERENT_ORDER.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    }

    companion object {
        private const val TAG = "PollingScheduler"
        /** Built-in enabled-PID set used at startup and by [resetEnabledPids]. */
        val DEFAULT_ENABLED_PIDS: Set<ObdPid> = ObdPid.entries.filter { it.defaultEnabled }.toSet()
        private val COHERENT_ORDER = listOf(
            ObdPid.ENGINE_RPM,
            ObdPid.INTAKE_MAP,
            ObdPid.ABSOLUTE_LOAD,
            ObdPid.ENGINE_LOAD,
            ObdPid.RELATIVE_THROTTLE_POS,
            ObdPid.VEHICLE_SPEED,
            ObdPid.MAF_FLOW_RATE,
            ObdPid.COMMANDED_LAMBDA,
            ObdPid.FUEL_RATE,
            ObdPid.TIMING_ADVANCE,
            ObdPid.KNOCK_RETARD
        )
    }
}
