package com.example.zoomies.data.diagnostics

import com.example.zoomies.data.obd.Elm327Protocol
import com.example.zoomies.data.obd.ObdConnectionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

const val NOT_READ = "Not read yet"
const val UNAVAILABLE = "Unavailable"

data class EcuIdentifiers(
    // Placeholders only; real values come from Mode 09 replies. Never show made-up identifiers.
    val vin: String = NOT_READ,
    val ecuName: String = NOT_READ,
    val calibrationId: String = NOT_READ,
    val cvn: String = NOT_READ,
    val protocol: String = NOT_READ,
    val readTimestamp: Long = 0L,
    val statusMessage: String = "Ready to read ECU identifiers"
)

class EcuInfoManager(private val connectionManager: ObdConnectionManager) {

    private val _ecuInfo = MutableStateFlow(EcuIdentifiers())
    val ecuInfo: StateFlow<EcuIdentifiers> = _ecuInfo.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    suspend fun readEcuIdentifiers(): EcuIdentifiers = connectionManager.withExclusiveSession { readEcuIdentifiersLocked() }

    private suspend fun readEcuIdentifiersLocked(): EcuIdentifiers = withContext(Dispatchers.IO) {
        _isLoading.value = true
        try {
            // Read VIN (Mode 09 PID 02)
            val vinResp = connectionManager.executeRawCommand("0902")
            val parsedVin = parseAsciiResponse(vinResp, "4902") ?: ""

            // Read Calibration ID (Mode 09 PID 04)
            val calResp = connectionManager.executeRawCommand("0904")
            val parsedCal = parseAsciiResponse(calResp, "4904") ?: ""

            // Read CVN (Mode 09 PID 06)
            val cvnResp = connectionManager.executeRawCommand("0906")
            val parsedCvn = parseHexResponse(cvnResp, "4906") ?: ""

            // Read ECU Name (Mode 09 PID 0A)
            val nameResp = connectionManager.executeRawCommand("090A")
            val parsedName = parseAsciiResponse(nameResp, "490A") ?: ""

            val info = EcuIdentifiers(
                vin = parsedVin.ifBlank { UNAVAILABLE },
                ecuName = parsedName.ifBlank { UNAVAILABLE },
                calibrationId = parsedCal.ifBlank { UNAVAILABLE },
                cvn = parsedCvn.ifBlank { UNAVAILABLE },
                protocol = connectionManager.adapterInfo.value.protocol.ifBlank { UNAVAILABLE },
                readTimestamp = System.currentTimeMillis(),
                statusMessage = "ECU identification successful"
            )
            _ecuInfo.value = info
            _isLoading.value = false
            info
        } catch (e: Exception) {
            val fallback = _ecuInfo.value.copy(
                readTimestamp = System.currentTimeMillis(),
                statusMessage = "Could not read ECU identifiers: ${e.localizedMessage}"
            )
            _ecuInfo.value = fallback
            _isLoading.value = false
            fallback
        }
    }

    private fun parseAsciiResponse(raw: String, expectedPrefix: String): String? {
        val clean = Elm327Protocol.joinMultiFrame(raw)
        val idx = clean.indexOf(expectedPrefix)
        if (idx == -1) return null

        val hexPayload = clean.substring(idx + expectedPrefix.length)
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < hexPayload.length) {
            val byteHex = hexPayload.substring(i, i + 2)
            val charCode = byteHex.toIntOrNull(16) ?: break
            if (charCode in 32..126) {
                sb.append(charCode.toChar())
            }
            i += 2
        }
        val result = sb.toString().trim()
        return if (result.isNotBlank()) result else null
    }

    private fun parseHexResponse(raw: String, expectedPrefix: String): String? {
        val clean = Elm327Protocol.joinMultiFrame(raw)
        val idx = clean.indexOf(expectedPrefix)
        if (idx == -1) return null

        // First byte after 49 06 is the number of data items; the CVN follows it.
        val hexPayload = clean.substring(idx + expectedPrefix.length).drop(2).take(8)
        if (hexPayload.length < 4) return null

        val formatted = hexPayload.chunked(2).joinToString(" ").uppercase()
        return formatted
    }
}

