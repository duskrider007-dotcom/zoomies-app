package com.example.zoomies.data.diagnostics

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What produced one history entry. */
enum class DiagnosticEntryKind(val label: String) {
    DTC_SCAN("DTC scan"),
    FREEZE_FRAME("Freeze frame"),
    MODE_06("Mode 06 scan")
}

/** One DTC as stored in the history (the full database text is not needed there). */
data class DiagnosticCodeRecord(
    val code: String,
    val title: String,
    val isPending: Boolean = false,
    val isPermanent: Boolean = false
)

data class DiagnosticReadinessRecord(
    val name: String,
    val isAvailable: Boolean,
    val isComplete: Boolean
)

data class DiagnosticMode06Record(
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

data class DiagnosticFreezeFrameRecord(
    val dtcCode: String?,
    val speedKmh: Float?,
    val rpm: Float?,
    val engineLoadPct: Float?,
    val coolantTempC: Float?,
    val intakeMapKpa: Float?,
    val shortTermFuelTrimPct: Float?,
    val longTermFuelTrimPct: Float?,
    val fuelSystemStatus: Float? = null,
    val mafGPerSec: Float? = null,
    val intakeAirTempC: Float? = null,
    val timingAdvanceDeg: Float? = null,
    val baroKpa: Float? = null,
    val moduleVoltageV: Float? = null,
    val isSupported: Boolean,
    val statusMessage: String
)

/**
 * One persisted diagnostic event: a manual DTC scan, a freeze-frame read, or a manual Mode 06
 * scan. Codes/readiness are only present for the kind that produced them.
 */
data class DiagnosticHistoryEntry(
    val timestamp: Long,
    val kind: DiagnosticEntryKind,
    val milStatus: Boolean? = null,
    val statusMessage: String = "",
    val storedCodes: List<DiagnosticCodeRecord> = emptyList(),
    val pendingCodes: List<DiagnosticCodeRecord> = emptyList(),
    val permanentCodes: List<DiagnosticCodeRecord> = emptyList(),
    val readiness: List<DiagnosticReadinessRecord> = emptyList(),
    val mode06: List<DiagnosticMode06Record> = emptyList(),
    val freezeFrame: DiagnosticFreezeFrameRecord? = null,
    /** True for the automatic once-a-day Mode 06 read (not a manual Diagnostics scan). */
    val auto: Boolean = false
) {
    val codeCount: Int get() = storedCodes.size + pendingCodes.size + permanentCodes.size

    /** Compact one-liner for the Diagnostics history list. */
    fun headline(): String = buildString {
        append(kind.label)
        if (auto) append(" (auto)")
        when (kind) {
            DiagnosticEntryKind.DTC_SCAN -> {
                append(" · MIL ").append(if (milStatus == true) "on" else "off")
                append(" · ").append(codeCount).append(" code(s)")
                val codes = (storedCodes + pendingCodes + permanentCodes).map { it.code }
                if (codes.isNotEmpty()) append(" (").append(codes.joinToString(", ")).append(')')
            }

            DiagnosticEntryKind.MODE_06 ->
                append(" · ").append(mode06.size).append(" monitor(s)")

            DiagnosticEntryKind.FREEZE_FRAME ->
                append(" · ").append(freezeFrame?.dtcCode?.let { "DTC $it" } ?: "no DTC stored")
        }
        if (statusMessage.isNotBlank()) append(" · ").append(statusMessage)
    }
}

/**
 * Persists the last [MAX_ENTRIES] diagnostic events to `files/diagnostics/history.json`.
 *
 * The point is that a scan is useful after the app restarts, so the
 * file is written atomically and a corrupt/unreadable file degrades to an empty history rather
 * than crashing a diagnostic screen.
 */
class DiagnosticHistoryStore(private val directory: File) {

    constructor(context: Context) : this(File(context.filesDir, DIRECTORY_NAME))

    private val file = File(directory, FILE_NAME)
    private val mutex = Mutex()
    private var loaded = false

    private val _history = MutableStateFlow<List<DiagnosticHistoryEntry>>(emptyList())
    /** Newest first. Empty until [ensureLoaded] finishes. */
    val history: StateFlow<List<DiagnosticHistoryEntry>> = _history.asStateFlow()

    suspend fun ensureLoaded(): List<DiagnosticHistoryEntry> {
        if (loaded) return _history.value
        return load()
    }

    /** Forces a fresh read from disk. Safe to call often; the file is tiny. */
    suspend fun load(): List<DiagnosticHistoryEntry> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val read = readFromDisk()
            loaded = true
            _history.value = read
            read
        }
    }

    /** Adds one entry and drops the oldest beyond [MAX_ENTRIES]. */
    suspend fun record(entry: DiagnosticHistoryEntry) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = if (loaded) _history.value else readFromDisk()
            val updated = (listOf(entry) + current)
                .sortedByDescending { it.timestamp }
                .take(MAX_ENTRIES)
            writeToDisk(updated)
            loaded = true
            _history.value = updated
        }
    }

    /** Latest entry of any kind, or the newest of one kind. */
    fun latest(kind: DiagnosticEntryKind? = null): DiagnosticHistoryEntry? =
        _history.value.firstOrNull { kind == null || it.kind == kind }

    private fun readFromDisk(): List<DiagnosticHistoryEntry> {
        if (!file.isFile) return emptyList()
        return try {
            val root = JSONObject(file.readText())
            val arr = root.optJSONArray("entries") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { decodeEntry(it) }?.let { add(it) }
                }
            }.sortedByDescending { it.timestamp }.take(MAX_ENTRIES)
        } catch (_: Exception) {
            // Corrupt or half-written file: start over rather than break diagnostics.
            emptyList()
        }
    }

    private fun writeToDisk(entries: List<DiagnosticHistoryEntry>) {
        try {
            directory.mkdirs()
            val root = JSONObject()
                .put("version", 1)
                .put("entries", JSONArray().apply { entries.forEach { put(encodeEntry(it)) } })
            val tmp = File(directory, "$FILE_NAME.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) throw java.io.IOException("rename failed for $FILE_NAME")
            }
        } catch (_: Exception) {
            // Best effort: losing history must never take the scan itself down.
        }
    }

    // ---------------------------------------------------------------------------------------
    // JSON
    // ---------------------------------------------------------------------------------------

    private fun encodeEntry(e: DiagnosticHistoryEntry): JSONObject = JSONObject().apply {
        put("t", e.timestamp)
        put("kind", e.kind.name)
        e.milStatus?.let { put("mil", it) }
        if (e.statusMessage.isNotBlank()) put("status", e.statusMessage)
        if (e.auto) put("auto", true)
        if (e.storedCodes.isNotEmpty()) put("stored", encodeCodes(e.storedCodes))
        if (e.pendingCodes.isNotEmpty()) put("pending", encodeCodes(e.pendingCodes))
        if (e.permanentCodes.isNotEmpty()) put("permanent", encodeCodes(e.permanentCodes))
        if (e.readiness.isNotEmpty()) {
            put(
                "readiness",
                JSONArray().apply {
                    e.readiness.forEach { r ->
                        put(
                            JSONObject()
                                .put("name", r.name)
                                .put("available", r.isAvailable)
                                .put("complete", r.isComplete)
                        )
                    }
                }
            )
        }
        if (e.mode06.isNotEmpty()) {
            put(
                "mode06",
                JSONArray().apply {
                    e.mode06.forEach { m ->
                        put(
                            JSONObject().apply {
                                put("mid", m.mid)
                                put("tid", m.tid)
                                put("name", m.name)
                                put("value", m.value.toDouble())
                                put("min", m.minLimit.toDouble())
                                put("max", m.maxLimit.toDouble())
                                put("unit", m.unit)
                                put("pass", m.passed)
                                m.cylinderNumber?.let { put("cyl", it) }
                            }
                        )
                    }
                }
            )
        }
        e.freezeFrame?.let { f ->
            put(
                "freezeFrame",
                JSONObject().apply {
                    f.dtcCode?.let { put("dtc", it) }
                    f.speedKmh?.let { put("speed", it.toDouble()) }
                    f.rpm?.let { put("rpm", it.toDouble()) }
                    f.engineLoadPct?.let { put("load", it.toDouble()) }
                    f.coolantTempC?.let { put("coolant", it.toDouble()) }
                    f.intakeMapKpa?.let { put("map", it.toDouble()) }
                    f.shortTermFuelTrimPct?.let { put("stft", it.toDouble()) }
                    f.longTermFuelTrimPct?.let { put("ltft", it.toDouble()) }
                    f.fuelSystemStatus?.let { put("fss", it.toDouble()) }
                    f.mafGPerSec?.let { put("maf", it.toDouble()) }
                    f.intakeAirTempC?.let { put("iat", it.toDouble()) }
                    f.timingAdvanceDeg?.let { put("timing", it.toDouble()) }
                    f.baroKpa?.let { put("baro", it.toDouble()) }
                    f.moduleVoltageV?.let { put("volt", it.toDouble()) }
                    put("supported", f.isSupported)
                    put("status", f.statusMessage)
                }
            )
        }
    }

    private fun encodeCodes(codes: List<DiagnosticCodeRecord>): JSONArray = JSONArray().apply {
        codes.forEach { c ->
            put(
                JSONObject()
                    .put("code", c.code)
                    .put("title", c.title)
                    .put("pending", c.isPending)
                    .put("permanent", c.isPermanent)
            )
        }
    }

    private fun decodeEntry(obj: JSONObject): DiagnosticHistoryEntry? {
        val kind = runCatching {
            DiagnosticEntryKind.valueOf(obj.optString("kind"))
        }.getOrNull() ?: return null
        return DiagnosticHistoryEntry(
            timestamp = obj.optLong("t", 0L),
            kind = kind,
            milStatus = if (obj.has("mil")) obj.getBoolean("mil") else null,
            statusMessage = obj.optString("status", ""),
            storedCodes = decodeCodes(obj.optJSONArray("stored")),
            pendingCodes = decodeCodes(obj.optJSONArray("pending")),
            permanentCodes = decodeCodes(obj.optJSONArray("permanent")),
            readiness = decodeReadiness(obj.optJSONArray("readiness")),
            mode06 = decodeMode06(obj.optJSONArray("mode06")),
            freezeFrame = obj.optJSONObject("freezeFrame")?.let { decodeFreezeFrame(it) },
            auto = obj.optBoolean("auto", false)
        )
    }

    private fun decodeCodes(arr: JSONArray?): List<DiagnosticCodeRecord> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val code = o.optString("code")
                if (code.isBlank()) continue
                add(
                    DiagnosticCodeRecord(
                        code = code,
                        title = o.optString("title", ""),
                        isPending = o.optBoolean("pending", false),
                        isPermanent = o.optBoolean("permanent", false)
                    )
                )
            }
        }
    }

    private fun decodeReadiness(arr: JSONArray?): List<DiagnosticReadinessRecord> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name")
                if (name.isBlank()) continue
                add(
                    DiagnosticReadinessRecord(
                        name = name,
                        isAvailable = o.optBoolean("available", false),
                        isComplete = o.optBoolean("complete", false)
                    )
                )
            }
        }
    }

    private fun decodeMode06(arr: JSONArray?): List<DiagnosticMode06Record> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    DiagnosticMode06Record(
                        mid = o.optString("mid"),
                        tid = o.optString("tid"),
                        name = o.optString("name"),
                        value = o.optDouble("value", 0.0).toFloat(),
                        minLimit = o.optDouble("min", 0.0).toFloat(),
                        maxLimit = o.optDouble("max", 0.0).toFloat(),
                        unit = o.optString("unit", ""),
                        passed = o.optBoolean("pass", true),
                        cylinderNumber = if (o.has("cyl")) o.getInt("cyl") else null
                    )
                )
            }
        }
    }

    private fun decodeFreezeFrame(obj: JSONObject): DiagnosticFreezeFrameRecord =
        DiagnosticFreezeFrameRecord(
            dtcCode = obj.optString("dtc").takeIf { it.isNotBlank() },
            speedKmh = obj.nullableFloat("speed"),
            rpm = obj.nullableFloat("rpm"),
            engineLoadPct = obj.nullableFloat("load"),
            coolantTempC = obj.nullableFloat("coolant"),
            intakeMapKpa = obj.nullableFloat("map"),
            shortTermFuelTrimPct = obj.nullableFloat("stft"),
            longTermFuelTrimPct = obj.nullableFloat("ltft"),
            fuelSystemStatus = obj.nullableFloat("fss"),
            mafGPerSec = obj.nullableFloat("maf"),
            intakeAirTempC = obj.nullableFloat("iat"),
            timingAdvanceDeg = obj.nullableFloat("timing"),
            baroKpa = obj.nullableFloat("baro"),
            moduleVoltageV = obj.nullableFloat("volt"),
            isSupported = obj.optBoolean("supported", false),
            statusMessage = obj.optString("status", "")
        )

    private fun JSONObject.nullableFloat(key: String): Float? =
        if (has(key) && !isNull(key)) getDouble(key).toFloat() else null

    companion object {
        const val DIRECTORY_NAME = "diagnostics"
        const val FILE_NAME = "history.json"

        /** Roughly a year of occasional scans; keeps the file tiny. */
        const val MAX_ENTRIES = 200
    }
}
