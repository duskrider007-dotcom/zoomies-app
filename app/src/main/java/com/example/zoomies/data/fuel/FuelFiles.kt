package com.example.zoomies.data.fuel

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The one place that knows where the fuel log lives and how it is serialised.
 *
 * - `files/fuel/fuel_log.json` — fill-ups plus the tripId to [TripFuel] map.
 * - writes go to `fuel_log.json.tmp` and are renamed into place, so a crash mid-write leaves the
 *   previous log intact rather than a truncated one.
 *
 * [FuelStore] owns the in-memory copy; this reader is also used directly by background jobs
 * (the trip summary worker) that must not construct Android state. Both sides read the same
 * file, so the Workers and the UI can never disagree about a trip's fuel.
 *
 * Reading is deliberately forgiving: a missing, unreadable or corrupt file yields an empty log
 * instead of throwing, and a single bad entry is skipped rather than losing the whole history.
 */
object FuelFiles {

    const val DIR_NAME = "fuel"
    const val FILE_NAME = "fuel_log.json"
    private const val TEMP_SUFFIX = ".tmp"

    fun fuelDir(filesDir: File): File = File(filesDir, DIR_NAME)

    fun logFile(filesDir: File): File = File(fuelDir(filesDir), FILE_NAME)

    /** Reads the log; never throws. Call off the main thread. */
    fun readLog(filesDir: File): FuelLogData {
        val file = logFile(filesDir)
        if (!file.isFile) return FuelLogData()
        return try {
            FuelJson.decode(file.readText())
        } catch (_: Exception) {
            FuelLogData()
        }
    }

    /** The fuel assigned to one trip, or null when the log is missing/corrupt or has no entry. */
    fun readTripFuel(filesDir: File, tripId: String): TripFuel? =
        readLog(filesDir).tripFuel[tripId]

    /**
     * Atomically replaces the log. Throws [java.io.IOException] on failure; callers decide
     * whether that is fatal (the UI store logs it and keeps the in-memory state).
     */
    fun writeLog(filesDir: File, data: FuelLogData) {
        val dir = fuelDir(filesDir)
        if (!dir.exists()) dir.mkdirs()
        val target = logFile(filesDir)
        val temp = File(dir, FILE_NAME + TEMP_SUFFIX)
        temp.writeText(FuelJson.encode(data))
        if (!temp.renameTo(target)) {
            // Some Android filesystems refuse to rename over an existing file.
            target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                throw java.io.IOException("Could not replace ${target.path}")
            }
        }
    }
}

/**
 * JSON codec for [FuelLogData]. Kept separate (and pure) so corrupt-file behaviour is easy to
 * unit-test without any Android classes.
 */
internal object FuelJson {

    private const val VERSION = 1

    /** Reads a string key as null when absent, JSON null or blank (never throws). */
    private fun JSONObject.optNullableString(name: String): String? {
        val value = opt(name) ?: return null
        if (value == JSONObject.NULL) return null
        return value.toString().ifBlank { null }
    }

    fun encode(data: FuelLogData): String {
        val root = JSONObject()
        root.put("version", VERSION)

        val fillUps = JSONArray()
        data.fillUps.sortedBy { it.timestampMs }.forEach { fill ->
            fillUps.put(
                JSONObject().apply {
                    put("id", fill.id)
                    put("timestampMs", fill.timestampMs)
                    put("grade", fill.grade.name)
                    put("octane", fill.octane)
                    fill.brand?.let { put("brand", it) }
                    fill.pricePerLitre?.let { put("pricePerLitre", it) }
                    fill.litres?.let { put("litres", it) }
                    put("filledToFull", fill.filledToFull)
                    fill.note?.let { put("note", it) }
                }
            )
        }
        root.put("fillUps", fillUps)

        val tripFuel = JSONObject()
        data.tripFuel.values.sortedBy { it.tripId }.forEach { fuel ->
            tripFuel.put(
                fuel.tripId,
                JSONObject().apply {
                    put("tripId", fuel.tripId)
                    fuel.fillUpId?.let { put("fillUpId", it) }
                    put("grade", fuel.grade.name)
                    put("octane", fuel.octane)
                    fuel.brand?.let { put("brand", it) }
                    fuel.pricePerLitre?.let { put("pricePerLitre", it) }
                    put("source", fuel.source.name)
                    put("updatedAtMs", fuel.updatedAtMs)
                }
            )
        }
        root.put("tripFuel", tripFuel)
        return root.toString()
    }

    /** Tolerant decoder: entries without the keys the UI needs are skipped, not fatal. */
    fun decode(text: String): FuelLogData {
        val root = JSONObject(text)

        val fillUps = mutableListOf<FuelFillUp>()
        val fillArray = root.optJSONArray("fillUps") ?: JSONArray()
        for (i in 0 until fillArray.length()) {
            val obj = fillArray.optJSONObject(i) ?: continue
            val id = obj.optString("id", "")
            val timestampMs = obj.optLong("timestampMs", -1L)
            if (id.isEmpty() || timestampMs < 0L) continue
            val octane = obj.optInt("octane", -1).takeIf { it > 0 }
            val grade = FuelGrade.resolve(obj.optNullableString("grade"), octane)
            fillUps += FuelFillUp(
                id = id,
                timestampMs = timestampMs,
                grade = grade,
                octane = octane ?: grade.octane ?: 0,
                brand = obj.optNullableString("brand"),
                pricePerLitre = obj.optDouble("pricePerLitre", Double.NaN).takeIf { it.isFinite() },
                litres = obj.optDouble("litres", Double.NaN).takeIf { it.isFinite() },
                filledToFull = obj.optBoolean("filledToFull", true),
                note = obj.optNullableString("note")
            )
        }

        val tripFuel = LinkedHashMap<String, TripFuel>()
        val tripObject = root.optJSONObject("tripFuel") ?: JSONObject()
        tripObject.keys().forEach { key ->
            val obj = tripObject.optJSONObject(key) ?: return@forEach
            val tripId = obj.optString("tripId", key).ifEmpty { return@forEach }
            val octane = obj.optInt("octane", -1).takeIf { it > 0 }
            val grade = FuelGrade.resolve(obj.optNullableString("grade"), octane)
            val source = if (obj.optString("source", FuelSource.AUTO.name) == FuelSource.MANUAL.name) {
                FuelSource.MANUAL
            } else {
                FuelSource.AUTO
            }
            tripFuel[tripId] = TripFuel(
                tripId = tripId,
                fillUpId = obj.optNullableString("fillUpId"),
                grade = grade,
                octane = octane ?: grade.octane ?: 0,
                brand = obj.optNullableString("brand"),
                pricePerLitre = obj.optDouble("pricePerLitre", Double.NaN).takeIf { it.isFinite() },
                source = source,
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        }

        return FuelLogData(fillUps.sortedBy { it.timestampMs }, tripFuel)
    }
}
