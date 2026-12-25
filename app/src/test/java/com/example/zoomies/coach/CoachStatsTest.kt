package com.example.zoomies.coach

import com.example.zoomies.data.coach.CoachModel
import com.example.zoomies.data.coach.CoachStats
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.model.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachStatsTest {

    private val profile = VehicleProfile()

    @Test
    fun `no trips gives the defaults`() {
        assertEquals(CoachModel(), CoachStats().toModel())
    }

    @Test
    fun `an old trip without a tire label is unusable`() {
        val trip = SyntheticTrips.simpleTrip("old").copy(tireLabel = null)
        val stats = CoachStats()
        assertFalse(stats.addTrip(trip, profile))
        assertEquals(0, stats.tripCount)
        assertEquals(CoachModel(), stats.toModel())
    }

    @Test
    fun `a trip with too few usable points is unusable`() {
        val trip = SyntheticTrips.simpleTrip("short", pointCount = 59)
        val stats = CoachStats()
        assertFalse(stats.addTrip(trip, profile))
        assertEquals(0, stats.tripCount)
    }

    @Test
    fun `synthetic coefficients are recovered within five percent`() {
        val coeffs = SyntheticCoeffs()
        val stats = CoachStats()
        repeat(10) { trip ->
            assertTrue(stats.addTrip(SyntheticTrips.fittedTrip("trip$trip", coeffs), profile))
        }
        val model = stats.toModel()
        assertWithin5(coeffs.perRpm, model.perRpm.toDouble())
        assertWithin5(coeffs.perSpeed, model.perSpeed.toDouble())
        assertWithin5(coeffs.perSpeedCubed, model.perSpeedCubed.toDouble())
        assertWithin5(coeffs.perEffort, model.perEffort.toDouble())
        assertWithin5(coeffs.flowAtZeroFill + 0.0, model.flowAtZeroFill.toDouble(), tolerance = 0.15)
        assertWithin5(coeffs.flowPerFill, model.flowPerFill.toDouble())
        assertWithin5(coeffs.rpmScale, model.rpmScale.toDouble())
        assertWithin5(coeffs.idleLph.toDouble(), model.idleLph.toDouble())
        assertEquals(10, model.tripCount)
    }

    @Test
    fun `too little data keeps the defaults`() {
        val stats = CoachStats()
        // One fitted trip is about 200 fuel windows, well under the 1,500 needed.
        assertTrue(stats.addTrip(SyntheticTrips.fittedTrip("only"), profile))
        val model = stats.toModel()
        val defaults = CoachModel()
        assertEquals(defaults.perRpm, model.perRpm)
        assertEquals(defaults.perSpeed, model.perSpeed)
        assertEquals(defaults.perSpeedCubed, model.perSpeedCubed)
        assertEquals(defaults.perEffort, model.perEffort)
        assertEquals(defaults.flowAtZeroFill, model.flowAtZeroFill)
        assertEquals(defaults.flowPerFill, model.flowPerFill)
        assertEquals(1, model.tripCount)
    }

    @Test
    fun `json round trip gives an identical model`() {
        val stats = CoachStats()
        repeat(3) { trip ->
            assertTrue(stats.addTrip(SyntheticTrips.fittedTrip("trip$trip"), profile))
        }
        assertTrue(stats.addTrip(knockTrip(), profile))
        val restored = CoachStats.fromJson(stats.toJson())
        assertTrue(restored != null)
        restored!!
        assertEquals(stats.tripCount, restored.tripCount)
        assertEquals(stats.distanceKm.toFloat(), restored.distanceKm.toFloat(), 0.001f)
        assertEquals(stats.toModel(), restored.toModel())
    }

    @Test
    fun `knock grid limits follow the bands thin fallback and non-increasing rule`() {
        val stats = CoachStats()
        assertTrue(stats.addTrip(knockTrip(), profile))
        val limits = stats.toModel().fillLimits

        // Band 0 (1000 rpm): enough samples, nothing retards -> 0.90.
        assertEquals(0.90f, limits[0], 0.001f)
        // Band 1 (1200 rpm): only a handful of samples at fill >= 0.60 -> default 0.85.
        assertEquals(0.85f, limits[1], 0.001f)
        // Band 2 (1400 rpm): retard is common from fill 0.65 up -> 0.65.
        assertEquals(0.65f, limits[2], 0.001f)
        // Band 3 (1600 rpm): nothing retards (0.90) but the list may not rise again.
        assertEquals(0.65f, limits[3], 0.001f)
        for (i in 1 until limits.size) {
            assertTrue("band $i rose above band ${i - 1}", limits[i] <= limits[i - 1])
        }
    }

    private fun assertWithin5(expected: Double, actual: Double, tolerance: Double = abs5(expected)) {
        assertTrue(
            "expected $expected within $tolerance of $actual",
            kotlin.math.abs(actual - expected) <= tolerance
        )
    }

    private fun abs5(expected: Double): Double =
        if (kotlin.math.abs(expected) < 1e-9) 0.05 else kotlin.math.abs(expected) * 0.05

    /**
     * Points laid out per rpm band for the knock grid. Bands 0, 2 and 3 get 300+ samples at
     * fill >= 0.60; band 1 gets 10, so it falls back to the default.
     */
    private fun knockTrip(): TripSession {
        val points = mutableListOf<TripPoint>()
        var now = 1_000_000L
        fun add(rpm: Float, fill: Float, retarded: Boolean, count: Int) {
            repeat(count) {
                points += TripPoint(
                    timestamp = now,
                    speedKmh = 60f,
                    fuelFlowLitersPerHour = 3f,
                    engineRpm = rpm,
                    engineLoad = 60f,
                    isDfcoActive = false,
                    coolantTempC = 90f,
                    knockRetard = if (retarded) -1f else 0f,
                    fill = fill
                )
                now += 1000L
            }
        }

        // Band 0 at 1100 rpm: fills 0.60/0.70/0.80, never retarded.
        add(1100f, 0.60f, retarded = false, count = 120)
        add(1100f, 0.70f, retarded = false, count = 120)
        add(1100f, 0.80f, retarded = false, count = 120)
        // Band 1 at 1300 rpm: thin.
        add(1300f, 0.70f, retarded = true, count = 10)
        // Band 2 at 1500 rpm: retarded from fill 0.66 up (bin starting 0.65), clean below.
        add(1500f, 0.55f, retarded = false, count = 60)
        add(1500f, 0.60f, retarded = false, count = 60)
        add(1500f, 0.66f, retarded = true, count = 60)
        add(1500f, 0.80f, retarded = true, count = 60)
        // Band 3 at 1700 rpm: enough samples, never retarded.
        add(1700f, 0.70f, retarded = false, count = 160)

        return TripSession(
            id = "knock",
            distanceKm = 20f,
            points = points,
            tireCorrection = 1f,
            tireLabel = "205/55R16"
        )
    }
}
