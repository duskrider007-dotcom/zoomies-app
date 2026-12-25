package com.example.zoomies.data.diagnostics

import com.example.zoomies.data.obd.Elm327Protocol
import com.example.zoomies.data.obd.ObdConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

data class FreezeFrameSnapshot(
    val dtcCode: String? = null,
    val speedKmh: Float? = null,
    val rpm: Float? = null,
    val engineLoadPct: Float? = null,
    val coolantTempC: Float? = null,
    val intakeMapKpa: Float? = null,
    val shortTermFuelTrimPct: Float? = null,
    val longTermFuelTrimPct: Float? = null,
    /** 0203 bank-1 fuel system status (raw code). */
    val fuelSystemStatus: Float? = null,
    val mafGPerSec: Float? = null,
    val intakeAirTempC: Float? = null,
    val timingAdvanceDeg: Float? = null,
    val baroKpa: Float? = null,
    val moduleVoltageV: Float? = null,
    val timestamp: Long = 0L,
    val isSupported: Boolean = false,
    val statusMessage: String = "No freeze frame read yet"
)

class FreezeFrameManager(
    private val connectionManager: ObdConnectionManager,
    /** Keeps each manual freeze-frame read in the diagnostics history. */
    private val historyStore: DiagnosticHistoryStore? = null
) {

    private val _freezeFrame = MutableStateFlow(FreezeFrameSnapshot())
    val freezeFrame: StateFlow<FreezeFrameSnapshot> = _freezeFrame.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    suspend fun readFreezeFrame(): FreezeFrameSnapshot = connectionManager.withExclusiveSession { readFreezeFrameLocked() }

    private suspend fun readFreezeFrameLocked(): FreezeFrameSnapshot = withContext(Dispatchers.IO) {
        _isLoading.value = true
        _freezeFrame.value = _freezeFrame.value.copy(statusMessage = "Reading Mode 02 Freeze Frame snapshot...")

        try {
            // Mode 02 PID 02: DTC that caused required freeze frame data storage
            val dtcResp = connectionManager.executeRawCommand("020200")
            val dtcBytes = parseMode02(dtcResp, "02")

            var dtcStr: String? = null
            if (dtcBytes != null && dtcBytes.size >= 2) {
                val b1 = dtcBytes[0]
                val b2 = dtcBytes[1]
                if (b1 != 0 || b2 != 0) {
                    val prefix = when ((b1 and 0xC0) shr 6) {
                        0 -> "P"; 1 -> "C"; 2 -> "B"; 3 -> "U"; else -> "P"
                    }
                    val d1 = (b1 and 0x30) shr 4
                    val d2 = (b1 and 0x0F)
                    val d3 = (b2 and 0xF0) shr 4
                    val d4 = (b2 and 0x0F)
                    dtcStr = "$prefix$d1%X%X%X".format(d2, d3, d4)
                }
            }

            if (dtcStr == null) {
                val emptySnapshot = FreezeFrameSnapshot(
                    isSupported = true,
                    statusMessage = "No freeze frame data stored (No active DTC trigger).",
                    timestamp = System.currentTimeMillis()
                )
                _freezeFrame.value = emptySnapshot
                historyStore?.record(emptySnapshot.toHistoryEntry())
                _isLoading.value = false
                return@withContext emptySnapshot
            }

            // Read Speed (020D)
            val speedResp = connectionManager.executeRawCommand("020D00")
            val speedBytes = parseMode02(speedResp, "0D")
            val speed = speedBytes?.firstOrNull()?.toFloat()

            // Read RPM (020C)
            val rpmResp = connectionManager.executeRawCommand("020C00")
            val rpmBytes = parseMode02(rpmResp, "0C")
            val rpm = if (rpmBytes != null && rpmBytes.size >= 2) {
                ((rpmBytes[0] * 256) + rpmBytes[1]) / 4f
            } else null

            // Read Engine Load (0204)
            val loadResp = connectionManager.executeRawCommand("020400")
            val loadBytes = parseMode02(loadResp, "04")
            val load = loadBytes?.firstOrNull()?.let { (it * 100f) / 255f }

            // Read Coolant Temp (0205)
            val ectResp = connectionManager.executeRawCommand("020500")
            val ectBytes = parseMode02(ectResp, "05")
            val ect = ectBytes?.firstOrNull()?.let { (it - 40).toFloat() }

            // Read MAP (020B)
            val mapResp = connectionManager.executeRawCommand("020B00")
            val mapBytes = parseMode02(mapResp, "0B")
            val map = mapBytes?.firstOrNull()?.toFloat()

            // Read STFT (0206) & LTFT (0207)
            val stftResp = connectionManager.executeRawCommand("020600")
            val stftBytes = parseMode02(stftResp, "06")
            val stft = stftBytes?.firstOrNull()?.let { (it - 128) * 100f / 128f }

            val ltftResp = connectionManager.executeRawCommand("020700")
            val ltftBytes = parseMode02(ltftResp, "07")
            val ltft = ltftBytes?.firstOrNull()?.let { (it - 128) * 100f / 128f }

            // Additional freeze-frame PIDs shown on the Freeze frame tab and in scan history.
            val fss = parseMode02(connectionManager.executeRawCommand("020300"), "03")?.firstOrNull()?.toFloat()
            val maf = parseMode02(connectionManager.executeRawCommand("021000"), "10")?.let { bytes ->
                if (bytes.size >= 2) (bytes[0] * 256 + bytes[1]) / 100f else null
            }
            val iat = parseMode02(connectionManager.executeRawCommand("020F00"), "0F")
                ?.firstOrNull()?.let { (it - 40).toFloat() }
            val timing = parseMode02(connectionManager.executeRawCommand("020E00"), "0E")
                ?.firstOrNull()?.let { (it - 128) / 2f }
            val baro = parseMode02(connectionManager.executeRawCommand("023300"), "33")?.firstOrNull()?.toFloat()
            val voltage = parseMode02(connectionManager.executeRawCommand("024200"), "42")?.let { bytes ->
                if (bytes.size >= 2) (bytes[0] * 256 + bytes[1]) / 1000f else null
            }

            val snapshot = FreezeFrameSnapshot(
                dtcCode = dtcStr,
                speedKmh = speed,
                rpm = rpm,
                engineLoadPct = load,
                coolantTempC = ect,
                intakeMapKpa = map,
                shortTermFuelTrimPct = stft,
                longTermFuelTrimPct = ltft,
                fuelSystemStatus = fss,
                mafGPerSec = maf,
                intakeAirTempC = iat,
                timingAdvanceDeg = timing,
                baroKpa = baro,
                moduleVoltageV = voltage,
                timestamp = System.currentTimeMillis(),
                isSupported = true,
                statusMessage = "Freeze frame captured for DTC $dtcStr"
            )

            _freezeFrame.value = snapshot
            historyStore?.record(snapshot.toHistoryEntry())
            _isLoading.value = false
            snapshot
        } catch (e: Exception) {
            val err = FreezeFrameSnapshot(
                statusMessage = "Failed to read freeze frame: ${e.localizedMessage}",
                isSupported = false
            )
            _freezeFrame.value = err
            _isLoading.value = false
            err
        }
    }

    /**
     * Parses a Mode 02 reply. Requests are sent as "02 <PID> 00" (frame 0) and the ECU
     * answers "42 <PID> 00 <data...>", so the frame byte must be skipped.
     */
    private fun parseMode02(raw: String, pidHex: String): List<Int>? {
        val hex = Elm327Protocol.joinMultiFrame(raw)
        val prefix = "42${pidHex}00"
        val idx = hex.indexOf(prefix)
        if (idx < 0) return null
        val bytes = hex.substring(idx + prefix.length).chunked(2).mapNotNull { if (it.length == 2) it.toIntOrNull(16) else null }
        return bytes.ifEmpty { null }
    }
}

private fun FreezeFrameSnapshot.toHistoryEntry() = DiagnosticHistoryEntry(
    timestamp = timestamp,
    kind = DiagnosticEntryKind.FREEZE_FRAME,
    statusMessage = statusMessage,
    freezeFrame = DiagnosticFreezeFrameRecord(
        dtcCode = dtcCode,
        speedKmh = speedKmh,
        rpm = rpm,
        engineLoadPct = engineLoadPct,
        coolantTempC = coolantTempC,
        intakeMapKpa = intakeMapKpa,
        shortTermFuelTrimPct = shortTermFuelTrimPct,
        longTermFuelTrimPct = longTermFuelTrimPct,
        fuelSystemStatus = fuelSystemStatus,
        mafGPerSec = mafGPerSec,
        intakeAirTempC = intakeAirTempC,
        timingAdvanceDeg = timingAdvanceDeg,
        baroKpa = baroKpa,
        moduleVoltageV = moduleVoltageV,
        isSupported = isSupported,
        statusMessage = statusMessage
    )
)
