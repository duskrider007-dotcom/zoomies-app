package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.TripSession
import java.io.File

/**
 * The one place that knows where trip files live.
 *
 * Shared by [TripRecorder] (which writes them) and the repository (which reads trip
 * history, e.g. for the daily Mode 06 check), so the layout cannot drift.
 *
 * - `files/trips/<id>.json` — the full trip log, points included.
 * - `files/trips/index/<id>.json` — a small summary sidecar (no points) for fast listing.
 */
object TripFiles {

    const val TRIPS_DIR_NAME = "trips"
    const val INDEX_DIR_NAME = "index"

    fun tripsDir(filesDir: File): File = File(filesDir, TRIPS_DIR_NAME)

    fun indexDir(tripsDir: File): File = File(tripsDir, INDEX_DIR_NAME)

    fun tripFile(tripsDir: File, tripId: String): File = File(tripsDir, "$tripId.json")

    fun indexFile(tripsDir: File, tripId: String): File = File(indexDir(tripsDir), "$tripId.json")

    /**
     * Ids of every full trip file. Only regular files ending in `.json`: `index/` is a directory
     * and an interrupted atomic write leaves a `.tmp` file behind.
     */
    fun listTripIds(tripsDir: File): List<String> =
        tripsDir.listFiles { file ->
            file.isFile && file.name.endsWith(".json") && file.name != "active_trip.json"
        }.orEmpty().map { it.name.removeSuffix(".json") }

    /** Reads one trip's full point log, or null when missing/corrupt. Never call on Main. */
    fun readFullTrip(tripsDir: File, tripId: String): TripSession? = try {
        val file = tripFile(tripsDir, tripId)
        if (file.isFile) TripSession.fromJsonString(file.readText()) else null
    } catch (_: Exception) {
        null
    }

    /**
     * Reads one trip's points-free summary. Prefers the sidecar; falls back to parsing the full
     * file (a trip written before sidecars existed, or a just-finished trip whose sidecar is
     * still queued). Never call on Main.
     */
    fun readSummary(tripsDir: File, tripId: String): TripSession? {
        try {
            val sidecar = indexFile(tripsDir, tripId)
            if (sidecar.isFile) {
                TripSession.fromJsonString(sidecar.readText())?.let { return it }
            }
        } catch (_: Exception) {
            // Corrupt sidecar: fall through to the full trip.
        }
        return readFullTrip(tripsDir, tripId)?.toSummary()
    }

    /** All trip summaries, oldest first by start time. Trips whose files cannot be read are skipped. */
    fun readAllSummaries(tripsDir: File): List<TripSession> =
        listTripIds(tripsDir).mapNotNull { readSummary(tripsDir, it) }
            .sortedBy { it.startTime }
}
