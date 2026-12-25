package com.example.zoomies

import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.ui.screens.trips.needsFullTripLoad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The Trips list opens the detail screen by id, and the detail screen can only draw the GPS route
 * when it holds the trip's *points*. History entries are summaries (no points, see
 * [TripSession.toSummary]), so a summary handed straight to the detail screen rendered the
 * "No GPS was recorded on this trip" placeholder on every drive.
 *
 * These tests pin the "this needs a disk read" rule and the save/load round-trip it depends on.
 */
class TripDetailLoadRuleTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun driveWithGps(recorder: TripRecorder) {
        for (i in 0 until 6) {
            recorder.recordSample(
                TelemetrySample(
                    timestampMs = 1_000_000L + i * 1000L,
                    obdSpeedKmh = 50f,
                    gpsSpeedKmh = 50f,
                    fuelFlowLph = 3.0f,
                    rpm = 1500f,
                    // A real fix near the owner's commute.
                    latitude = 51.2345 + i * 0.0005,
                    longitude = -121.2345 - i * 0.0005,
                    horizontalAccuracyM = 4f,
                    gpsAgeMs = 300L,
                    obdAgeMs = 200L
                )
            )
        }
    }

    @Test
    fun summaryNeedsThePointLogButTheLoadedTripDoesNot() {
        val recorder = TripRecorder(tmp.newFolder("trips"), tmp.newFolder("exports"))
        recorder.awaitReady()
        recorder.startTrip()
        driveWithGps(recorder)
        val finished = recorder.finishTrip()
        recorder.flushPendingWrites()

        assertNotNull("The trip must finish", finished)
        assertTrue("The recorded trip must have a GPS route", finished!!.hasGpsRoute)

        val summary = recorder.tripHistory.value.first { it.id == finished.id }
        assertTrue("History entries carry no points", summary.points.isEmpty())
        assertTrue(
            "A points-free history entry must be reloaded before the map is shown",
            needsFullTripLoad(summary, summary.id)
        )

        val full = recorder.loadFullTripBlocking(finished.id)
        assertNotNull("The full point log must be readable from disk", full)
        assertTrue("The route survives the round-trip", full!!.geoPoints.size >= 2)
        assertFalse(
            "A trip that already holds its points must not be re-read",
            needsFullTripLoad(full, full.id)
        )
    }

    @Test
    fun anotherTripOrNoTripAlwaysNeedsALoad() {
        val demo = TripSession(id = "demo", points = emptyList())
        assertTrue("Nothing held yet", needsFullTripLoad(null, "demo"))
        assertTrue("A different trip id", needsFullTripLoad(demo, "some-recorded-trip"))

        val withPoints = TripSession(
            id = "done",
            points = listOf(
                com.example.zoomies.data.model.TripPoint(
                    timestamp = 1L,
                    latitude = 49.0,
                    longitude = -122.0,
                    speedKmh = 40f,
                    isDfcoActive = false
                )
            )
        )
        assertFalse(
            "The demo trip carries its own points and is shown as-is",
            needsFullTripLoad(withPoints, "done")
        )
        assertEquals(1, withPoints.points.size)
    }
}
