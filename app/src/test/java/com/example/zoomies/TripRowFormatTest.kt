package com.example.zoomies

import com.example.zoomies.ui.screens.trips.TripRowFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class TripRowFormatTest {

    @Test
    fun allPartsPresent() {
        assertEquals(
            "12.3 km · 52m · $1.40 · fuel cut 6m 40s",
            TripRowFormat.line2(distanceKm = 12.3f, durationSeconds = 52 * 60L, costCad = 1.4, dfcoSeconds = 400L)
        )
    }

    @Test
    fun unknownCostOmitted() {
        assertEquals(
            "12.3 km · 52m · fuel cut 6m 40s",
            TripRowFormat.line2(distanceKm = 12.3f, durationSeconds = 52 * 60L, costCad = null, dfcoSeconds = 400L)
        )
    }

    @Test
    fun fuelCutOmittedWhenZero() {
        assertEquals(
            "12.3 km · 1h 5m · $1.40",
            TripRowFormat.line2(distanceKm = 12.3f, durationSeconds = 65 * 60L, costCad = 1.4, dfcoSeconds = 0L)
        )
    }

    @Test
    fun unknownCostAndZeroFuelCutOmitted() {
        assertEquals(
            "12.3 km · 52m",
            TripRowFormat.line2(distanceKm = 12.3f, durationSeconds = 52 * 60L, costCad = null, dfcoSeconds = 0L)
        )
    }
}
