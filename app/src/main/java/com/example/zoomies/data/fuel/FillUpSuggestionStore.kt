package com.example.zoomies.data.fuel

import com.example.zoomies.data.model.TripSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Remembers the parked fuel level at the end of each trip and the current fill-up suggestion.
 *
 * Persisted to `files/fuel/fillup_suggestion.json` (atomic write, tolerant of a corrupt file) so
 * a suggestion survives an app restart and a dismissal is not forgotten. Nothing here ever writes
 * a fill-up: [FillUpDetection.toFuelFillUp] is only used to prefill the confirm sheet.
 */
class FillUpSuggestionStore(private val filesDir: File) {

    private val file = File(FuelFiles.fuelDir(filesDir), FILE_NAME)
    private val mutex = Mutex()
    private var loaded = false

    private val _suggestion = MutableStateFlow<FillUpSuggestion?>(null)
    /** The fill-up awaiting confirmation, or null. */
    val suggestion: StateFlow<FillUpSuggestion?> = _suggestion.asStateFlow()

    private data class State(
        val lastEndLevel: Float? = null,
        val lastEndMs: Long = 0L,
        val lastEndTripId: String? = null,
        val suggestion: FillUpSuggestion? = null,
        val dismissedId: String? = null
    )

    suspend fun ensureLoaded() {
        if (loaded) return
        load()
    }

    suspend fun load() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val state = readState()
                loaded = true
                _suggestion.value = state.suggestion.takeIf { it?.id != state.dismissedId }
            }
        }
    }

    /**
     * Called when a trip finishes: compares this trip's parked start level with the previous
     * trip's parked end level and keeps the latest pending suggestion.
     */
    suspend fun onTripFinished(trip: TripSession): FillUpSuggestion? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readState()
            val startLevel = FillUpDetection.levelAtTripStart(trip.points)
            val endLevel = FillUpDetection.levelAtTripEnd(trip.points)
            val detected = if (state.lastEndTripId != null && state.lastEndTripId != trip.id) {
                FillUpDetection.detect(
                    previousEndLevel = state.lastEndLevel,
                    previousTripEndMs = state.lastEndMs,
                    startLevel = startLevel,
                    thisTripStartMs = trip.startTime
                )
            } else null
            val suggestion = when {
                detected != null && detected.id != state.dismissedId -> detected
                state.suggestion?.id == state.dismissedId -> null
                else -> state.suggestion
            }
            val endMs = trip.endTime ?: trip.points.lastOrNull()?.timestamp ?: trip.startTime
            val hasEndReading = endLevel != null
            val next = state.copy(
                lastEndLevel = endLevel ?: state.lastEndLevel,
                lastEndMs = if (hasEndReading) endMs else state.lastEndMs,
                // Only claim this trip as the "previous" one when it actually had a parked end
                // reading; otherwise keep the last known one with its own time.
                lastEndTripId = if (hasEndReading) trip.id else state.lastEndTripId,
                suggestion = suggestion
            )
            writeState(next)
            loaded = true
            _suggestion.value = suggestion
            suggestion
        }
    }

    /** Remembers that this suggestion was dismissed (or logged); it must not reappear. */
    suspend fun dismiss(suggestionId: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = readState()
            val next = state.copy(dismissedId = suggestionId, suggestion = null)
            writeState(next)
            loaded = true
            _suggestion.value = null
        }
    }

    private fun readState(): State {
        if (!file.isFile) return State()
        return try {
            val obj = JSONObject(file.readText())
            State(
                lastEndLevel = if (obj.has("lastEndLevel")) obj.getDouble("lastEndLevel").toFloat() else null,
                lastEndMs = obj.optLong("lastEndMs", 0L),
                lastEndTripId = obj.optString("lastEndTripId").takeIf { it.isNotBlank() },
                suggestion = obj.optJSONObject("suggestion")?.let { decodeSuggestion(it) },
                dismissedId = obj.optString("dismissedId").takeIf { it.isNotBlank() }
            )
        } catch (_: Exception) {
            State()
        }
    }

    private fun writeState(state: State) {
        try {
            val dir = FuelFiles.fuelDir(filesDir)
            if (!dir.exists()) dir.mkdirs()
            val obj = JSONObject().apply {
                state.lastEndLevel?.let { put("lastEndLevel", it.toDouble()) }
                put("lastEndMs", state.lastEndMs)
                state.lastEndTripId?.let { put("lastEndTripId", it) }
                state.suggestion?.let { s ->
                    put(
                        "suggestion",
                        JSONObject()
                            .put("id", s.id)
                            .put("litres", s.estimatedLitres)
                            .put("before", s.levelBeforePercent.toDouble())
                            .put("after", s.levelAfterPercent.toDouble())
                            .put("prevEndMs", s.previousTripEndMs)
                            .put("startMs", s.thisTripStartMs)
                    )
                }
                state.dismissedId?.let { put("dismissedId", it) }
            }
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) throw java.io.IOException("rename failed for $FILE_NAME")
            }
        } catch (_: Exception) {
            // Losing a suggestion is harmless; never take the trip-finish path down with it.
        }
    }

    private fun decodeSuggestion(obj: JSONObject): FillUpSuggestion? {
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        return FillUpSuggestion(
            id = id,
            estimatedLitres = obj.optDouble("litres", 0.0),
            levelBeforePercent = obj.optDouble("before", 0.0).toFloat(),
            levelAfterPercent = obj.optDouble("after", 0.0).toFloat(),
            previousTripEndMs = obj.optLong("prevEndMs", 0L),
            thisTripStartMs = obj.optLong("startMs", 0L)
        )
    }

    companion object {
        const val FILE_NAME = "fillup_suggestion.json"
    }
}
