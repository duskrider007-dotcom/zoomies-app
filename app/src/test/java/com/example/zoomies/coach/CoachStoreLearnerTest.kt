package com.example.zoomies.coach

import com.example.zoomies.data.coach.CoachLearner
import com.example.zoomies.data.coach.CoachStore
import com.example.zoomies.data.model.VehicleProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoachStoreLearnerTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val profile = VehicleProfile()

    @Test
    fun `an old or corrupt store loads as empty`() {
        val filesDir = temp.newFolder("files")
        val store = CoachStore(filesDir)
        val file = File(File(filesDir, "coach"), "stats.json")

        // Nothing saved yet.
        assertEquals(0, store.load().stats.tripCount)
        assertTrue(store.load().learnedTripIds.isEmpty())

        // Corrupt.
        file.parentFile?.mkdirs()
        file.writeText("not json")
        assertEquals(0, store.load().stats.tripCount)
        assertTrue(store.load().learnedTripIds.isEmpty())

        // Old version.
        file.writeText("""{"version": 999, "learnedTripIds": [], "stats": {}}""")
        assertEquals(0, store.load().stats.tripCount)
        assertTrue(store.load().learnedTripIds.isEmpty())
    }

    @Test
    fun `sums made with the old gear ratios are dropped so every trip is learned again`() {
        val filesDir = temp.newFolder("files")
        val store = CoachStore(filesDir)
        val stats = com.example.zoomies.data.coach.CoachStats()
        assertTrue(stats.addTrip(SyntheticTrips.simpleTrip("a"), profile))
        store.save(stats, setOf("a"))
        val file = File(File(filesDir, "coach"), "stats.json")
        val saved = org.json.JSONObject(file.readText())
        assertEquals(1, store.load().stats.tripCount)
        saved.getJSONObject("stats").put("version", 1)
        file.writeText(saved.toString())

        assertEquals(0, store.load().stats.tripCount)
        assertTrue(store.load().learnedTripIds.isEmpty())
    }

    @Test
    fun `clear removes the saved store`() {
        val filesDir = temp.newFolder("files")
        val store = CoachStore(filesDir)
        val stats = com.example.zoomies.data.coach.CoachStats()
        assertTrue(stats.addTrip(SyntheticTrips.simpleTrip("a"), profile))
        store.save(stats, setOf("a"))
        assertEquals(1, store.load().stats.tripCount)

        store.clear()
        assertEquals(0, store.load().stats.tripCount)
        assertTrue(store.load().learnedTripIds.isEmpty())
    }

    @Test
    fun `learner skips learned trips and resumes when mayRun returns`() = runBlocking {
        val filesDir = temp.newFolder("files")
        val tripsDir = File(filesDir, "trips").apply { mkdirs() }
        writeTrip(tripsDir, SyntheticTrips.simpleTrip("a"))
        writeTrip(tripsDir, SyntheticTrips.simpleTrip("b", startMs = 2_000_000L))
        val store = CoachStore(filesDir)

        var allowed = false
        val learner = CoachLearner(store, tripsDir, profile = { profile }, mayRun = { allowed })

        // Nothing learned yet, and mayRun is false: saves empty state and learns nothing.
        assertNull(learner.loadModel())
        learner.learnMissing { }
        assertEquals(0, store.load().stats.tripCount)

        // Allowed now: both trips are learned.
        allowed = true
        var lastTripCount = -1
        learner.learnMissing { lastTripCount = it.tripCount }
        assertEquals(2, store.load().stats.tripCount)
        assertEquals(setOf("a", "b"), store.load().learnedTripIds)
        assertEquals(2, lastTripCount)
        assertEquals(2, learner.loadModel()?.tripCount)

        // Learned trips are skipped even if their files change afterwards.
        writeTrip(tripsDir, SyntheticTrips.simpleTrip("a", pointCount = 200))
        learner.learnMissing { lastTripCount = it.tripCount }
        assertEquals(2, store.load().stats.tripCount)
    }

    @Test
    fun `learner stops mid-run when mayRun turns false and resumes later`() = runBlocking {
        val filesDir = temp.newFolder("files")
        val tripsDir = File(filesDir, "trips").apply { mkdirs() }
        writeTrip(tripsDir, SyntheticTrips.simpleTrip("a"))
        writeTrip(tripsDir, SyntheticTrips.simpleTrip("b", startMs = 2_000_000L))
        writeTrip(tripsDir, SyntheticTrips.simpleTrip("c", startMs = 3_000_000L))
        val store = CoachStore(filesDir)

        var checks = 0
        val learner = CoachLearner(store, tripsDir, profile = { profile }, mayRun = { ++checks <= 1 })
        learner.learnMissing { }
        assertEquals(setOf("a"), store.load().learnedTripIds)
        assertEquals(1, store.load().stats.tripCount)

        // The next run is allowed to finish the rest.
        val resumed = CoachLearner(store, tripsDir, profile = { profile }, mayRun = { true })
        resumed.learnMissing { }
        assertEquals(setOf("a", "b", "c"), store.load().learnedTripIds)
        assertEquals(3, store.load().stats.tripCount)
    }

    private fun writeTrip(tripsDir: File, trip: com.example.zoomies.data.model.TripSession) {
        File(tripsDir, "${trip.id}.json").writeText(trip.toJsonString())
    }
}
