package com.example.zoomies

import com.example.zoomies.data.fuel.FuelFiles
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.data.fuel.FuelSource
import com.example.zoomies.data.fuel.FuelStore
import com.example.zoomies.data.fuel.FuelTripStart
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Persistence and mutation behaviour of [FuelStore]: JSON round trip, tolerance of a missing or
 * corrupt file, and the assignment rules as they are actually applied to the stored state.
 */
class FuelStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun fill(id: String, at: Long, price: Double? = 1.85, litres: Double? = 40.0) =
        FuelFillUp(
            id = id,
            timestampMs = at,
            grade = FuelGrade.PREMIUM_91,
            octane = 91,
            brand = "Shell",
            pricePerLitre = price,
            litres = litres
        )

    @Test
    fun fillUpsAndTripFuelSurviveAReload() = runTest {
        val dir = tmp.newFolder()
        val trips = listOf(FuelTripStart("t1", 100), FuelTripStart("t2", 500))

        val first = FuelStore(dir)
        first.ensureLoaded()
        first.addFillUp(fill("a", 50), trips)
        first.addFillUp(fill("b", 300), trips)
        first.setManualTripFuel("t2", null, FuelGrade.REGULAR_87, 87, "Esso", 1.99, nowMs = 999)

        val second = FuelStore(dir)
        second.ensureLoaded()

        assertEquals(listOf("a", "b"), second.fillUps.value.map { it.id })
        assertEquals("b", second.currentFill.value?.id)
        assertEquals("a", second.tripFuel.value.getValue("t1").fillUpId)
        val manual = second.tripFuel.value.getValue("t2")
        assertEquals(FuelSource.MANUAL, manual.source)
        assertEquals(87, manual.octane)
        assertEquals("Esso", manual.brand)
        assertEquals(1.99, manual.pricePerLitre!!, 0.0001)
    }

    @Test
    fun missingFileLoadsAsAnEmptyLog() = runTest {
        val store = FuelStore(tmp.newFolder())
        store.ensureLoaded()
        assertTrue(store.fillUps.value.isEmpty())
        assertTrue(store.tripFuel.value.isEmpty())
        assertNull(store.currentFill.value)
    }

    @Test
    fun corruptFileIsToleratedInsteadOfCrashing() = runTest {
        val dir = tmp.newFolder()
        val file = FuelFiles.logFile(dir)
        file.parentFile?.mkdirs()
        file.writeText("{ this is not json")

        val store = FuelStore(dir)
        store.ensureLoaded()
        assertTrue(store.fillUps.value.isEmpty())
        assertTrue(store.tripFuel.value.isEmpty())
    }

    @Test
    fun aSingleBadEntryDoesNotLoseTheRestOfTheLog() = runTest {
        val dir = tmp.newFolder()
        val file = FuelFiles.logFile(dir)
        file.parentFile?.mkdirs()
        file.writeText(
            """
            {
              "version": 1,
              "fillUps": [
                {"id": "good", "timestampMs": 100, "grade": "REGULAR_87", "octane": 87, "pricePerLitre": 1.8, "litres": 30},
                {"grade": "PREMIUM_91", "octane": 91},
                {"id": "no-time", "grade": "PREMIUM_91", "octane": 91}
              ],
              "tripFuel": {}
            }
            """.trimIndent()
        )

        val store = FuelStore(dir)
        store.ensureLoaded()
        assertEquals(listOf("good"), store.fillUps.value.map { it.id })
    }

    @Test
    fun loggingBackdatedFillUpReassignsLaterTrips() = runTest {
        val dir = tmp.newFolder()
        val store = FuelStore(dir)
        store.ensureLoaded()
        val trips = listOf(
            FuelTripStart("t1", 100),
            FuelTripStart("t2", 500),
            FuelTripStart("t-between", 300)
        )

        store.addFillUp(fill("a", 50), trips)
        store.addFillUp(fill("b", 400), trips)
        assertEquals("b", store.tripFuel.value.getValue("t2").fillUpId)
        assertEquals("a", store.tripFuel.value.getValue("t-between").fillUpId)

        // Backdated to between a and b: the trip that started in that window moves to c.
        store.addFillUp(fill("c", 200), trips)
        assertEquals("a", store.tripFuel.value.getValue("t1").fillUpId)
        assertEquals("c", store.tripFuel.value.getValue("t-between").fillUpId)
        assertEquals("b", store.tripFuel.value.getValue("t2").fillUpId)
    }

    @Test
    fun aFillUpLoggedDuringTheRecordingTripAppliesToIt() = runTest {
        val dir = tmp.newFolder()
        val store = FuelStore(dir)
        store.ensureLoaded()
        val finished = FuelTripStart("done", startTimeMs = 100, endTimeMs = 200, inProgress = false)
        val recording = FuelTripStart("rec", startTimeMs = 300, endTimeMs = null, inProgress = true)
        val trips = listOf(finished, recording)

        store.addFillUp(fill("old", 50), trips)
        assertEquals("old", store.tripFuel.value.getValue("done").fillUpId)
        assertEquals("old", store.tripFuel.value.getValue("rec").fillUpId)

        // Logged 20 minutes into the recording drive: it must reach that trip, not the finished one.
        store.addFillUp(fill("new", 1_000), trips)
        assertEquals("old", store.tripFuel.value.getValue("done").fillUpId)
        assertEquals("new", store.tripFuel.value.getValue("rec").fillUpId)
    }

    @Test
    fun editingAFillUpTimeReassignsTheAffectedTrips() = runTest {
        val dir = tmp.newFolder()
        val store = FuelStore(dir)
        store.ensureLoaded()
        val finished = FuelTripStart("done", startTimeMs = 100, endTimeMs = 200, inProgress = false)
        val recording = FuelTripStart("rec", startTimeMs = 300, endTimeMs = null, inProgress = true)
        val trips = listOf(finished, recording)
        store.addFillUp(fill("f", 50), trips)

        // The user corrects the fill-up time to mid-drive: the recording trip now gets it and
        // the finished trip (which ended before the new time) no longer does.
        store.updateFillUp(fill("f", 1_000), trips)
        assertEquals("f", store.tripFuel.value.getValue("rec").fillUpId)
        assertNull(store.tripFuel.value["done"])
    }

    @Test
    fun deletingAFillUpReassignsAndLeavesManualOverridesAlone() = runTest {
        val dir = tmp.newFolder()
        val store = FuelStore(dir)
        store.ensureLoaded()
        val trips = listOf(FuelTripStart("auto", 500), FuelTripStart("manual", 500))

        store.addFillUp(fill("a", 50), trips)
        store.addFillUp(fill("b", 400), trips)
        store.setManualTripFuel("manual", "a", FuelGrade.PREMIUM_93, 93, "Chevron", 2.10)

        store.deleteFillUp("b", trips)

        assertEquals("a", store.tripFuel.value.getValue("auto").fillUpId)
        val manual = store.tripFuel.value.getValue("manual")
        assertEquals(FuelSource.MANUAL, manual.source)
        assertEquals(FuelGrade.PREMIUM_93, manual.grade)
    }

    @Test
    fun revertToAutoDropsTheManualChoiceAndReappliesTheRules() = runTest {
        val dir = tmp.newFolder()
        val store = FuelStore(dir)
        store.ensureLoaded()
        val trips = listOf(FuelTripStart("t", 500))
        store.addFillUp(fill("a", 50), trips)
        store.setManualTripFuel("t", null, FuelGrade.PREMIUM_91, 91, "Mobil", 2.0)

        store.revertToAuto("t", trips)

        val assigned = store.tripFuel.value.getValue("t")
        assertEquals(FuelSource.AUTO, assigned.source)
        assertEquals("a", assigned.fillUpId)
    }

    @Test
    fun tripStartAssignsTheFuelInTheTankAndTripDeletionDropsIt() = runTest {
        val dir = tmp.newFolder()
        val store = FuelStore(dir)
        store.ensureLoaded()
        store.addFillUp(fill("a", 50), emptyList())
        store.addFillUp(fill("b", 300), emptyList())

        store.onTripStarted("t", 400)
        assertEquals("b", store.tripFuel.value.getValue("t").fillUpId)

        store.onTripStarted("early", 100)
        assertEquals("a", store.tripFuel.value.getValue("early").fillUpId)

        store.onTripDeleted("t")
        assertNull(store.tripFuel.value["t"])
        assertNotNull(store.tripFuel.value["early"])
    }

    @Test
    fun clearAllRemovesEverythingFromMemoryAndDisk() = runTest {
        val dir = tmp.newFolder()
        val store = FuelStore(dir)
        store.ensureLoaded()
        store.addFillUp(fill("a", 50), listOf(FuelTripStart("t", 100)))
        store.clearAll()

        assertTrue(store.fillUps.value.isEmpty())
        assertTrue(store.tripFuel.value.isEmpty())
        assertTrue(FuelFiles.readLog(dir).fillUps.isEmpty())
    }

    @Test
    fun atomicWriteLeavesNoTemporaryFileBehind() = runTest {
        val dir = tmp.newFolder()
        val store = FuelStore(dir)
        store.ensureLoaded()
        store.addFillUp(fill("a", 50), emptyList())

        val leftovers = File(FuelFiles.fuelDir(dir).path).listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertTrue("no .tmp file should remain after a successful write", leftovers.isEmpty())
    }
}
