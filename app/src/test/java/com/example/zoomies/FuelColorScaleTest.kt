package com.example.zoomies

import com.example.zoomies.data.hypermiling.EconomyFormat
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.ui.screens.trips.FuelBand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

class FuelColorScaleTest {

    private fun pt(
        l100: Float,
        speed: Float = 60f,
        dfco: Boolean = false,
        mapKpa: Float = 60f,
        lambda: Float = 1.0f,
        stale: Boolean = false,
        t: Long = 0L
    ) = TripPoint(
        timestamp = t, speedKmh = speed, engineRpm = 1800f, engineLoad = 40f,
        isDfcoActive = dfco, instantLPer100Km = l100, intakeMapKpa = mapKpa,
        measuredLambda = lambda, obdStale = stale
    )

    @Test
    fun poweredBandsSplitAtCarTunedLimits() {
        assertEquals(FuelBand.EXCELLENT, FuelBand.classify(pt(3.5f)))
        assertEquals(FuelBand.GOOD, FuelBand.classify(pt(3.51f)))
        assertEquals(FuelBand.GOOD, FuelBand.classify(pt(5.0f)))
        assertEquals(FuelBand.FAIR, FuelBand.classify(pt(5.01f)))
        assertEquals(FuelBand.FAIR, FuelBand.classify(pt(7.0f)))
        assertEquals(FuelBand.HEAVY, FuelBand.classify(pt(7.01f)))
        assertEquals(FuelBand.HEAVY, FuelBand.classify(pt(10.0f)))
        assertEquals(FuelBand.VERY_HEAVY, FuelBand.classify(pt(10.01f)))
    }

    @Test
    fun fuelCutCoastingIdleAndNoDataAreSeparate() {
        assertEquals(FuelBand.FUEL_CUT, FuelBand.classify(pt(0f, dfco = true)))
        assertEquals(FuelBand.COASTING, FuelBand.classify(pt(1.5f, mapKpa = 20f)))
        assertEquals(FuelBand.COASTING, FuelBand.classify(pt(1.3f, lambda = 2.0f)))
        assertEquals(FuelBand.IDLE, FuelBand.classify(pt(Float.POSITIVE_INFINITY, speed = 0f, mapKpa = 38f)))
        assertEquals(FuelBand.IDLE, FuelBand.classify(pt(20f, speed = 3f)))
        assertEquals(FuelBand.NO_DATA, FuelBand.classify(pt(4f, stale = true)))
        // Trips recorded before MAP was logged (0 kPa) fall back to L/100 bands.
        assertEquals(FuelBand.EXCELLENT, FuelBand.classify(pt(2f, mapKpa = 0f)))
    }

    @Test
    fun averagesUseTheSameBands() {
        assertEquals(FuelBand.GOOD, FuelBand.forAverage(4.66f))
        assertEquals(FuelBand.FAIR, FuelBand.forAverage(6.0f))
        assertNull(FuelBand.forAverage(0f))
    }

    @Test
    fun distanceShareWeightsBySpeedAndSkipsGaps() {
        val pts = listOf(
            pt(4f, t = 0),
            pt(4f, t = 1000),                 // 1 s at 60 km/h, GOOD
            pt(9f, speed = 120f, t = 2000),   // 1 s at 120 km/h, HEAVY
            pt(9f, speed = 120f, t = 60_000)  // gap, not counted
        )
        val share = FuelBand.distanceShare(pts)
        assertEquals(1f / 3f, share.getValue(FuelBand.GOOD), 1e-4f)
        assertEquals(2f / 3f, share.getValue(FuelBand.HEAVY), 1e-4f)
    }

    /** The Sep 26 drives must show a real spread, not one colour for most of the route. */
    @Test
    fun realDrivesAreNotOneColour() {
        for (name in listOf("zoomies_trip_2026-09-26a.csv", "zoomies_trip_2026-09-26b.csv")) {
            val stream = javaClass.classLoader?.getResourceAsStream(name)
            assumeNotNull(stream)
            val lines = stream!!.bufferedReader().readLines().filter { it.isNotBlank() }
            val header = lines.first().split(",")
            fun idx(c: String) = header.indexOf(c)
            val points = lines.drop(1).map { it.split(",") }.map { c ->
                TripPoint(
                    timestamp = c[idx("Timestamp")].toLong(),
                    speedKmh = c[idx("Speed_kmh")].toFloat(),
                    engineRpm = c[idx("RPM")].toFloat(),
                    engineLoad = c[idx("Engine_Load")].toFloat(),
                    isDfcoActive = c[idx("DFCO_Active")] == "1",
                    instantLPer100Km = EconomyFormat.parseCsv(c[idx("Instant_L_100km")]) ?: 0f,
                    intakeMapKpa = c[idx("MAP_kpa")].toFloatOrNull() ?: 0f,
                    measuredLambda = c[idx("Measured_Lambda")].toFloatOrNull() ?: 1f,
                    obdStale = c[idx("OBD_Stale")] == "1"
                )
            }
            val share = FuelBand.distanceShare(points)
            val top = share.maxBy { it.value }
            assertTrue("$name: ${top.key} covers ${top.value}", top.value < 0.6f)
            assertTrue("$name: only ${share.size} bands", share.size >= 5)
        }
    }
}
