package com.example.zoomies

import com.example.zoomies.data.fuel.FuelAssignment
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.data.fuel.FuelSource
import com.example.zoomies.data.fuel.FuelTripStart
import com.example.zoomies.data.fuel.TripFuel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The assignment rules are the heart of "fuel carries over to new trips until changed": a trip
 * runs on the latest fill-up at or before its start, a backdated fill-up lands on exactly the
 * trips after it, and a manual per-trip choice is never clobbered.
 *
 * Times here are small, readable millisecond offsets; the rules never look at wall-clock time.
 */
class FuelAssignmentTest {

    private fun fill(id: String, at: Long, grade: FuelGrade = FuelGrade.REGULAR_87, octane: Int = 87) =
        FuelFillUp(
            id = id,
            timestampMs = at,
            grade = grade,
            octane = octane,
            brand = "Shell",
            pricePerLitre = 1.85,
            litres = 40.0
        )

    // -------------------------------------------------------------------------------------
    // Trip start
    // -------------------------------------------------------------------------------------

    @Test
    fun tripStartUsesTheLatestFillUpAtOrBeforeTheStart() {
        val fills = listOf(fill("a", 10), fill("b", 50))
        assertEquals("b", FuelAssignment.assignAtTripStart("t", 60, fills)?.fillUpId)
        // The boundary is inclusive: a fill-up logged at the same moment as the start counts.
        assertEquals("b", FuelAssignment.assignAtTripStart("t", 50, fills)?.fillUpId)
        assertEquals("a", FuelAssignment.assignAtTripStart("t", 49, fills)?.fillUpId)
    }

    @Test
    fun tripStartingBeforeTheFirstFillUpHasNoFuel() {
        assertNull(FuelAssignment.assignAtTripStart("t", 5, listOf(fill("a", 10))))
        assertNull(FuelAssignment.assignAtTripStart("t", 5, emptyList()))
    }

    @Test
    fun tripStartKeepsAManualOverride() {
        val manual = TripFuel(
            tripId = "t",
            grade = FuelGrade.PREMIUM_91,
            octane = 91,
            brand = "Chevron",
            pricePerLitre = 2.05,
            source = FuelSource.MANUAL,
            updatedAtMs = 99
        )
        val assigned = FuelAssignment.assignAtTripStart("t", 60, listOf(fill("a", 10)), manual)
        assertEquals(manual, assigned)
    }

    // -------------------------------------------------------------------------------------
    // Recompute after logging / editing / deleting a fill-up
    // -------------------------------------------------------------------------------------

    @Test
    fun backdatedFillUpAppliesToLaterTripsUntilTheNextFillUp() {
        val fills = listOf(fill("old", 0), fill("backdated", 30), fill("next", 100))
        val trips = listOf(
            FuelTripStart("t1", 1),    // old
            FuelTripStart("t2", 40),   // backdated
            FuelTripStart("t3", 120)   // next
        )
        val assigned = FuelAssignment.recompute(trips, fills, emptyMap())

        assertEquals("old", assigned.getValue("t1").fillUpId)
        assertEquals("backdated", assigned.getValue("t2").fillUpId)
        assertEquals("next", assigned.getValue("t3").fillUpId)
        assertTrue(assigned.values.all { it.source == FuelSource.AUTO })
    }

    @Test
    fun recomputeIncludesTheRecordingTrip() {
        // The recording trip is simply another entry in the list; a fill logged at the pump
        // before the drive reaches it because its start is after the fill-up time.
        val fills = listOf(fill("pump", 500))
        val assigned = FuelAssignment.recompute(
            listOf(FuelTripStart("recording", 700, endTimeMs = null, inProgress = true)),
            fills,
            emptyMap()
        )
        assertEquals("pump", assigned.getValue("recording").fillUpId)
    }

    // -------------------------------------------------------------------------------------
    // Fill-ups logged while a trip is in progress (the "next red light" case)
    // -------------------------------------------------------------------------------------

    @Test
    fun fillUpLoggedDuringTheRecordingTripAppliesToIt() {
        val recording = FuelTripStart("rec", startTimeMs = 1_000, endTimeMs = null, inProgress = true)
        val before = listOf(fill("old", 500))
        assertEquals(
            "old",
            FuelAssignment.recompute(listOf(recording), before, emptyMap()).getValue("rec").fillUpId
        )

        // Fill up, drive off, log it at the next red light with time = now.
        val afterLogging = listOf(fill("old", 500), fill("new", 2_500))
        assertEquals(
            "new",
            FuelAssignment.recompute(listOf(recording), afterLogging, emptyMap()).getValue("rec").fillUpId
        )
    }

    @Test
    fun aTripThatEndedBeforeTheFillUpKeepsItsOldFuel() {
        val finished = FuelTripStart("done", startTimeMs = 1_000, endTimeMs = 2_000, inProgress = false)
        val fills = listOf(fill("old", 500), fill("later", 3_000))

        val assigned = FuelAssignment.recompute(listOf(finished), fills, emptyMap())
        assertEquals("old", assigned.getValue("done").fillUpId)
    }

    @Test
    fun aFillUpExactlyAtTheTripEndCounts() {
        val finished = FuelTripStart("done", startTimeMs = 1_000, endTimeMs = 2_000, inProgress = false)
        val fills = listOf(fill("edge", 2_000))
        assertEquals(
            "edge",
            FuelAssignment.recompute(listOf(finished), fills, emptyMap()).getValue("done").fillUpId
        )
    }

    @Test
    fun aMidTripFillUpIsBoundedByTheNextLaterFillUp() {
        val finished = FuelTripStart("trip", startTimeMs = 1_000, endTimeMs = 5_000, inProgress = false)
        val fills = listOf(fill("before", 500), fill("mid", 2_000), fill("after", 6_000))

        // The fill-up during the drive wins over the one before it...
        assertEquals(
            "mid",
            FuelAssignment.recompute(listOf(finished), fills, emptyMap()).getValue("trip").fillUpId
        )
        // ...the "after" fill-up does not reach it...
        // ...but a later trip that starts before "after" still runs on "mid".
        val between = FuelTripStart("between", startTimeMs = 5_500, endTimeMs = 5_800, inProgress = false)
        assertEquals(
            "mid",
            FuelAssignment.recompute(listOf(between), fills, emptyMap()).getValue("between").fillUpId
        )
        val later = FuelTripStart("later", startTimeMs = 7_000, endTimeMs = 8_000, inProgress = false)
        assertEquals(
            "after",
            FuelAssignment.recompute(listOf(later), fills, emptyMap()).getValue("later").fillUpId
        )
    }

    @Test
    fun manualOverrideSurvivesRecompute() {
        val manual = TripFuel(
            tripId = "t2",
            fillUpId = null,
            grade = FuelGrade.MIDGRADE_89,
            octane = 89,
            brand = "Esso",
            pricePerLitre = 1.95,
            source = FuelSource.MANUAL,
            updatedAtMs = 1
        )
        val fills = listOf(fill("a", 10), fill("b", 100))
        val trips = listOf(FuelTripStart("t1", 20), FuelTripStart("t2", 110))
        val assigned = FuelAssignment.recompute(trips, fills, mapOf("t2" to manual))

        assertEquals("a", assigned.getValue("t1").fillUpId)
        assertEquals(manual, assigned.getValue("t2"))
    }

    @Test
    fun deletingAFillUpFallsBackToThePreviousOneOrDropsTheTrip() {
        val trips = listOf(FuelTripStart("t1", 20), FuelTripStart("t2", 60))
        val before = listOf(fill("a", 10), fill("b", 50))
        assertEquals("b", FuelAssignment.recompute(trips, before, emptyMap()).getValue("t2").fillUpId)

        // Delete "b": t2 falls back to "a"; deleting "a" too leaves t1/t2 with no fuel at all.
        val afterDeleteB = FuelAssignment.recompute(trips, listOf(fill("a", 10)), emptyMap())
        assertEquals("a", afterDeleteB.getValue("t2").fillUpId)

        val afterDeleteAll = FuelAssignment.recompute(trips, emptyList(), emptyMap())
        assertTrue(afterDeleteAll.isEmpty())
    }

    @Test
    fun tripBeforeEveryFillUpIsOmittedSoTheCallerDropsItsStaleAutoEntry() {
        val assigned = FuelAssignment.recompute(
            listOf(FuelTripStart("t", 5)),
            listOf(fill("a", 10)),
            emptyMap()
        )
        assertTrue(assigned.isEmpty())
    }

    // -------------------------------------------------------------------------------------
    // updatedAtMs means "when this trip's fuel assignment last changed"
    // -------------------------------------------------------------------------------------

    @Test
    fun recomputeKeepsUpdatedAtWhenTheAssignmentIsUnchanged() {
        val trips = listOf(FuelTripStart("t", 60))
        val first = FuelAssignment.recompute(trips, listOf(fill("a", 10)), emptyMap(), nowMs = 1_000)
        assertEquals(1_000L, first.getValue("t").updatedAtMs)

        // Adding/editing an unrelated fill-up re-runs the rules but does not change this trip's
        // fuel, so its change time (and every summary/digest keyed on it) stays put.
        val second = FuelAssignment.recompute(
            trips,
            listOf(fill("a", 10), fill("other", 5_000)),
            emptyMap(),
            previous = first,
            nowMs = 2_000
        )
        assertEquals("a", second.getValue("t").fillUpId)
        assertEquals(1_000L, second.getValue("t").updatedAtMs)
    }

    @Test
    fun recomputeStampsNowWhenTheAssignedFillUpChanges() {
        val trips = listOf(FuelTripStart("t", 60))
        val first = FuelAssignment.recompute(trips, listOf(fill("a", 10)), emptyMap(), nowMs = 1_000)

        // A fill-up backdated to before the trip takes over. Its own timestamp is older than the
        // old assignment, but the *assignment* changed now, so updatedAtMs must be now.
        val changed = FuelAssignment.recompute(
            trips,
            listOf(fill("a", 10), fill("b", 30)),
            emptyMap(),
            previous = first,
            nowMs = 2_000
        )
        assertEquals("b", changed.getValue("t").fillUpId)
        assertEquals(2_000L, changed.getValue("t").updatedAtMs)
    }

    @Test
    fun recomputeStampsNowWhenTheAssignedFillUpsValuesChange() {
        val trips = listOf(FuelTripStart("t", 60))
        val first = FuelAssignment.recompute(trips, listOf(fill("a", 10)), emptyMap(), nowMs = 1_000)

        // Editing the price on the same fill-up changes what the trip ran on: stamp now.
        val repriced = listOf(fill("a", 10).copy(pricePerLitre = 2.25))
        val second = FuelAssignment.recompute(trips, repriced, emptyMap(), previous = first, nowMs = 2_000)
        assertEquals("a", second.getValue("t").fillUpId)
        assertEquals(2.25, second.getValue("t").pricePerLitre!!, 0.0001)
        assertEquals(2_000L, second.getValue("t").updatedAtMs)
    }

    @Test
    fun tripStartStampsTheAssignmentTimeNotTheFillUpTime() {
        val assigned = FuelAssignment.assignAtTripStart(
            "t", 60, listOf(fill("a", 10)), nowMs = 777
        )
        assertEquals("a", assigned?.fillUpId)
        assertEquals(777L, assigned?.updatedAtMs)
    }
}
