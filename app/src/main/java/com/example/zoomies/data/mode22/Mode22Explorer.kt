package com.example.zoomies.data.mode22

import android.util.Log
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.data.obd.ObdConnectionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/** High-level phase of the explorer. */
enum class ExplorerPhase {
    IDLE,
    SCANNING,
    PAUSED,
    STOPPED,
    WATCHING,
    FINISHED
}

/** Everything the Explorer screen renders. Kept in one StateFlow for one-glance consistency. */
data class Mode22ExplorerState(
    val phase: ExplorerPhase = ExplorerPhase.IDLE,
    val preset: Mode22Preset = Mode22Preset.QUICK,
    val totalDids: Int = Mode22Protocol.count(Mode22Preset.QUICK),
    val completedDids: Int = 0,
    val positiveCount: Int = 0,
    val negativeCount: Int = 0,
    val noDataCount: Int = 0,
    val timeoutCount: Int = 0,
    val errorCount: Int = 0,
    val currentDid: Int? = null,
    val elapsedMs: Long = 0L,
    val didsPerSecond: Float = 0f,
    val etaMs: Long? = null,
    val pauseReason: String? = null,
    val canResume: Boolean = false,
    val scanFilePath: String? = null,
    val statusMessage: String = DEFAULT_MESSAGE,
    val isWatching: Boolean = false,
    val watchElapsedMs: Long = 0L,
    val watchSamples: Int = 0,
    val watchDidRates: Map<Int, Float> = emptyMap(),
    val watchSamplesPath: String? = null,
    val watchPidsPath: String? = null
) {
    companion object {
        const val DEFAULT_MESSAGE =
            "Park with the engine running and warm, phone on charge. The scan is read-only: it only sends service 22 reads."
    }
}

/**
 * Mode 22 explorer: scans a DID range for positive answers, then records a watch log that can
 * be correlated offline.
 *
 * SAFETY: every vehicle request goes through [Mode22Protocol.request], which can only produce
 * a service 0x22 ReadDataByIdentifier command. Nothing here writes, resets or changes sessions.
 *
 * Work is done in chunks inside [ObdConnectionManager.withExclusiveSession] so the normal
 * polling loop gets a cycle between chunks: live PIDs keep updating and the link watchdog does
 * not see a silent adapter.
 */
class Mode22Explorer(
    private val connectionManager: ObdConnectionManager,
    filesDir: File,
    private val latestReading: (ObdPid) -> SensorReading?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val store = Mode22ScanStore(filesDir)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val lock = Any()

    private val results = ConcurrentHashMap<Int, ExplorerResult>()
    private val watchSampleCounts = ConcurrentHashMap<Int, Int>()
    /** Serializes JSON snapshot writes (a pause can race a chunk-boundary write). */
    private val persistMutex = Mutex()

    private var scanJob: Job? = null
    private var watchJob: Job? = null

    private var activeScanFile: File? = null
    private var scanPreset: Mode22Preset = Mode22Preset.QUICK
    private var scanCreatedAtMs: Long = 0L

    private val _state = MutableStateFlow(Mode22ExplorerState())
    val state: StateFlow<Mode22ExplorerState> = _state.asStateFlow()

    private val _positives = MutableStateFlow<List<ExplorerResult>>(emptyList())

    /** Positive DIDs, sorted by DID. This is the list the Explorer screen shows. */
    val positives: StateFlow<List<ExplorerResult>> = _positives.asStateFlow()

    // ------------------------------------------------------------------------------------
    // Preconditions
    // ------------------------------------------------------------------------------------

    /** Evaluates the live prerequisites from the current link and the polling readings. */
    fun preconditions(): ExplorerPreconditions {
        val connected = connectionManager.connectionState.value == ConnectionState.CONNECTED
        val rpm = latestReading(ObdPid.ENGINE_RPM)
        val speed = latestReading(ObdPid.VEHICLE_SPEED)
        return Mode22Preconditions.evaluate(
            adapterConnected = connected,
            rpmValue = rpm?.rawValue,
            rpmTimestampMs = rpm?.timestamp,
            speedValue = speed?.rawValue,
            speedTimestampMs = speed?.timestamp,
            nowMs = clock()
        )
    }

    // ------------------------------------------------------------------------------------
    // Loading a previous scan
    // ------------------------------------------------------------------------------------

    /**
     * Loads the newest `scan-*.json` so a scan that survived a crash (or a previous run) can be
     * reviewed and resumed. Does nothing when results are already in memory or work is running.
     * File IO and JSON parsing happen on the IO dispatcher.
     */
    suspend fun loadLatestScan() {
        synchronized(lock) {
            if (results.isNotEmpty() || scanJob?.isActive == true || watchJob?.isActive == true) return
        }
        val loaded = withContext(ioDispatcher) {
            store.latestScanFile()?.let { file -> store.loadScan(file)?.let { file to it } }
        } ?: return
        synchronized(lock) {
            if (results.isNotEmpty() || scanJob?.isActive == true || watchJob?.isActive == true) return
            val (file, document) = loaded
            results.clear()
            for (result in document.results) results[result.did] = result
            scanPreset = document.preset
            scanCreatedAtMs = document.createdAtMs
            activeScanFile = file
            publishPositives()

            val total = Mode22Protocol.count(document.preset)
            val pending = Mode22Protocol.pendingDids(document.preset, statuses())
            val counts = counts()
            _state.value = Mode22ExplorerState(
                phase = if (pending.isEmpty()) ExplorerPhase.FINISHED else ExplorerPhase.PAUSED,
                preset = document.preset,
                totalDids = total,
                completedDids = total - pending.size,
                positiveCount = counts.positive,
                negativeCount = counts.negative,
                noDataCount = counts.noData,
                timeoutCount = counts.timeout,
                errorCount = counts.error,
                elapsedMs = (document.updatedAtMs - document.createdAtMs).coerceAtLeast(0L),
                canResume = pending.isNotEmpty(),
                scanFilePath = file.absolutePath,
                statusMessage = if (pending.isEmpty()) {
                    "Loaded ${file.name}: complete, ${counts.positive} positive DID(s)."
                } else {
                    "Loaded ${file.name}: ${counts.positive} positive, ${pending.size} still unanswered. Tap Resume."
                }
            )
        }
    }

    // ------------------------------------------------------------------------------------
    // Scan
    // ------------------------------------------------------------------------------------

    /** Starts a fresh scan of [preset] (new JSON file, previous in-memory results cleared). */
    fun startScan(preset: Mode22Preset) {
        synchronized(lock) {
            if (scanJob?.isActive == true || watchJob?.isActive == true) return
            val pre = preconditions()
            if (!pre.ready) {
                _state.update {
                    it.copy(
                        phase = ExplorerPhase.IDLE,
                        preset = preset,
                        pauseReason = pre.message,
                        statusMessage = pre.message ?: "Preconditions not met."
                    )
                }
                return
            }
            results.clear()
            watchSampleCounts.clear()
            publishPositives()
            scanPreset = preset
            scanCreatedAtMs = clock()
            activeScanFile = store.newScanFile(scanCreatedAtMs)
            _state.value = Mode22ExplorerState(
                phase = ExplorerPhase.SCANNING,
                preset = preset,
                totalDids = Mode22Protocol.count(preset),
                scanFilePath = activeScanFile?.absolutePath,
                canResume = true,
                statusMessage = "Scanning ${preset.label.lowercase()} range..."
            )
            scanJob = scope.launch { runScan(resume = false) }
        }
    }

    /** Continues the current scan, skipping DIDs that already have a definitive answer. */
    fun resumeScan() {
        synchronized(lock) {
            if (scanJob?.isActive == true || watchJob?.isActive == true) return
            val file = activeScanFile
            if (file == null) {
                _state.update { it.copy(phase = ExplorerPhase.IDLE, statusMessage = "No scan to resume. Start a new scan.") }
                return
            }
            val pre = preconditions()
            if (!pre.ready) {
                _state.update {
                    it.copy(
                        phase = ExplorerPhase.PAUSED,
                        pauseReason = pre.message,
                        statusMessage = pre.message ?: "Preconditions not met."
                    )
                }
                return
            }
            val pending = Mode22Protocol.pendingDids(scanPreset, statuses())
            if (pending.isEmpty()) {
                _state.update {
                    it.copy(
                        phase = ExplorerPhase.FINISHED,
                        canResume = false,
                        pauseReason = null,
                        statusMessage = "Nothing left to probe: every DID in this range has an answer."
                    )
                }
                return
            }
            _state.update {
                it.copy(
                    phase = ExplorerPhase.SCANNING,
                    canResume = true,
                    pauseReason = null,
                    statusMessage = "Resuming scan: ${pending.size} unanswered DID(s) left..."
                )
            }
            scanJob = scope.launch { runScan(resume = true) }
        }
    }

    /** Pauses the scan, keeping progress in memory and on disk for [resumeScan]. */
    fun pauseScan() {
        synchronized(lock) {
            if (scanJob?.isActive != true) return
            scanJob?.cancel()
            scanJob = null
        }
        _state.update {
            it.copy(
                phase = ExplorerPhase.PAUSED,
                currentDid = null,
                canResume = true,
                pauseReason = "Paused by you. Tap Resume to continue from here.",
                statusMessage = "Scan paused. Progress is saved."
            )
        }
        persistInBackground()
    }

    /** Stops the scan for good (results stay saved; Resume is still offered). */
    fun cancelScan() {
        synchronized(lock) {
            scanJob?.cancel()
            scanJob = null
        }
        _state.update {
            it.copy(
                phase = ExplorerPhase.STOPPED,
                currentDid = null,
                canResume = true,
                pauseReason = "Scan stopped by you.",
                statusMessage = "Scan stopped. Results are saved; Resume continues where it left off."
            )
        }
        persistInBackground()
    }

    private fun persistInBackground() {
        val file = activeScanFile ?: return
        scope.launch { persist(file) }
    }

    private suspend fun runScan(resume: Boolean) {
        val preset = scanPreset
        val file = activeScanFile ?: return
        val total = Mode22Protocol.count(preset)
        val pending = Mode22Protocol.pendingDids(preset, statuses())
        val runStart = clock()
        var cursor = 0

        try {
            persist(file)
            while (cursor < pending.size) {
                currentCoroutineContext().ensureActive()
                if (!awaitEngineRunning()) {
                    pause(file, "Engine stopped or live data went stale. Restart the engine, then tap Resume.")
                    return
                }

                val chunk = pending.subList(cursor, min(cursor + Mode22Protocol.SCAN_CHUNK_SIZE, pending.size))
                var linkDown = false
                connectionManager.withExclusiveSession {
                    connectionManager.ensureHeader(Mode22Protocol.PCM_HEADER)
                    for (did in chunk) {
                        currentCoroutineContext().ensureActive()
                        if (!connectionManager.isConnected) {
                            linkDown = true
                            break
                        }
                        _state.update { it.copy(currentDid = did) }
                        val reply = probe(did, Mode22Protocol.REQUEST_TIMEOUT_MS)
                        // A cancel during the blocking request must not leak a result into a
                        // newly started scan.
                        currentCoroutineContext().ensureActive()
                        record(did, reply)
                    }
                }
                cursor += chunk.size
                persist(file)
                if (linkDown || connectionManager.connectionState.value != ConnectionState.CONNECTED) {
                    pause(file, "Adapter link lost. Reconnect the adapter, then tap Resume — the scan continues from here.")
                    return
                }
                publishProgress(file, total, pending.size, cursor, runStart)
                // Give the polling loop a turn between chunks.
                delay(20L)
            }

            // Retry the unanswered DIDs once, at the end of the range.
            val retries = results.values
                .filter { it.status == DidStatus.TIMEOUT }
                .map { it.did }
                .sorted()
            if (retries.isNotEmpty()) {
                _state.update {
                    it.copy(statusMessage = "Retrying ${retries.size} unanswered DID(s)...")
                }
            }
            for (chunk in retries.chunked(Mode22Protocol.SCAN_CHUNK_SIZE)) {
                currentCoroutineContext().ensureActive()
                if (!awaitEngineRunning()) {
                    pause(file, "Engine stopped or live data went stale. Restart the engine, then tap Resume.")
                    return
                }
                var linkDown = false
                connectionManager.withExclusiveSession {
                    connectionManager.ensureHeader(Mode22Protocol.PCM_HEADER)
                    for (did in chunk) {
                        currentCoroutineContext().ensureActive()
                        if (!connectionManager.isConnected) {
                            linkDown = true
                            break
                        }
                        _state.update { it.copy(currentDid = did) }
                        val reply = probe(did, Mode22Protocol.RETRY_TIMEOUT_MS)
                        currentCoroutineContext().ensureActive()
                        record(did, reply)
                    }
                }
                persist(file)
                if (linkDown || connectionManager.connectionState.value != ConnectionState.CONNECTED) {
                    pause(file, "Adapter link lost while retrying timeouts. Reconnect, then tap Resume.")
                    return
                }
                publishProgress(file, total, pending.size, pending.size, runStart)
                delay(20L)
            }

            persist(file)
            val finalCounts = counts()
            _state.update {
                it.copy(
                    phase = ExplorerPhase.FINISHED,
                    currentDid = null,
                    canResume = false,
                    pauseReason = null,
                    completedDids = total,
                    positiveCount = finalCounts.positive,
                    negativeCount = finalCounts.negative,
                    noDataCount = finalCounts.noData,
                    timeoutCount = finalCounts.timeout,
                    errorCount = finalCounts.error,
                    etaMs = 0L,
                    statusMessage = buildString {
                        append(if (resume) "Resumed scan complete: " else "Scan complete: ")
                        append(finalCounts.positive).append(" positive DID(s), ")
                        append(finalCounts.negative).append(" negative, ")
                        append(finalCounts.noData).append(" no-data, ")
                        append(finalCounts.timeout).append(" unanswered. Saved to ")
                        append(file.name).append('.')
                    }
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Mode 22 scan failed", e)
            persist(file)
            _state.update {
                it.copy(
                    phase = ExplorerPhase.PAUSED,
                    currentDid = null,
                    canResume = true,
                    pauseReason = "Scan error: ${e.message}",
                    statusMessage = "Scan paused after an error. Tap Resume to continue."
                )
            }
        }
    }

    /** Waits briefly for a fresh RPM reading (the poller needs the session, which we released). */
    private suspend fun awaitEngineRunning(): Boolean {
        val deadline = clock() + 6000L
        while (true) {
            val rpm = latestReading(ObdPid.ENGINE_RPM)
            val now = clock()
            if (rpm != null && now - rpm.timestamp in 0..3000L) {
                return rpm.rawValue >= Mode22Preconditions.MIN_RPM
            }
            if (connectionManager.connectionState.value != ConnectionState.CONNECTED) return false
            if (now >= deadline) return false
            delay(100L)
        }
    }

    private suspend fun pause(file: File, reason: String) {
        persist(file)
        _state.update {
            it.copy(
                phase = ExplorerPhase.PAUSED,
                currentDid = null,
                canResume = true,
                pauseReason = reason,
                statusMessage = reason
            )
        }
    }

    /**
     * One DID probe. A responsePending (7F 22 78) reply is followed by a short wait and a
     * single re-read; an unresolved pending is reported as TIMEOUT so the end-of-range retry
     * asks once more.
     *
     * Only service 0x22 requests are ever sent to the vehicle. A transport timeout counts in
     * the connection manager's link-health accounting; the polling cycle that runs between
     * chunks resets that counter with ordinary Mode 01 reads, so a healthy link is not torn
     * down by unsupported DIDs (which answer "NO DATA" rather than timing out).
     */
    private suspend fun probe(did: Int, timeoutMs: Long): DidReply {
        var reply = Mode22Protocol.parseReply(did, connectionManager.executeRawCommand(Mode22Protocol.request(did), timeoutMs))
        if (reply.status == DidStatus.PENDING) {
            delay(150L)
            reply = Mode22Protocol.parseReply(did, connectionManager.executeRawCommand(Mode22Protocol.request(did), timeoutMs))
            if (reply.status == DidStatus.PENDING) reply = reply.copy(status = DidStatus.TIMEOUT)
        }
        return reply
    }

    private fun record(did: Int, reply: DidReply) {
        val status = if (reply.status == DidStatus.PENDING) DidStatus.TIMEOUT else reply.status
        val attempts = (results[did]?.attempts ?: 0) + 1
        results[did] = ExplorerResult(
            did = did,
            status = status,
            dataHex = if (status == DidStatus.POSITIVE) reply.dataHex else null,
            nrc = reply.nrc,
            attempts = attempts,
            updatedAtMs = clock()
        )
        if (status == DidStatus.POSITIVE) {
            publishPositives()
            _state.update { it.copy(positiveCount = _positives.value.size) }
        }
    }

    private fun publishProgress(
        file: File,
        total: Int,
        pendingSize: Int,
        cursor: Int,
        runStart: Long
    ) {
        val now = clock()
        val completed = total - (pendingSize - cursor)
        val remaining = (total - completed).coerceAtLeast(0)
        val runElapsed = now - runStart
        val rate = if (runElapsed >= 250L) cursor * 1000f / runElapsed else 0f
        val eta = if (rate > 0.1f) (remaining / rate * 1000f).toLong() else null
        val counts = counts()
        _state.update {
            it.copy(
                phase = ExplorerPhase.SCANNING,
                totalDids = total,
                completedDids = completed,
                positiveCount = counts.positive,
                negativeCount = counts.negative,
                noDataCount = counts.noData,
                timeoutCount = counts.timeout,
                errorCount = counts.error,
                elapsedMs = runElapsed.coerceAtLeast(0L),
                didsPerSecond = rate,
                etaMs = eta,
                scanFilePath = file.absolutePath
            )
        }
    }

    // ------------------------------------------------------------------------------------
    // Watch log
    // ------------------------------------------------------------------------------------

    /** Starts sampling every positive DID round-robin plus the live PIDs at ~2 Hz. */
    fun startWatch() {
        synchronized(lock) {
            if (scanJob?.isActive == true || watchJob?.isActive == true) return
            val dids = _positives.value.map { it.did }
            if (dids.isEmpty()) {
                _state.update { it.copy(statusMessage = "No positive DIDs yet. Run a scan first.") }
                return
            }
            if (connectionManager.connectionState.value != ConnectionState.CONNECTED) {
                _state.update { it.copy(statusMessage = "Connect the adapter (engine running) before recording.") }
                return
            }
            val files = store.createWatchFiles(clock())
            watchSampleCounts.clear()
            _state.update {
                it.copy(
                    phase = ExplorerPhase.WATCHING,
                    isWatching = true,
                    watchElapsedMs = 0L,
                    watchSamples = 0,
                    watchDidRates = dids.associateWith { 0f },
                    watchSamplesPath = files.samples.absolutePath,
                    watchPidsPath = files.pids.absolutePath,
                    statusMessage = "Recording watch log. Follow the step guide below."
                )
            }
            watchJob = scope.launch { runWatch(files, dids) }
        }
    }

    /** Stops recording; the CSVs stay complete up to the last written row. */
    fun stopWatch() {
        synchronized(lock) {
            watchJob?.cancel()
            watchJob = null
        }
        _state.update {
            it.copy(
                phase = ExplorerPhase.FINISHED,
                isWatching = false,
                statusMessage = "Watch log stopped. Share it or pull it with adb."
            )
        }
    }

    private suspend fun runWatch(files: Mode22WatchFiles, dids: List<Int>) {
        val start = clock()
        var index = 0
        var samples = 0
        var lastPidsAt = 0L
        try {
            while (currentCoroutineContext().isActive) {
                val now = clock()
                if (now - start > MAX_WATCH_MS) {
                    finishWatch("Watch log reached the 30 minute cap and stopped.")
                    return
                }
                if (connectionManager.connectionState.value != ConnectionState.CONNECTED) {
                    finishWatch("Watch stopped: adapter link lost. Reconnect and start a new watch log.")
                    return
                }

                // Sample DIDs for a short time budget, then release the adapter so polling can
                // run and the PID CSV can keep its ~2 Hz cadence even on a slow link.
                val chunkStart = clock()
                val rows = mutableListOf<String>()
                connectionManager.withExclusiveSession {
                    connectionManager.ensureHeader(Mode22Protocol.PCM_HEADER)
                    var sampledThisChunk = 0
                    while (sampledThisChunk < Mode22Protocol.SCAN_CHUNK_SIZE &&
                        clock() - chunkStart < WATCH_DID_BUDGET_MS
                    ) {
                        currentCoroutineContext().ensureActive()
                        if (!connectionManager.isConnected) break
                        val did = dids[index]
                        index = (index + 1) % dids.size
                        sampledThisChunk++
                        val reply = probe(did, Mode22Protocol.REQUEST_TIMEOUT_MS)
                        val dataHex = reply.dataHex
                        if (reply.status == DidStatus.POSITIVE && dataHex != null) {
                            val timestamp = clock()
                            rows.add(Mode22Csv.watchRow(timestamp, did, dataHex))
                            samples++
                            watchSampleCounts.merge(did, 1) { previous, one -> previous + one }
                        }
                    }
                }
                store.appendRows(files.samples, rows)

                val pidsAt = clock()
                if (pidsAt - lastPidsAt >= PIDS_INTERVAL_MS - 50L) {
                    val values = Mode22Csv.PID_COLUMNS.associate { column ->
                        column.pid to latestReading(column.pid)?.rawValue
                    }
                    store.appendRows(files.pids, listOf(Mode22Csv.pidsRow(pidsAt, values)))
                    lastPidsAt = pidsAt
                }

                val elapsed = clock() - start
                val seconds = elapsed / 1000f
                _state.update {
                    it.copy(
                        watchElapsedMs = elapsed,
                        watchSamples = samples,
                        watchDidRates = dids.associateWith { did ->
                            if (seconds > 0.5f) (watchSampleCounts[did] ?: 0) / seconds else 0f
                        }
                    )
                }

                val wait = PIDS_INTERVAL_MS - (clock() - lastPidsAt)
                if (wait > 0L) delay(wait)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Mode 22 watch log failed", e)
            finishWatch("Watch stopped after an error: ${e.message}")
        }
    }

    private fun finishWatch(message: String) {
        _state.update {
            it.copy(
                phase = ExplorerPhase.FINISHED,
                isWatching = false,
                statusMessage = message
            )
        }
    }

    // ------------------------------------------------------------------------------------
    // Export
    // ------------------------------------------------------------------------------------

    /** Scan JSON plus the newest watch CSVs, for sharing or an `adb run-as` pull. */
    fun exportFiles(): List<File> {
        val files = mutableListOf<File>()
        (activeScanFile ?: store.latestScanFile())?.takeIf { it.isFile }?.let { files.add(it) }
        val state = _state.value
        val samples = state.watchSamplesPath?.let(::File)?.takeIf { it.isFile }
        val pids = state.watchPidsPath?.let(::File)?.takeIf { it.isFile }
        if (samples != null) files.add(samples)
        if (pids != null) files.add(pids)
        if (samples == null && pids == null) {
            store.latestWatchFiles()?.let { watch ->
                if (watch.samples.isFile) files.add(watch.samples)
                if (watch.pids.isFile) files.add(watch.pids)
            }
        }
        return files.distinctBy { it.absolutePath }
    }

    /** Zips the export files into `cacheDir/trip_exports/` (the app's FileProvider path). */
    fun exportZip(cacheDir: File): File? {
        val files = exportFiles()
        if (files.isEmpty()) return null
        return runCatching {
            store.createZip(File(cacheDir, "trip_exports"), files, "mode22-${store.stamp(clock())}.zip")
        }.getOrNull()
    }

    // ------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------

    private suspend fun persist(file: File) {
        persistMutex.withLock {
            val document = Mode22ScanDocument(
                createdAtMs = scanCreatedAtMs,
                updatedAtMs = clock(),
                preset = scanPreset,
                results = results.values.sortedBy { it.did }
            )
            runCatching { store.saveScan(file, document) }
                .onFailure { Log.w(TAG, "Could not save Mode 22 scan to ${file.name}", it) }
        }
    }

    private fun statuses(): Map<Int, DidStatus> = results.mapValues { it.value.status }

    private fun publishPositives() {
        _positives.value = results.values
            .filter { it.status == DidStatus.POSITIVE }
            .sortedBy { it.did }
    }

    private data class Counts(
        val positive: Int,
        val negative: Int,
        val noData: Int,
        val timeout: Int,
        val error: Int
    )

    private fun counts(): Counts {
        var positive = 0
        var negative = 0
        var noData = 0
        var timeout = 0
        var error = 0
        for (result in results.values) {
            when (result.status) {
                DidStatus.POSITIVE -> positive++
                DidStatus.NEGATIVE -> negative++
                DidStatus.NO_DATA -> noData++
                DidStatus.TIMEOUT, DidStatus.PENDING -> timeout++
                DidStatus.ERROR -> error++
            }
        }
        return Counts(positive, negative, noData, timeout, error)
    }

    companion object {
        private const val TAG = "Mode22Explorer"

        /** One PID row every 500 ms (~2 Hz). */
        private const val PIDS_INTERVAL_MS = 500L

        /** How long one watch chunk may spend sampling DIDs before the adapter is released. */
        private const val WATCH_DID_BUDGET_MS = 350L

        /** Safety cap so a forgotten watch log does not run all night. */
        private const val MAX_WATCH_MS = 30L * 60L * 1000L
    }
}
