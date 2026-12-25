package com.example.zoomies.data.diagnostics

import android.util.Log
import com.example.zoomies.data.model.EcuStatusSnapshot
import com.example.zoomies.data.obd.Elm327Protocol
import com.example.zoomies.data.obd.ObdConnectionManager
import com.example.zoomies.data.obd.PollingScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Quiet once-per-trip ECU status reads.
 *
 * The useful context for the owner's stored P0171 is "how long ago were codes cleared" and
 * "have the fuel-system/O2 monitors completed since then". These counters change slowly, so one
 * read after the trip starts (plus a 0101 re-read every 15 minutes) is enough.
 *
 * Every read takes the adapter's exclusive session and returns nulls for PIDs the supported-PID
 * bitmap says the car does not have. It never touches the Diagnostics screen's loading/status.
 */
class EcuStatusManager(
    private val connectionManager: ObdConnectionManager,
    private val pollingScheduler: PollingScheduler
) {

    /**
     * @param includeCounters false for the 15-minute re-read: only 0101 (MIL, DTC count,
     *   readiness) is needed then, and the slow counters would just add bus time.
     */
    suspend fun readEcuStatus(includeCounters: Boolean = true): EcuStatusSnapshot? {
        if (!connectionManager.isConnected) return null
        return connectionManager.withExclusiveSession { readLocked(includeCounters) }
    }

    private suspend fun readLocked(includeCounters: Boolean): EcuStatusSnapshot? =
        withContext(Dispatchers.IO) {
            try {
                fun supported(code: String): Boolean =
                    pollingScheduler.isPidCodeSupportedByBitmap(code) != false

                var runTime: Long? = null
                var warmUps: Int? = null
                var kmCleared: Int? = null
                var minCleared: Int? = null
                var kmMil: Int? = null
                var minMil: Int? = null

                if (includeCounters) {
                    if (supported("011F")) runTime = readWord("011F")?.toLong()
                    if (supported("0130")) warmUps = readByte("0130")
                    if (supported("0131")) kmCleared = readWord("0131")
                    if (supported("014E")) minCleared = readWord("014E")
                    if (supported("0121")) kmMil = readWord("0121")
                    if (supported("014D")) minMil = readWord("014D")
                }

                val imBytes = if (supported("0101")) {
                    val response = connectionManager.executeRawCommand("0101")
                    Elm327Protocol.parseMode01Response(response, "01")
                } else null
                val milOn = imBytes?.firstOrNull()?.let { (it and 0x80) != 0 }
                val dtcCount = imBytes?.firstOrNull()?.let { it and 0x7F }
                val readiness = parseReadinessMonitors(imBytes)

                if (runTime == null && warmUps == null && kmCleared == null && minCleared == null &&
                    kmMil == null && minMil == null && milOn == null && readiness.isEmpty()
                ) {
                    return@withContext null
                }

                EcuStatusSnapshot(
                    timestampMs = System.currentTimeMillis(),
                    engineRunTimeSeconds = runTime,
                    warmUpsSinceCodesCleared = warmUps,
                    kmSinceCodesCleared = kmCleared,
                    minutesSinceCodesCleared = minCleared,
                    kmWithMilOn = kmMil,
                    minutesWithMilOn = minMil,
                    milOn = milOn,
                    dtcCount = dtcCount,
                    readinessMonitors = readiness
                )
            } catch (e: Exception) {
                Log.w(TAG, "ECU status read failed", e)
                null
            }
        }

    private suspend fun readByte(code: String): Int? {
        val response = connectionManager.executeRawCommand(code)
        return Elm327Protocol.parseMode01Response(response, code.substring(2))?.firstOrNull()
    }

    private suspend fun readWord(code: String): Int? {
        val response = connectionManager.executeRawCommand(code)
        val bytes = Elm327Protocol.parseMode01Response(response, code.substring(2)) ?: return null
        if (bytes.size < 2) return null
        return bytes[0] * 256 + bytes[1]
    }

    companion object {
        private const val TAG = "EcuStatusManager"
    }
}
