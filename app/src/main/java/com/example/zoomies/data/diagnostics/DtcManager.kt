package com.example.zoomies.data.diagnostics

import com.example.zoomies.data.model.DtcCode
import com.example.zoomies.data.model.ReadinessMonitor
import com.example.zoomies.data.obd.Elm327Protocol
import com.example.zoomies.data.obd.ObdConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class DiagnosticScanResult(
    val isScanning: Boolean = false,
    val milStatus: Boolean = false,
    val storedCodes: List<DtcCode> = emptyList(),
    val pendingCodes: List<DtcCode> = emptyList(),
    val permanentCodes: List<DtcCode> = emptyList(),
    // Empty until a scan actually reads PID 0101; never show placeholder monitor states.
    val readinessMonitors: List<ReadinessMonitor> = emptyList(),
    val lastScanTimestamp: Long = 0L,
    val statusMessage: String = "No scan performed"
)

fun getDefaultReadinessMonitors(): List<ReadinessMonitor> = listOf(
    ReadinessMonitor("Misfire Monitor", isAvailable = true, isComplete = false),
    ReadinessMonitor("Fuel System Monitor", isAvailable = true, isComplete = false),
    ReadinessMonitor("Comprehensive Components", isAvailable = true, isComplete = false),
    ReadinessMonitor("Catalyst Monitor", isAvailable = true, isComplete = false),
    ReadinessMonitor("Heated Catalyst", isAvailable = false, isComplete = false),
    ReadinessMonitor("Evaporative System", isAvailable = true, isComplete = false),
    ReadinessMonitor("Secondary Air System", isAvailable = false, isComplete = false),
    ReadinessMonitor("A/C Refrigerant", isAvailable = false, isComplete = false),
    ReadinessMonitor("Oxygen Sensor", isAvailable = true, isComplete = false),
    ReadinessMonitor("Oxygen Sensor Heater", isAvailable = true, isComplete = false),
    ReadinessMonitor("EGR / VVT System", isAvailable = true, isComplete = false)
)

class DtcManager(
    private val connectionManager: ObdConnectionManager,
    /** Keeps every manual scan so it survives a restart and stays visible in Diagnostics. */
    private val historyStore: DiagnosticHistoryStore? = null
) {

    private val _scanResult = MutableStateFlow(DiagnosticScanResult())
    val scanResult: StateFlow<DiagnosticScanResult> = _scanResult.asStateFlow()

    /** Holds the adapter for the whole scan so live polling cannot interleave commands. */
    suspend fun scanDtc(): DiagnosticScanResult = connectionManager.withExclusiveSession { scanDtcLocked() }

    private suspend fun scanDtcLocked(): DiagnosticScanResult = withContext(Dispatchers.IO) {
        _scanResult.value = _scanResult.value.copy(isScanning = true, statusMessage = "Reading MIL status, DTCs & I/M readiness...")

        try {
            // 1. Check MIL status and I/M readiness (Mode 01 PID 01)
            val imResponse = connectionManager.executeRawCommand("0101")
            val imBytes = Elm327Protocol.parseMode01Response(imResponse, "01")
            val milOn = if (imBytes != null && imBytes.isNotEmpty()) {
                (imBytes[0] and 0x80) != 0
            } else {
                false
            }

            val monitors = parseReadinessMonitors(imBytes)

            // 2. Read Confirmed Stored Codes (Mode 03)
            val mode03Response = connectionManager.executeRawCommand("03")
            val storedHexList = Elm327Protocol.parseDtcResponse(mode03Response)
            val storedDtcList = storedHexList.map { DtcDatabase.lookup(it).copy(isPending = false) }

            // 3. Read Pending Codes (Mode 07)
            val mode07Response = connectionManager.executeRawCommand("07")
            val pendingHexList = Elm327Protocol.parseDtcResponse(mode07Response)
            val pendingDtcList = pendingHexList.map { DtcDatabase.lookup(it).copy(isPending = true) }

            // 4. Read Permanent Codes (Mode 0A)
            val mode0aResponse = connectionManager.executeRawCommand("0A")
            val permHexList = Elm327Protocol.parseDtcResponse(mode0aResponse.replace("4A", "43"))
            val permDtcList = permHexList.map { DtcDatabase.lookup(it).copy(isPending = false, isPermanent = true) }

            val totalCount = storedDtcList.size + pendingDtcList.size + permDtcList.size
            val msg = if (totalCount == 0) {
                "All systems verified normal. 0 fault codes detected."
            } else {
                "Found ${storedDtcList.size} confirmed, ${pendingDtcList.size} pending, ${permDtcList.size} permanent."
            }

            val result = DiagnosticScanResult(
                isScanning = false,
                milStatus = milOn || storedDtcList.isNotEmpty(),
                storedCodes = storedDtcList,
                pendingCodes = pendingDtcList,
                permanentCodes = permDtcList,
                readinessMonitors = monitors,
                lastScanTimestamp = System.currentTimeMillis(),
                statusMessage = msg
            )
            _scanResult.value = result
            historyStore?.record(
                DiagnosticHistoryEntry(
                    timestamp = result.lastScanTimestamp,
                    kind = DiagnosticEntryKind.DTC_SCAN,
                    milStatus = result.milStatus,
                    statusMessage = result.statusMessage,
                    storedCodes = result.storedCodes.map { it.toHistoryRecord() },
                    pendingCodes = result.pendingCodes.map { it.toHistoryRecord() },
                    permanentCodes = result.permanentCodes.map { it.toHistoryRecord() },
                    readiness = result.readinessMonitors.map {
                        DiagnosticReadinessRecord(it.name, it.isAvailable, it.isComplete)
                    }
                )
            )
            result
        } catch (e: Exception) {
            val errResult = _scanResult.value.copy(
                isScanning = false,
                statusMessage = "Scan error: ${e.localizedMessage}"
            )
            _scanResult.value = errResult
            errResult
        }
    }

    suspend fun clearDtc(): Boolean = connectionManager.withExclusiveSession { clearDtcLocked() }

    private suspend fun clearDtcLocked(): Boolean = withContext(Dispatchers.IO) {
        _scanResult.value = _scanResult.value.copy(isScanning = true, statusMessage = "Clearing fault codes & resetting MIL...")
        try {
            val res = connectionManager.executeRawCommand("04")
            val clean = Elm327Protocol.cleanResponse(res)
            val success = clean.contains("44") || clean.contains("OK")

            if (success) {
                _scanResult.value = DiagnosticScanResult(
                    isScanning = false,
                    milStatus = false,
                    storedCodes = emptyList(),
                    pendingCodes = emptyList(),
                    permanentCodes = emptyList(),
                    readinessMonitors = _scanResult.value.readinessMonitors,
                    lastScanTimestamp = System.currentTimeMillis(),
                    statusMessage = "Fault codes erased and MIL reset successfully."
                )
            } else {
                _scanResult.value = _scanResult.value.copy(
                    isScanning = false,
                    statusMessage = "Failed to clear codes: $clean"
                )
            }
            success
        } catch (e: Exception) {
            _scanResult.value = _scanResult.value.copy(
                isScanning = false,
                statusMessage = "Clear error: ${e.localizedMessage}"
            )
            false
        }
    }

}

/** Parses the 0101 readiness bytes (shared with the once-per-trip ECU status reads). */
internal fun parseReadinessMonitors(bytes: List<Int>?): List<ReadinessMonitor> {
    // No reply means no readiness information; do not invent monitor states.
        if (bytes == null || bytes.size < 4) return emptyList()
        val byteB = bytes[1]
        val byteC = bytes[2]
        val byteD = bytes[3]

        // In Byte D, 0 = Completed, 1 = Incomplete
        return listOf(
            ReadinessMonitor("Misfire Monitor", isAvailable = (byteB and 0x01) != 0, isComplete = (byteB and 0x10) == 0),
            ReadinessMonitor("Fuel System Monitor", isAvailable = (byteB and 0x02) != 0, isComplete = (byteB and 0x20) == 0),
            ReadinessMonitor("Comprehensive Components", isAvailable = (byteB and 0x04) != 0, isComplete = (byteB and 0x40) == 0),
            ReadinessMonitor("Catalyst Monitor", isAvailable = (byteC and 0x01) != 0, isComplete = (byteD and 0x01) == 0),
            ReadinessMonitor("Heated Catalyst", isAvailable = (byteC and 0x02) != 0, isComplete = (byteD and 0x02) == 0),
            ReadinessMonitor("Evaporative System", isAvailable = (byteC and 0x04) != 0, isComplete = (byteD and 0x04) == 0),
            ReadinessMonitor("Secondary Air System", isAvailable = (byteC and 0x08) != 0, isComplete = (byteD and 0x08) == 0),
            ReadinessMonitor("A/C Refrigerant", isAvailable = (byteC and 0x10) != 0, isComplete = (byteD and 0x10) == 0),
            ReadinessMonitor("Oxygen Sensor", isAvailable = (byteC and 0x20) != 0, isComplete = (byteD and 0x20) == 0),
            ReadinessMonitor("Oxygen Sensor Heater", isAvailable = (byteC and 0x40) != 0, isComplete = (byteD and 0x40) == 0),
            ReadinessMonitor("EGR / VVT System", isAvailable = (byteC and 0x80) != 0, isComplete = (byteD and 0x80) == 0)
        )
}

private fun DtcCode.toHistoryRecord() = DiagnosticCodeRecord(
    code = code,
    title = title,
    isPending = isPending,
    isPermanent = isPermanent
)
