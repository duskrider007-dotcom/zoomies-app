package com.example.zoomies.data.coach

import com.example.zoomies.data.hypermiling.TripFiles
import com.example.zoomies.data.model.VehicleProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File

/**
 * Fits the coach model from the saved trip files, a few trips at a time in the background.
 *
 * Each run works through the trips that have not been learned yet, one at a time on
 * [Dispatchers.IO] with a [yield] between trips, saving every [SAVE_EVERY_TRIPS] trips and at
 * the end. A trip that cannot be read or used is still recorded as learned, so it is not
 * retried forever. Before each trip the run checks [mayRun]; when that turns false (a trip is
 * being recorded) the run saves what it has and returns — the next run resumes where it stopped.
 * A [Mutex] keeps two runs from overlapping, so the store is only ever written by one learner.
 */
class CoachLearner(
    private val store: CoachStore,
    private val tripsDir: File,
    private val profile: () -> VehicleProfile,
    private val mayRun: () -> Boolean
) {

    private val mutex = Mutex()

    /** The model from the saved stats, or null when nothing has been learned yet. */
    suspend fun loadModel(): CoachModel? = withContext(Dispatchers.IO) {
        val loaded = store.load()
        if (loaded.stats.tripCount == 0) null else loaded.stats.toModel()
    }

    /** Learns every not-yet-learned trip [mayRun] allows, reporting the model after each save. */
    suspend fun learnMissing(onModel: (CoachModel) -> Unit) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val loaded = store.load()
                val stats = loaded.stats
                val learned = loaded.learnedTripIds.toMutableSet()
                var sinceSave = 0

                fun saveAndReport() {
                    store.save(stats, learned)
                    onModel(stats.toModel())
                    sinceSave = 0
                }

                val missing = TripFiles.listTripIds(tripsDir).sorted().filter { it !in learned }
                if (missing.isEmpty()) return@withContext
                for (tripId in missing) {
                    if (!mayRun()) {
                        saveAndReport()
                        return@withContext
                    }
                    val trip = TripFiles.readFullTrip(tripsDir, tripId)
                    if (trip != null) {
                        // An unusable trip adds nothing but is still learned: retrying it
                        // on every run would never change the answer.
                        stats.addTrip(trip, profile())
                    }
                    learned += tripId
                    sinceSave++
                    if (sinceSave >= SAVE_EVERY_TRIPS) saveAndReport()
                    yield()
                }
                saveAndReport()
            }
        }
    }

    /** Forgets everything. Waits for a running pass, which would otherwise save over the clearing. */
    suspend fun clear() = mutex.withLock {
        withContext(Dispatchers.IO) { store.clear() }
    }

    private companion object {
        const val SAVE_EVERY_TRIPS = 10
    }
}
