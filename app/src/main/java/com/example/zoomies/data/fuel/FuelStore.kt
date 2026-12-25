package com.example.zoomies.data.fuel

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Single owner of the fuel log in memory and on disk.
 *
 * One process-wide instance ([FuelServices.store]) is shared by the UI and the repository, so a
 * fill-up logged anywhere immediately reaches every screen through [fillUps] / [tripFuel] /
 * [currentFill].
 *
 * Threading: every public operation switches to [Dispatchers.IO] and serialises through [mutex],
 * so a double tap cannot write the file twice at once. Reads come from StateFlows; the in-memory
 * copy is written atomically (tmp + rename) after each change.
 *
 * Ownership rules live in [FuelAssignment]; this class only stores the result. [tripFuel] holds
 * both AUTO and MANUAL entries so the UI can show the source and "revert to automatic" simply
 * removes the manual entry and re-runs the rules.
 */
class FuelStore(filesDir: File) {

    private val filesDir: File = filesDir
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _fillUps = MutableStateFlow<List<FuelFillUp>>(emptyList())
    /** Fill-ups in ascending time order. */
    val fillUps: StateFlow<List<FuelFillUp>> = _fillUps.asStateFlow()

    private val _tripFuel = MutableStateFlow<Map<String, TripFuel>>(emptyMap())
    /** tripId to the fuel it ran on (AUTO or MANUAL). */
    val tripFuel: StateFlow<Map<String, TripFuel>> = _tripFuel.asStateFlow()

    private val _currentFill = MutableStateFlow<FuelFillUp?>(null)
    /** "Fuel in tank": the most recent fill-up by time, or null when none is logged. */
    val currentFill: StateFlow<FuelFillUp?> = _currentFill.asStateFlow()

    @Volatile private var loaded = false

    init {
        // Load in the background so constructing the store never blocks a screen or worker.
        scope.launch { ensureLoaded() }
    }

    /** Loads the log once. Safe to call repeatedly and from any thread. */
    suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        mutex.withLock {
            if (!loaded) {
                applyLoaded(FuelFiles.readLog(filesDir))
                loaded = true
            }
        }
    }

    // -------------------------------------------------------------------------------------
    // Mutations
    // -------------------------------------------------------------------------------------

    /**
     * Adds (or replaces, by id) a fill-up and re-applies the assignment rules.
     *
     * [trips] must contain every trip whose assignment could change: the full history summaries
     * plus the recording trip. A backdated fill-up therefore lands on every later trip up to the
     * next fill-up, exactly as if it had been logged at the pump.
     */
    suspend fun addFillUp(fillUp: FuelFillUp, trips: List<FuelTripStart>) = mutate {
        val nextFillUps = (_fillUps.value.filterNot { it.id == fillUp.id } + fillUp)
        commit(nextFillUps, reassign(trips, nextFillUps))
    }

    /** Edits an existing fill-up in place and re-applies the rules (times may have changed). */
    suspend fun updateFillUp(fillUp: FuelFillUp, trips: List<FuelTripStart>) = mutate {
        val nextFillUps = (_fillUps.value.filterNot { it.id == fillUp.id } + fillUp)
        commit(nextFillUps, reassign(trips, nextFillUps))
    }

    /**
     * Deletes a fill-up. Trips that used it fall back to the previous fill-up (or lose their
     * AUTO fuel when there is none); manual overrides are untouched.
     */
    suspend fun deleteFillUp(fillUpId: String, trips: List<FuelTripStart>) = mutate {
        val nextFillUps = _fillUps.value.filterNot { it.id == fillUpId }
        commit(nextFillUps, reassign(trips, nextFillUps))
    }

    /** Called when a trip starts: assign the fuel currently in the tank, never overriding a manual choice. */
    suspend fun onTripStarted(tripId: String, startTimeMs: Long) = mutate {
        val assigned = FuelAssignment.assignAtTripStart(
            tripId = tripId,
            tripStartMs = startTimeMs,
            fillUps = _fillUps.value,
            existing = _tripFuel.value[tripId]
        )
        val next = _tripFuel.value.toMutableMap()
        if (assigned == null) next.remove(tripId) else next[tripId] = assigned
        commit(_fillUps.value, next)
    }

    /** Stores a per-trip manual choice; it survives every later re-assignment. */
    suspend fun setManualTripFuel(
        tripId: String,
        fillUpId: String?,
        grade: FuelGrade,
        octane: Int,
        brand: String?,
        pricePerLitre: Double?,
        nowMs: Long = System.currentTimeMillis()
    ) = mutate {
        val next = _tripFuel.value.toMutableMap()
        next[tripId] = TripFuel(
            tripId = tripId,
            fillUpId = fillUpId,
            grade = grade,
            octane = octane,
            brand = brand,
            pricePerLitre = pricePerLitre,
            source = FuelSource.MANUAL,
            updatedAtMs = nowMs
        )
        commit(_fillUps.value, next)
    }

    /** Removes a manual choice and re-runs the normal rules for that trip. */
    suspend fun revertToAuto(tripId: String, trips: List<FuelTripStart>) = mutate {
        val withoutOverride = _tripFuel.value.filterKeys { it != tripId }
        val next = LinkedHashMap<String, TripFuel>()
        // Keep other manual overrides (including ones for trips outside this list).
        withoutOverride.forEach { (id, fuel) ->
            if (fuel.source == FuelSource.MANUAL && trips.none { it.id == id }) next[id] = fuel
        }
        next.putAll(FuelAssignment.recompute(trips, _fillUps.value, withoutOverride, previous = withoutOverride))
        commit(_fillUps.value, next)
    }

    /** A deleted trip's fuel record goes with it. */
    suspend fun onTripDeleted(tripId: String) = mutate {
        if (!_tripFuel.value.containsKey(tripId)) return@mutate
        commit(_fillUps.value, _tripFuel.value.filterKeys { it != tripId })
    }

    /** "Clear all app data": the whole fuel log is removed. */
    suspend fun clearAll() = mutate {
        commit(emptyList(), emptyMap())
    }

    // -------------------------------------------------------------------------------------
    // Internals
    // -------------------------------------------------------------------------------------

    /**
     * Recomputes AUTO assignments from scratch while preserving every manual override, including
     * overrides on trips not present in [trips] (a trip may be between history reloads).
     */
    private fun reassign(trips: List<FuelTripStart>, fillUps: List<FuelFillUp>): Map<String, TripFuel> {
        val manual = _tripFuel.value.filterValues { it.source == FuelSource.MANUAL }
        val result = LinkedHashMap<String, TripFuel>()
        manual.forEach { (id, fuel) ->
            if (trips.none { it.id == id }) result[id] = fuel
        }
        // Pass the whole existing map so unchanged AUTO assignments keep their updatedAtMs;
        // otherwise every fill-up edit would look like a fresh fuel change to every trip.
        result.putAll(FuelAssignment.recompute(trips, fillUps, manual, previous = _tripFuel.value))
        return result
    }

    /**
     * Runs [block] on IO with a loaded state, then persists whatever it published. StateFlows
     * are updated before the write so the UI is responsive even if the disk is slow.
     */
    private suspend fun mutate(block: () -> Unit) = withContext(Dispatchers.IO) {
        if (!loaded) {
            mutex.withLock {
                if (!loaded) {
                    applyLoaded(FuelFiles.readLog(filesDir))
                    loaded = true
                }
            }
        }
        mutex.withLock { block() }
    }

    private fun applyLoaded(log: FuelLogData) {
        _fillUps.value = log.fillUps.sortedBy { it.timestampMs }
        _tripFuel.value = log.tripFuel
        _currentFill.value = _fillUps.value.lastOrNull()
    }

    private fun commit(fillUps: List<FuelFillUp>, tripFuel: Map<String, TripFuel>) {
        val sorted = fillUps.sortedBy { it.timestampMs }
        _fillUps.value = sorted
        _tripFuel.value = tripFuel
        _currentFill.value = sorted.lastOrNull()
        try {
            FuelFiles.writeLog(filesDir, FuelLogData(sorted, tripFuel))
        } catch (e: Exception) {
            // Keep the in-memory state; the next successful write repairs the file.
            Log.w(TAG, "Could not write the fuel log", e)
        }
    }

    private companion object {
        const val TAG = "FuelStore"
    }
}
