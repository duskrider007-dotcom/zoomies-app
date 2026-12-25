package com.example.zoomies.data.mode22

import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.obd.Elm327Protocol
import java.util.Locale
import kotlin.math.abs

/**
 * Outcome of one service 0x22 ReadDataByIdentifier probe.
 *
 * [PENDING] is never persisted: it means the PCM answered "7F 22 78" (responsePending),
 * so the caller must wait briefly and re-read the same DID instead of treating the reply
 * as a final answer.
 */
enum class DidStatus {
    POSITIVE,
    NEGATIVE,
    NO_DATA,
    TIMEOUT,
    ERROR,
    PENDING;

    /** A definitive answer that does not need to be asked again on resume. */
    val isTerminal: Boolean
        get() = this == POSITIVE || this == NEGATIVE || this == NO_DATA
}

/** One DID's latest classified result. */
data class ExplorerResult(
    val did: Int,
    val status: DidStatus,
    val dataHex: String? = null,
    val nrc: Int? = null,
    val attempts: Int = 1,
    val updatedAtMs: Long = 0L
) {
    val didHex: String get() = Mode22Protocol.didHex(did)
    val byteCount: Int get() = Mode22Protocol.hexToBytes(dataHex).size
    val knownLabel: String? get() = Mode22Protocol.knownLabel(did)
    val knownValue: String? get() = Mode22Protocol.knownValueText(did, dataHex)
}

/** Scan prerequisites: adapter up, engine running (fresh RPM), car stationary. */
data class ExplorerPreconditions(
    val adapterConnected: Boolean,
    val engineRunning: Boolean,
    val parked: Boolean,
    val rpm: Float?,
    val speedKph: Float?,
    val message: String?
) {
    val ready: Boolean get() = adapterConnected && engineRunning && parked
}

/** Range presets. Extended is a superset of Quick. */
enum class Mode22Preset(val label: String) {
    QUICK("Quick"),
    EXTENDED("Extended")
}

/** Inclusive DID range. */
data class DidRange(val first: Int, val last: Int) {
    val count: Int get() = last - first + 1
}

/**
 * Everything about Mode 22 DIDs that does not touch Android or Bluetooth: request
 * formatting, reply classification, range iteration/resume and the small known-DID
 * decoders. Pure Kotlin so it is unit-testable on the JVM.
 *
 * SAFETY: the only service this module can produce is 0x22 (ReadDataByIdentifier).
 */
object Mode22Protocol {

    /** Physical PCM header for Mode 22 requests. */
    const val PCM_HEADER = "7E0"

    /** Short per-request wait: an unsupported DID normally answers 7F 22 31 within ~50 ms. */
    const val REQUEST_TIMEOUT_MS = 300L

    /** Slightly longer wait for the end-of-range retry of unanswered DIDs. */
    const val RETRY_TIMEOUT_MS = 600L

    /** Requests per exclusive-session chunk, so normal polling gets a cycle in between. */
    const val SCAN_CHUNK_SIZE = 40

    val QUICK_RANGES: List<DidRange> = listOf(
        DidRange(0x0000, 0x1FFF),
        DidRange(0xDD00, 0xDDFF),
        DidRange(0xF400, 0xF4FF)
    )

    val EXTENDED_RANGES: List<DidRange> = QUICK_RANGES + listOf(
        DidRange(0x2000, 0x3FFF),
        DidRange(0xE000, 0xEFFF)
    )

    fun ranges(preset: Mode22Preset): List<DidRange> =
        if (preset == Mode22Preset.EXTENDED) EXTENDED_RANGES else QUICK_RANGES

    fun count(preset: Mode22Preset): Int = ranges(preset).sumOf { it.count }

    fun dids(preset: Mode22Preset): Sequence<Int> =
        ranges(preset).asSequence().flatMap { (it.first..it.last).asSequence() }

    /**
     * DIDs still to probe for [preset]: anything without a definitive POSITIVE/NEGATIVE/NO_DATA
     * answer. Unanswered (TIMEOUT/ERROR) DIDs stay in the list, which is what makes a resumed
     * scan continue where it left off.
     */
    fun pendingDids(preset: Mode22Preset, statuses: Map<Int, DidStatus>): List<Int> =
        dids(preset).filter { statuses[it]?.isTerminal != true }.toList()

    fun didHex(did: Int): String = String.format(Locale.US, "%04X", did and 0xFFFF)

    /** Request string for a 16-bit DID, e.g. 0x1310 -> "221310". */
    fun request(did: Int): String = "22${didHex(did)}"

    /**
     * Classifies one raw ELM327 reply for [did].
     *
     * Order matters: a positive answer is matched first (positive payload bytes could
     * legitimately contain "7F22"), then a UDS negative response, then adapter messages.
     * Multi-frame ISO-TP replies are joined with [Elm327Protocol.joinMultiFrame].
     */
    fun parseReply(did: Int, raw: String): DidReply {
        if (raw.isBlank()) return DidReply(did, DidStatus.TIMEOUT, raw = raw)
        if (raw.contains("!LINK_DOWN")) return DidReply(did, DidStatus.ERROR, raw = raw)

        val compact = Elm327Protocol.joinMultiFrame(raw)
        if (compact.isBlank()) return DidReply(did, DidStatus.TIMEOUT, raw = raw)

        if (compact.contains("STOPPED") || compact == "?" || compact.endsWith("?") ||
            compact.contains("UNABLETOCONNECT") || compact.contains("ERROR") ||
            compact.contains("BUFFERFULL") || compact.contains("BUSBUSY") ||
            compact.contains("LVRESET")
        ) {
            return DidReply(did, DidStatus.ERROR, raw = raw)
        }
        if (compact.contains("NODATA")) return DidReply(did, DidStatus.NO_DATA, raw = raw)

        // Positive: 62 <DID hi> <DID lo> <data...>
        val positivePrefix = "62${didHex(did)}"
        val positiveIndex = compact.indexOf(positivePrefix)
        if (positiveIndex >= 0) {
            val payload = compact.substring(positiveIndex + positivePrefix.length)
            val evenLength = payload.length - (payload.length % 2)
            return DidReply(did, DidStatus.POSITIVE, dataHex = payload.substring(0, evenLength), raw = raw)
        }

        // Negative: 7F 22 <NRC>. 0x78 is responsePending, not a final answer.
        val nrc = negativeNrc(compact)
        if (nrc != null) {
            return if (nrc == 0x78) {
                DidReply(did, DidStatus.PENDING, nrc = nrc, raw = raw)
            } else {
                DidReply(did, DidStatus.NEGATIVE, nrc = nrc, raw = raw)
            }
        }

        // Non-blank, but neither our response nor a recognisable adapter message: stale or
        // garbled line. Report it as an error rather than inventing a result.
        return DidReply(did, DidStatus.ERROR, raw = raw)
    }

    private fun negativeNrc(compact: String): Int? {
        val idx = compact.indexOf("7F22")
        if (idx < 0 || idx + 6 > compact.length) return null
        return compact.substring(idx + 4, idx + 6).toIntOrNull(16)
    }

    /** Parses an even-length hex string into bytes; odd trailing nibbles are ignored. */
    fun hexToBytes(hex: String?): List<Int> {
        if (hex.isNullOrEmpty()) return emptyList()
        val clean = hex.uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'F' }
        return (0 until clean.length - 1 step 2).map { clean.substring(it, it + 2).toInt(16) }
    }

    /** Human label for the DIDs whose meaning is already known. */
    fun knownLabel(did: Int): String? = when (did) {
        0x03EC -> "Knock retard (already logged)"
        0x1310 -> "Engine oil temp?"
        0xF40C -> "Mode 01 RPM mirror (sanity)"
        else -> null
    }

    /** Rough decoding of a known DID, so the reviewer can sanity-check the scan on the phone. */
    fun knownValueText(did: Int, dataHex: String?): String? {
        val bytes = hexToBytes(dataHex)
        return when (did) {
            0x1310 -> bytes.getOrNull(0)?.let { String.format(Locale.US, "≈ %d °C", it - 40) }
            0x03EC -> if (bytes.size >= 2) {
                val raw16 = ((bytes[0] shl 8) or bytes[1]).toShort()
                String.format(Locale.US, "%.2f° retard", raw16 / 512f)
            } else null
            0xF40C -> mirrorRpm(dataHex)?.let { String.format(Locale.US, "≈ %.0f rpm", it) }
            else -> null
        }
    }

    /** 0xF4xx mirrors Mode 01; 0xF40C carries the same (A*256+B)/4 RPM encoding as 010C. */
    fun mirrorRpm(dataHex: String?): Float? {
        val bytes = hexToBytes(dataHex)
        return if (bytes.size >= 2) ((bytes[0] shl 8) or bytes[1]) / 4f else null
    }
}

/** One classified DID reply (see [Mode22Protocol.parseReply]). */
data class DidReply(
    val did: Int,
    val status: DidStatus,
    val dataHex: String? = null,
    val nrc: Int? = null,
    val raw: String = ""
)

/**
 * Prerequisites evaluation, kept pure so the UI and the scanner agree and it can be tested
 * without a device. "Fresh" means the polling loop produced a reading recently; without that
 * the engine may already be off and RPM 0 would look like a stopped engine.
 */
object Mode22Preconditions {
    const val MIN_RPM = 400f
    const val MAX_SPEED_KPH = 1f
    const val FRESH_MS = 5000L

    fun evaluate(
        adapterConnected: Boolean,
        rpmValue: Float?,
        rpmTimestampMs: Long?,
        speedValue: Float?,
        speedTimestampMs: Long?,
        nowMs: Long
    ): ExplorerPreconditions {
        val rpmFresh = rpmValue != null && rpmTimestampMs != null &&
            rpmTimestampMs <= nowMs && nowMs - rpmTimestampMs <= FRESH_MS
        val speedFresh = speedValue != null && speedTimestampMs != null &&
            speedTimestampMs <= nowMs && nowMs - speedTimestampMs <= FRESH_MS
        val engineRunning = rpmFresh && rpmValue >= MIN_RPM
        val parked = speedFresh && speedValue < MAX_SPEED_KPH
        val message = when {
            !adapterConnected -> "Connect the OBD adapter first: the explorer needs a live link."
            !rpmFresh -> "No fresh RPM reading. Turn the engine on and wait for live data."
            !engineRunning -> "Start the engine: RPM must be at least 400 (warm idle is ideal)."
            !speedFresh -> "No fresh speed reading. Wait for live data."
            !parked -> "Come to a full stop: speed must be 0."
            else -> null
        }
        return ExplorerPreconditions(
            adapterConnected = adapterConnected,
            engineRunning = engineRunning,
            parked = parked,
            rpm = rpmValue?.takeIf { rpmFresh },
            speedKph = speedValue?.takeIf { speedFresh },
            message = message
        )
    }
}

/**
 * CSV layout for the watch log, shared by the writer and the tests.
 *
 * Two files: one row per sampled DID (`timestamp_ms,did_hex,data_hex`) and one row of normal
 * live PIDs at ~2 Hz, so the reviewer can correlate the unknown DIDs against RPM/load.
 */
object Mode22Csv {

    const val WATCH_HEADER = "timestamp_ms,did_hex,data_hex"

    data class PidColumn(val name: String, val pid: ObdPid)

    val PID_COLUMNS: List<PidColumn> = listOf(
        PidColumn("rpm", ObdPid.ENGINE_RPM),
        PidColumn("speed_kph", ObdPid.VEHICLE_SPEED),
        PidColumn("map_kpa", ObdPid.INTAKE_MAP),
        PidColumn("maf_gps", ObdPid.MAF_FLOW_RATE),
        PidColumn("coolant_c", ObdPid.COOLANT_TEMP),
        PidColumn("intake_c", ObdPid.INTAKE_AIR_TEMP),
        PidColumn("timing_adv", ObdPid.TIMING_ADVANCE),
        PidColumn("knock_retard", ObdPid.KNOCK_RETARD),
        PidColumn("stft_pct", ObdPid.SHORT_TERM_FUEL_TRIM_1),
        PidColumn("ltft_pct", ObdPid.LONG_TERM_FUEL_TRIM_1),
        PidColumn("rail_bar", ObdPid.FUEL_RAIL_PRESSURE_DIRECT),
        PidColumn("voltage_v", ObdPid.CONTROL_MODULE_VOLTAGE),
        PidColumn("pedal_pct", ObdPid.ACCEL_PEDAL_D),
        PidColumn("fuel_level_pct", ObdPid.FUEL_TANK_LEVEL),
        PidColumn("fuel_system", ObdPid.FUEL_SYSTEM_STATUS),
        PidColumn("evap_purge_pct", ObdPid.EVAP_PURGE)
    )

    val PIDS_HEADER: String = "timestamp_ms," + PID_COLUMNS.joinToString(",") { it.name }

    fun watchRow(timestampMs: Long, did: Int, dataHex: String): String =
        "$timestampMs,${Mode22Protocol.didHex(did)},$dataHex"

    fun pidsRow(timestampMs: Long, values: Map<ObdPid, Float?>): String = buildString {
        append(timestampMs)
        for (column in PID_COLUMNS) {
            append(',')
            append(number(values[column.pid]))
        }
    }

    /** Compact, locale-independent number for a CSV cell; blank when the PID has no reading. */
    fun number(value: Float?): String {
        if (value == null || !value.isFinite()) return ""
        return if (abs(value - value.toLong()) < 0.005f && abs(value) < 100_000f) {
            value.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", value)
        }
    }
}
