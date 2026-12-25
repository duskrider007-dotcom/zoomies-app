package com.example.zoomies.coach

import com.example.zoomies.data.coach.CoachStats
import com.example.zoomies.data.hypermiling.TripFiles
import com.example.zoomies.data.model.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Fits every real trip in [java.io.File]s pointed to by `ZOOMIES_TRIPS_DIR` and prints the model.
 * Skipped unless that environment variable is set, because trip files hold GPS tracks.
 */
class CoachStatsRealTripsTest {

    @Test
    fun `fit on real trips lands in the offline ranges`() {
        val dir = System.getenv("ZOOMIES_TRIPS_DIR")?.let(::File)
        assumeTrue("ZOOMIES_TRIPS_DIR not set", dir != null && dir.isDirectory)

        val profile = VehicleProfile()
        val stats = CoachStats()
        var added = 0
        for (id in TripFiles.listTripIds(dir!!)) {
            val trip = TripFiles.readFullTrip(dir, id) ?: continue
            if (stats.addTrip(trip, profile)) added++
        }
        val model = stats.toModel()
        println(
            "CoachStatsRealTripsTest model from $added trips: perRpm=${model.perRpm} " +
                "perSpeed=${model.perSpeed} perSpeedCubed=${model.perSpeedCubed} " +
                "perEffort=${model.perEffort} flowAtZeroFill=${model.flowAtZeroFill} " +
                "flowPerFill=${model.flowPerFill} idleLph=${model.idleLph} " +
                "rpmScale=${model.rpmScale} cruiseCeilingKmh=${model.cruiseCeilingKmh} " +
                "fillLimits=${model.fillLimits} tripCount=${model.tripCount} distanceKm=${model.distanceKm}"
        )

        assertInRange("perRpm", model.perRpm.toDouble(), 0.70, 0.86)
        assertInRange("perSpeed", model.perSpeed.toDouble(), 0.8, 1.35)
        assertInRange("perSpeedCubed", model.perSpeedCubed.toDouble(), 1.5, 1.9)
        assertInRange("perEffort", model.perEffort.toDouble(), 0.90, 1.02)
        assertInRange("idleLph", model.idleLph.toDouble(), 0.75, 0.90)
        assertInRange("rpmScale", model.rpmScale.toDouble(), 1.03, 1.055)
        assertEquals(listOf(0.85f, 0.85f, 0.85f, 0.85f, 0.85f, 0.80f), model.fillLimits.take(6))
        // 2200-2399 rpm at 70-75% load sits on the 5% line (8 knocks in 157 samples), so one
        // sample moves this band between 0.70 and 0.75. Either is a fair reading of the data.
        assertInRange("fillLimits[6]", model.fillLimits[6].toDouble(), 0.699, 0.751)
        assertTrue("${model.fillLimits}", model.fillLimits.drop(7).all { it <= 0.701f })
        assertEquals(95f, model.cruiseCeilingKmh, 0.001f)
    }

    private fun assertInRange(name: String, value: Double, low: Double, high: Double) {
        assertTrue("$name=$value outside $low..$high", value in low..high)
    }
}
