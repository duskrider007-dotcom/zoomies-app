package com.example.zoomies.data.diagnostics

import android.util.Log
import com.example.zoomies.data.model.MisfireSnapshot
import com.example.zoomies.data.obd.Elm327Protocol
import com.example.zoomies.data.obd.ObdConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class Mode06TestResult(
    val mid: String,
    val tid: String,
    val name: String,
    val value: Float,
    val minLimit: Float,
    val maxLimit: Float,
    val unit: String,
    val passed: Boolean,
    val cylinderNumber: Int? = null
)

data class CylinderMisfireSummary(
    val cylinder: Int,
    /** TID $0C: misfire count for the last/current driving cycle. */
    val currentCycleCount: Int? = null,
    val currentCycleLimit: Int? = null,
    /** TID $0B: EWMA misfire count over the last ten driving cycles (0.1·current + 0.9·previous). */
    val historyCount: Int? = null,
    val historyLimit: Int? = null,
    val passed: Boolean = true
) {
    val totalMisfires: Int get() = (currentCycleCount ?: 0) + (historyCount ?: 0)
    val hasMisfires: Boolean get() = (currentCycleCount ?: 0) > 0 || (historyCount ?: 0) > 0
}

/**
 * Outcome of asking the ECU whether it supports the misfire Mode 06 OBDMIDs (06A0).
 *
 * The distinction matters: [Unsupported] is a definitive answer and may be cached for the
 * whole connection, while [Transient] (timeout, dropped link, adapter busy) must not disable
 * logging — the next scheduled read should simply try again.
 */
sealed interface MisfireSupportProbe {
    /** The ECU reported a usable $A0 bitmap; [mids] contains the supported OBDMID numbers. */
    data class Supported(val mids: Set<Int>) : MisfireSupportProbe
    /** Definitive NO DATA or negative response, or a bitmap without $A1–$A5. */
    object Unsupported : MisfireSupportProbe
    /** No trustworthy answer this time (blank, timeout, link down, bus error, garbage). */
    object Transient : MisfireSupportProbe
}

/** OBDMID $A1: the general misfire monitor that covers all cylinders. */
data class MisfireGeneral(
    /** TID $0C count for the last/current driving cycle. */
    val currentCycleCount: Int? = null,
    val currentCycleLimit: Int? = null,
    /** TID $0B ten-driving-cycle EWMA. */
    val tenCycleAverage: Int? = null,
    val tenCycleLimit: Int? = null,
    val passed: Boolean = true
)

class Mode06Manager(
    private val connectionManager: ObdConnectionManager? = null,
    /** Keeps each manual Mode 06 scan in the diagnostics history (automatic reads are skipped). */
    private val historyStore: DiagnosticHistoryStore? = null
) {

    private val _testResults = MutableStateFlow<List<Mode06TestResult>>(emptyList())
    val testResults: StateFlow<List<Mode06TestResult>> = _testResults.asStateFlow()

    private val _misfireSummaries = MutableStateFlow<List<CylinderMisfireSummary>>(emptyList())
    val misfireSummaries: StateFlow<List<CylinderMisfireSummary>> = _misfireSummaries.asStateFlow()

    private val _lastMisfireSnapshot = MutableStateFlow<MisfireSnapshot?>(null)
    /** Latest automatic in-trip misfire read (the dash and trip recording use this). */
    val lastMisfireSnapshot: StateFlow<MisfireSnapshot?> = _lastMisfireSnapshot.asStateFlow()

    /**
     * Whether this connection's ECU supports the misfire Mode 06 MIDs. Null until the first
     * automatic read (or until a reconnect invalidates the previous answer).
     */
    private val _misfireSupported = MutableStateFlow<Boolean?>(null)
    val misfireSupported: StateFlow<Boolean?> = _misfireSupported.asStateFlow()

    // Per-connection cache: a NO DATA / unsupported answer is only trusted for the link it was
    // seen on, so a reconnect (or a different adapter) checks again.
    @Volatile private var supportGeneration = -1L
    @Volatile private var supportedMisfireMids: Set<Int>? = null
    @Volatile private var unsupportedForConnection = false

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _statusMessage = MutableStateFlow("Tap 'Query Mode 06' to read live misfire counters & component monitors.")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    suspend fun readMode06Monitors(): List<Mode06TestResult> {
        val cm = connectionManager ?: return emptyList()
        return cm.withExclusiveSession { readMode06Locked() }
    }

    /**
     * The once-a-day full Mode 06 read used during a trip. It deliberately does NOT touch
     * `isLoading`, `statusMessage` or `testResults`: those belong to the Diagnostics screen and
     * the owner may be looking at them. The misfire summaries are updated because the dash uses
     * them, and the result is persisted to the diagnostics history with `auto = true`.
     */
    suspend fun readFullMode06Quiet(): List<Mode06TestResult> {
        val cm = connectionManager ?: return emptyList()
        if (!cm.isConnected) return emptyList()
        return cm.withExclusiveSession {
            withContext(Dispatchers.IO) {
                try {
                    val parsed = mutableListOf<Mode06TestResult>()
                    for (mid in MISFIRE_MIDS) {
                        val resp = cm.executeRawCommand("06$mid", timeoutMs = 1800L)
                        parseMode06Hex(resp, parsed)
                    }
                    val generalResp = cm.executeRawCommand("06", timeoutMs = 2500L)
                    if (generalResp.contains("46") && !generalResp.contains("NODATA") && !generalResp.contains("?")) {
                        parseMode06Hex(generalResp, parsed)
                    } else {
                        for (mid in listOf("01", "02", "21", "31", "B1")) {
                            val resp = cm.executeRawCommand("06$mid", timeoutMs = 1500L)
                            parseMode06Hex(resp, parsed)
                        }
                    }
                    val unique = parsed.distinctBy { "${it.mid}_${it.tid}" }
                    val summaries = extractMisfireSummaries(unique)
                    _misfireSummaries.value = summaries
                    val general = extractMisfireGeneral(unique)
                    if (general != null) {
                        _lastMisfireSnapshot.value = MisfireSnapshot(
                            timestampMs = System.currentTimeMillis(),
                            cylinders = summaries,
                            allCylindersCurrentCycle = general.currentCycleCount
                        )
                    }
                    historyStore?.record(
                        DiagnosticHistoryEntry(
                            timestamp = System.currentTimeMillis(),
                            kind = DiagnosticEntryKind.MODE_06,
                            statusMessage = "Daily automatic Mode 06 read (${unique.size} monitors)",
                            mode06 = unique.map { result ->
                                DiagnosticMode06Record(
                                    mid = result.mid,
                                    tid = result.tid,
                                    name = result.name,
                                    value = result.value,
                                    minLimit = result.minLimit,
                                    maxLimit = result.maxLimit,
                                    unit = result.unit,
                                    passed = result.passed,
                                    cylinderNumber = result.cylinderNumber
                                )
                            },
                            auto = true
                        )
                    )
                    unique
                } catch (e: Exception) {
                    Log.w(TAG, "Daily Mode 06 read failed", e)
                    emptyList()
                }
            }
        }
    }

    /**
     * Quiet, fast misfire-only read used while a trip is recording.
     *
     * Takes the adapter exclusively (so it can never interleave with a polling cycle or a
     * manual Diagnostics scan) and only updates [misfireSummaries], [lastMisfireSnapshot] and
     * [misfireSupported]. It deliberately leaves `isLoading`, `statusMessage` and `testResults`
     * alone: those belong to the manual scan UI.
     *
     * On the first read of a connection it asks 06A0 whether $A1–$A5 are supported. A definitive
     * NO DATA / negative answer disables automatic reads until the link is re-established; a
     * transient failure (timeout, dropped link, bus error) caches nothing, so the scheduler can
     * simply try again.
     */
    suspend fun readMisfireCounters(): MisfireSnapshot? {
        val cm = connectionManager ?: return null
        if (!cm.isConnected) return null
        return cm.withExclusiveSession { readMisfireCountersLocked(cm) }
    }

    private suspend fun readMisfireCountersLocked(cm: ObdConnectionManager): MisfireSnapshot? =
        withContext(Dispatchers.IO) {
            // A new link means any earlier "unsupported" answer no longer applies.
            if (cm.sessionGeneration != supportGeneration) {
                supportGeneration = cm.sessionGeneration
                supportedMisfireMids = null
                unsupportedForConnection = false
                _misfireSupported.value = null
            }
            if (unsupportedForConnection || !cm.isConnected) return@withContext null

            try {
                if (supportedMisfireMids == null) {
                    val supportReply = cm.executeRawCommand("06A0", timeoutMs = MISFIRE_TIMEOUT_MS)
                    val probe = probeMisfireSupport(supportReply)
                    if (!applySupportProbe(probe)) {
                        if (probe is MisfireSupportProbe.Unsupported) {
                            Log.d(TAG, "ECU reports no misfire Mode 06 MIDs; automatic reads disabled for this link")
                        } else {
                            Log.d(TAG, "Misfire support probe was transient; will retry")
                        }
                        return@withContext null
                    }
                }

                val records = mutableListOf<Mode06TestResult>()
                for (mid in MISFIRE_MIDS) {
                    val resp = cm.executeRawCommand("06$mid", timeoutMs = MISFIRE_TIMEOUT_MS)
                    parseMode06Hex(resp, records)
                }
                if (records.isEmpty()) return@withContext null

                val summaries = extractMisfireSummaries(records)
                val general = extractMisfireGeneral(records)
                _misfireSummaries.value = summaries

                val snapshot = MisfireSnapshot(
                    timestampMs = System.currentTimeMillis(),
                    cylinders = summaries,
                    allCylindersCurrentCycle = general?.currentCycleCount
                )
                _lastMisfireSnapshot.value = snapshot
                snapshot
            } catch (e: Exception) {
                Log.w(TAG, "Automatic misfire read failed", e)
                null
            }
        }

    private suspend fun readMode06Locked(): List<Mode06TestResult> = withContext(Dispatchers.IO) {
        val cm = connectionManager ?: return@withContext emptyList()
        _isLoading.value = true
        _statusMessage.value = "Querying Mode 06 misfire counters & component monitors from ECU..."

        if (!cm.isConnected) {
            _statusMessage.value = "OBD-II adapter not connected. Connect via Bluetooth first."
            _isLoading.value = false
            return@withContext emptyList()
        }

        try {
            val parsedResults = mutableListOf<Mode06TestResult>()

            // 1. Query the misfire OBDMIDs. Per SAE J1979 / ISO 15031-5: $A0 is the supported
            // OBDMID bitmap, $A1 is the general (all-cylinder) monitor, $A2–$A5 are cylinders
            // 1–4 (… $AD = cylinder 12). $A0 itself carries no test value, so it is not parsed
            // as a record here.
            for (mid in MISFIRE_MIDS) {
                val resp = cm.executeRawCommand("06$mid", timeoutMs = 1800L)
                parseMode06Hex(resp, parsedResults)
            }

            // 2. Also query common emission monitors ($01, $02, $21, $31, $B1) or general Mode 06
            val generalResp = cm.executeRawCommand("06", timeoutMs = 2500L)
            if (generalResp.contains("46") && !generalResp.contains("NODATA") && !generalResp.contains("?")) {
                parseMode06Hex(generalResp, parsedResults)
            } else {
                val emissionMids = listOf("01", "02", "21", "31", "B1")
                for (mid in emissionMids) {
                    val resp = cm.executeRawCommand("06$mid", timeoutMs = 1500L)
                    parseMode06Hex(resp, parsedResults)
                }
            }

            // Deduplicate records by MID + TID
            val uniqueResults = parsedResults.distinctBy { "${it.mid}_${it.tid}" }
            _testResults.value = uniqueResults

            // 3. Extract cylinder misfire summaries
            val summaries = extractMisfireSummaries(uniqueResults)
            _misfireSummaries.value = summaries

            val misfiringCyls = summaries.filter { it.hasMisfires }
            val status = when {
                misfiringCyls.isNotEmpty() -> {
                    val details = misfiringCyls.joinToString(", ") {
                        val curr = it.currentCycleCount ?: 0
                        val ewma = it.historyCount ?: 0
                        "Cyl ${it.cylinder}: $curr current, $ewma 10-cycle avg"
                    }
                    "⚠️ Misfires detected! ($details)"
                }
                summaries.isNotEmpty() -> {
                    "All ${summaries.size} cylinders verified 0 misfires (healthy). ${uniqueResults.size} Mode 06 monitors read."
                }
                uniqueResults.isNotEmpty() -> {
                    "Read ${uniqueResults.size} Mode 06 test monitors."
                }
                else -> {
                    "Mode 06 query returned no data. Ensure vehicle ignition is in ON/RUN position."
                }
            }
            _statusMessage.value = status
            _isLoading.value = false
            // Only the manual scan is persisted; the quiet in-trip misfire reads are not scans.
            historyStore?.record(
                DiagnosticHistoryEntry(
                    timestamp = System.currentTimeMillis(),
                    kind = DiagnosticEntryKind.MODE_06,
                    statusMessage = status,
                    mode06 = uniqueResults.map { result ->
                        DiagnosticMode06Record(
                            mid = result.mid,
                            tid = result.tid,
                            name = result.name,
                            value = result.value,
                            minLimit = result.minLimit,
                            maxLimit = result.maxLimit,
                            unit = result.unit,
                            passed = result.passed,
                            cylinderNumber = result.cylinderNumber
                        )
                    }
                )
            )
            uniqueResults
        } catch (e: Exception) {
            _statusMessage.value = "Mode 06 query error: ${e.localizedMessage}"
            _isLoading.value = false
            emptyList()
        }
    }

    /**
     * Parses raw ELM327 responses for Mode 06 (Service 46).
     *
     * Each positive response is parsed from its record boundary and the scan then resumes
     * *after* everything that was already consumed. Re-scanning from `start + 2` (the old
     * behaviour) could find the byte 0x46 inside a record's value/limit fields and fabricate
     * extra records from the middle of a payload.
     *
     * Handles ISO 15765-4 CAN multi-frame lines ("0: 46 ...", "1: ..."), several ECU replies
     * in one string, and single-frame lines, via [Elm327Protocol.joinMultiFrame] and
     * [Elm327Protocol.cleanResponse].
     */
    fun parseMode06Hex(rawResponse: String, outList: MutableList<Mode06TestResult>) {
        if (rawResponse.isBlank() || rawResponse.contains("NODATA", ignoreCase = true) ||
            rawResponse.contains('?')
        ) {
            return
        }

        // Reassemble multi-frame lines into one contiguous hex string.
        val joined = Elm327Protocol.joinMultiFrame(rawResponse)
        val clean = Elm327Protocol.cleanResponse(joined).replace(" ", "").uppercase()

        var pos = clean.indexOf(RESPONSE_PREFIX)
        while (pos != -1) {
            var i = pos + RESPONSE_PREFIX.length
            var parsedAny = false

            // Standard CAN Mode 06 record: 9 bytes = 18 hex chars
            // [MID: 2][TID: 2][UASID: 2][Value: 4][MinLimit: 4][MaxLimit: 4]
            while (i + RECORD_HEX_LENGTH <= clean.length) {
                val recordHex = clean.substring(i, i + RECORD_HEX_LENGTH)
                if (!isRecord(recordHex)) break
                addRecord(recordHex, outList)
                i += RECORD_HEX_LENGTH
                parsedAny = true
            }

            // Never look inside a payload that was just parsed. If the very first thing after
            // the response ID was not a record, skip the ID itself and keep looking.
            pos = clean.indexOf(RESPONSE_PREFIX, if (parsedAny) i else pos + RESPONSE_PREFIX.length)
        }
    }

    private fun isRecord(recordHex: String): Boolean {
        if (!recordHex.all { it in HEX_DIGITS }) return false
        val midHex = recordHex.substring(0, 2)
        // Padding bytes are 00; "46" here would be a payload value being mistaken for a new
        // response (the case this parser must never do).
        return midHex != "00" && midHex != RESPONSE_PREFIX
    }

    private fun addRecord(recordHex: String, outList: MutableList<Mode06TestResult>) {
        val midHex = recordHex.substring(0, 2)
        val tidHex = recordHex.substring(2, 4)
        val valHex = recordHex.substring(6, 10).toIntOrNull(16) ?: return
        val minHex = recordHex.substring(10, 14).toIntOrNull(16) ?: return
        val maxHex = recordHex.substring(14, 18).toIntOrNull(16) ?: return

        outList.add(
            Mode06TestResult(
                mid = "\$$midHex",
                tid = "\$$tidHex",
                name = getMonitorName(midHex, tidHex),
                value = valHex.toFloat(),
                minLimit = minHex.toFloat(),
                maxLimit = maxHex.toFloat(),
                unit = getMonitorUnit(midHex, tidHex),
                passed = valHex in minHex..maxHex,
                cylinderNumber = getCylinderNumber(midHex)
            )
        )
    }

    /**
     * Classifies a 06A0 reply.
     *
     * - [MisfireSupportProbe.Supported]: a usable $A0 bitmap with at least one of $A1–$A5 set.
     * - [MisfireSupportProbe.Unsupported]: NO DATA, a negative response (7F 06 xx), or a valid
     *   bitmap with none of $A1–$A5 set. Safe to cache for the whole connection.
     * - [MisfireSupportProbe.Transient]: blank/timeout, link down, "?", STOPPED/BUS BUSY/CAN
     *   ERROR, or an unparseable reply. Must not disable logging; retry later.
     */
    fun probeMisfireSupport(rawResponse: String): MisfireSupportProbe {
        if (rawResponse.isBlank()) return MisfireSupportProbe.Transient

        // Strip framing but keep words like STOPPED (cleanResponse would delete them).
        val compact = rawResponse.uppercase()
            .replace("\r", "")
            .replace("\n", "")
            .replace(" ", "")
            .replace(">", "")
        if (compact.isBlank() || compact.contains("LINK_DOWN") || compact.contains("STOPPED") ||
            compact.contains("BUSY") || compact.contains("ERROR") ||
            compact.contains("UNABLETOCONNECT") || compact.contains("BUFFERFULL") ||
            compact == "?" || compact.endsWith("?")
        ) {
            return MisfireSupportProbe.Transient
        }

        // Definitive answers. "7F06" is a Mode 06 negative response (e.g. 7F 06 12).
        if (compact.contains("7F06")) return MisfireSupportProbe.Unsupported
        if (compact.contains("NODATA")) return MisfireSupportProbe.Unsupported

        val idx = compact.indexOf("46A0")
        if (idx < 0) return MisfireSupportProbe.Transient
        val payload = compact.substring(idx + 4)
        val bytes = (0 until 4).mapNotNull { offset ->
            val end = offset * 2 + 2
            if (end <= payload.length) payload.substring(offset * 2, end).toIntOrNull(16) else null
        }
        if (bytes.size < 4) return MisfireSupportProbe.Transient

        val supported = mutableSetOf<Int>()
        for (byteIndex in 0 until 4) {
            for (bit in 0 until 8) {
                if ((bytes[byteIndex] shr (7 - bit)) and 1 == 1) {
                    supported.add(0xA1 + byteIndex * 8 + bit)
                }
            }
        }
        return if (MISFIRE_MID_NUMBERS.none { it in supported }) {
            MisfireSupportProbe.Unsupported
        } else {
            MisfireSupportProbe.Supported(supported)
        }
    }

    /**
     * Applies a support probe to the per-connection cache. Returns true when the caller may
     * proceed with the $A1–$A5 reads. A [MisfireSupportProbe.Transient] result leaves the cache
     * untouched (nothing is remembered and reads stay enabled), so the next attempt probes again.
     */
    internal fun applySupportProbe(probe: MisfireSupportProbe): Boolean = when (probe) {
        is MisfireSupportProbe.Supported -> {
            supportedMisfireMids = probe.mids
            _misfireSupported.value = true
            true
        }
        MisfireSupportProbe.Unsupported -> {
            supportedMisfireMids = null
            unsupportedForConnection = true
            _misfireSupported.value = false
            false
        }
        MisfireSupportProbe.Transient -> false
    }

    /** Test/diagnostic view: true once a definitive "unsupported" answer was cached. */
    internal val isMisfireUnsupportedForConnection: Boolean
        get() = unsupportedForConnection

    /**
     * Builds the per-cylinder summaries: TID $0C is the current/last drive cycle count and
     * TID $0B is the ten-drive-cycle EWMA. Values that the ECU did not report stay null rather
     * than becoming a fake zero.
     */
    fun extractMisfireSummaries(records: List<Mode06TestResult>): List<CylinderMisfireSummary> {
        val cylinders = records.mapNotNull { it.cylinderNumber }.distinct().sorted()
        return cylinders.mapNotNull { cyl ->
            val cylRecords = records.filter { it.cylinderNumber == cyl }
            val currentRec = cylRecords.find { it.tid.equals("\$0C", ignoreCase = true) }
            val historyRec = cylRecords.find { it.tid.equals("\$0B", ignoreCase = true) }
            if (currentRec == null && historyRec == null) {
                null
            } else {
                CylinderMisfireSummary(
                    cylinder = cyl,
                    currentCycleCount = currentRec?.value?.toInt(),
                    currentCycleLimit = currentRec?.maxLimit?.toInt(),
                    historyCount = historyRec?.value?.toInt(),
                    historyLimit = historyRec?.maxLimit?.toInt(),
                    passed = (currentRec?.passed ?: true) && (historyRec?.passed ?: true)
                )
            }
        }
    }

    /** $A1 general monitor (TID $0C current cycle, TID $0B ten-cycle EWMA); null when absent. */
    fun extractMisfireGeneral(records: List<Mode06TestResult>): MisfireGeneral? {
        val general = records.filter { it.mid.equals("\$A1", ignoreCase = true) }
        val currentRec = general.find { it.tid.equals("\$0C", ignoreCase = true) }
        val historyRec = general.find { it.tid.equals("\$0B", ignoreCase = true) }
        if (currentRec == null && historyRec == null) return null
        return MisfireGeneral(
            currentCycleCount = currentRec?.value?.toInt(),
            currentCycleLimit = currentRec?.maxLimit?.toInt(),
            tenCycleAverage = historyRec?.value?.toInt(),
            tenCycleLimit = historyRec?.maxLimit?.toInt(),
            passed = (currentRec?.passed ?: true) && (historyRec?.passed ?: true)
        )
    }

    /**
     * OBDMID → cylinder. Per SAE J1979: $A1 is the general (all-cylinder) monitor and $A2 …
     * $AD are cylinders 1 … 12. $A0 is the supported-OBDMID bitmap.
     */
    private fun getCylinderNumber(mid: String): Int? {
        val upper = mid.uppercase()
        if (upper.length != 2 || upper[0] != 'A') return null
        val number = upper[1].digitToIntOrNull(16) ?: return null
        return if (number in 0x2..0xD) number - 1 else null
    }

    private fun isMisfireMid(mid: String): Boolean =
        mid.uppercase() == "A1" || getCylinderNumber(mid) != null

    private fun getMonitorName(mid: String, tid: String): String {
        val cyl = getCylinderNumber(mid)
        if (cyl != null) {
            return when (tid.uppercase()) {
                "0C" -> "Cylinder $cyl Misfire Count (Current Drive Cycle)"
                "0B" -> "Cylinder $cyl Misfire Count (10-Cycle Average)"
                "80" -> "Cylinder $cyl Misfire Rate"
                else -> "Cylinder $cyl Misfire Monitor (TID $$tid)"
            }
        }
        return when (mid.uppercase()) {
            "A1" -> when (tid.uppercase()) {
                "0C" -> "All Cylinders Misfire Count (Current Drive Cycle)"
                "0B" -> "All Cylinders Misfire Count (10-Cycle Average)"
                else -> "General Misfire Monitor (TID $$tid)"
            }
            "A0" -> "Supported Misfire OBDMIDs \$A1–\$C0 (bitmap)"
            "01" -> "O2 Sensor Bank 1 Sensor 1 Wideband Current"
            "02" -> "O2 Sensor Bank 1 Sensor 2 Post-Cat Voltage"
            "05", "06" -> "O2 Sensor Bank 1 Heater Monitor"
            "21" -> "Catalyst Monitor Bank 1 (Skyactiv-G)"
            "31" -> "EVAP Pressure Decay / Leak Detection"
            "32" -> "EVAP Purge Flow Monitor"
            "B1" -> "Variable Valve Timing (Dual S-VT Phase Error)"
            else -> "Monitor $$mid Test $$tid"
        }
    }

    private fun getMonitorUnit(mid: String, tid: String): String {
        if (isMisfireMid(mid)) return "cnt"
        return when (mid.uppercase()) {
            "01", "02" -> "mV"
            "05", "06" -> "mA"
            "21" -> "ratio"
            "31", "32" -> "Pa"
            "B1" -> "deg"
            else -> ""
        }
    }

    companion object {
        private const val TAG = "Mode06Manager"
        private const val RESPONSE_PREFIX = "46"
        private const val RECORD_HEX_LENGTH = 18
        private const val MISFIRE_TIMEOUT_MS = 800L
        private const val HEX_DIGITS = "0123456789ABCDEF"
        /** $A1 general + $A2–$A5 cylinders 1–4 on this car (… $AD = cylinder 12). */
        private val MISFIRE_MIDS = listOf("A1", "A2", "A3", "A4", "A5")
        private val MISFIRE_MID_NUMBERS = listOf(0xA1, 0xA2, 0xA3, 0xA4, 0xA5)
    }
}
