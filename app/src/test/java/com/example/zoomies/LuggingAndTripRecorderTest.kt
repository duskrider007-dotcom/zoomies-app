package com.example.zoomies

import com.example.zoomies.data.PROFILE_VERSION
import com.example.zoomies.data.hypermiling.GearDisplay
import com.example.zoomies.data.hypermiling.HypermilingCalculator
import com.example.zoomies.data.hypermiling.LuggingDetector
import com.example.zoomies.data.hypermiling.LuggingResult
import com.example.zoomies.data.hypermiling.LuggingState
import com.example.zoomies.data.hypermiling.MazdaGearEstimator
import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripMath
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.VehicleProfile
import com.example.zoomies.data.upgradeSavedProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LuggingAndTripRecorderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val profile = VehicleProfile()

    // ---------------- Lugging ----------------

    /** Reconstruction of logged "Event 1": 4th gear, clutch pressed for a downshift. */
    @Test
    fun clutchInWithStaleHighLoadIsNotLugging() {
        val calc = HypermilingCalculator()
        var t = 0L
        // Accelerating in 4th: 48 km/h ~ 1600 RPM, 67% load, real throttle.
        repeat(8) {
            calc.calculate(48f, 1600f, 20f, 40f, 67f, 88f, 91f, 20f, profile,
                commandedLambda = 1.0f, measuredLambda = 1.0f, baroKpa = 101f, timestampMs = t)
            t += 250
        }
        // Clutch in: RPM falls, throttle ~0.8%, fuel cut (lambda 2.0), load still the stale 67% / MAP 91 kPa.
        var worst = LuggingState.NONE
        repeat(8) {
            val rpm = 1500f - it * 60f
            val m = calc.calculate(48f, rpm, 3f, 0.78f, 67f, 88f, 91f, 20f, profile,
                commandedLambda = 1.0f, measuredLambda = 2.0f, baroKpa = 101f, timestampMs = t)
            if (m.luggingState > worst) worst = m.luggingState
            t += 250
        }
        assertEquals(LuggingState.NONE, worst)
    }

    /** Reconstruction of logged "Event 2": upshift at 76 km/h, clutch in, stale 75% load. */
    @Test
    fun upshiftClutchInIsNotLugging() {
        val calc = HypermilingCalculator()
        var t = 0L
        var worst = LuggingState.NONE
        // Mid-shift the RPM matches no gear (SHIFTING) and throttle is closed.
        for (rpm in listOf(2400f, 2000f, 1700f, 1450f, 1400f, 1650f, 1800f)) {
            val m = calc.calculate(76f, rpm, 3f, 0.39f, 75f, 88f, 93f, 20f, profile,
                measuredLambda = 2.0f, baroKpa = 101f, timestampMs = t)
            if (m.luggingState > worst) worst = m.luggingState
            t += 250
        }
        assertEquals(LuggingState.NONE, worst)
    }

    @Test
    fun incoherentSamplesNeverFlagLugging() {
        val d = LuggingDetector()
        var state = LuggingState.NONE
        for (t in 0L..5000L step 250L) {
            state = d.update(t, GearDisplay.GEAR_5, t, 1150f, 0.95f, false, coherent = false, knockRetard = 0f, profile = profile).state
        }
        assertEquals(LuggingState.NONE, state)
    }

    @Test
    fun shortDipDoesNotFlagButSustainedDoes() {
        val d = LuggingDetector()
        // 1 s at lugging conditions (after gear stable): below the 1.5 s hold.
        var state = LuggingState.NONE
        for (t in 1000L..2000L step 250L) state = d.update(t, GearDisplay.GEAR_5, t, 1200f, 0.93f, false, true, 0f, profile).state
        assertEquals(LuggingState.NONE, state)
        for (t in 2250L..3000L step 250L) state = d.update(t, GearDisplay.GEAR_5, t, 1200f, 0.93f, false, true, 0f, profile).state
        assertEquals(LuggingState.LUGGING, state)
        // Clutch in -> gear SHIFTING -> immediately clears.
        state = d.update(3250L, GearDisplay.SHIFTING, 0L, 900f, 0.30f, false, true, 0f, profile).state
        assertEquals(LuggingState.NONE, state)
    }

    private fun hold(
        rpm: Float, fill: Float, knock: Float = 0f, p: VehicleProfile = profile, gear: GearDisplay = GearDisplay.GEAR_4
    ): LuggingResult {
        val d = LuggingDetector()
        var last = LuggingResult(LuggingState.NONE)
        for (t in 1000L..4500L step 250L) last = d.update(t, gear, t, rpm, fill, false, true, knock, p)
        return last
    }

    @Test
    fun limitsSitWhereThisEngineStartsToKnock() {
        assertEquals(LuggingState.LUGGING, hold(1450f, 0.92f).state)
        assertEquals(LuggingState.ABOUT_TO_LUG, hold(1550f, 0.92f).state)
        assertEquals(LuggingState.NONE, hold(1650f, 0.95f).state)
        // 80-90% fill is where this engine is efficient, also at low revs.
        assertEquals(LuggingState.NONE, hold(1350f, 0.86f).state)
    }

    @Test
    fun knockAtLowRevsCountsWhateverTheAboutToLugSettingSays() {
        for (fill in listOf(0.6f, 0.95f)) {
            val p = profile.copy(aboutToLugFill = fill, aboutToLugRpm = 1100f)
            assertEquals(LuggingState.LUGGING, hold(1550f, 0.82f, knock = -1.2f, p = p).state)
            assertEquals(LuggingState.NONE, hold(1550f, 0.78f, knock = -1.2f, p = p).state)
            assertEquals(LuggingState.NONE, hold(1650f, 0.82f, knock = -1.2f, p = p).state)
            assertEquals(LuggingState.NONE, hold(1550f, 0.82f, knock = -0.8f, p = p).state)
        }
    }

    @Test
    fun neverSuggestsFirstGearOnTheMove() {
        assertEquals(LuggingResult(LuggingState.LUGGING, 3), hold(1400f, 0.95f, gear = GearDisplay.GEAR_4))
        assertEquals(LuggingResult(LuggingState.LUGGING, 2), hold(1100f, 0.95f, gear = GearDisplay.GEAR_3))
        assertEquals(LuggingResult(LuggingState.LUGGING, null), hold(1200f, 0.95f, gear = GearDisplay.GEAR_2))
    }

    /** Overall ratios (rpm ÷ wheel rpm) measured on this car's drives with the right gear known. */
    @Test
    fun everyGearIsRecognisedAtTheRevsThisCarShows() {
        val measured = mapOf(2 to 8.259f, 3 to 5.518f, 4 to 4.122f, 5 to 3.375f, 6 to 2.740f)
        val estimator = MazdaGearEstimator()
        for ((gear, overall) in measured) for (offset in listOf(0.96f, 1f, 1.04f)) {
            val speed = 15f * gear
            val rpm = speed / (profile.fittedTireCircumferenceKm * 60f) * overall * offset
            val result = estimator.estimateGear(speed, rpm, 60f, profile)
            assertEquals("gear $gear at $rpm rpm", gear, result.gear.gearNumber)
            if (offset == 1f) assertEquals(profile.gearRatios[gear - 1], result.calculatedRatio, 0.003f)
        }
    }

    // ---------------- Saved settings ----------------

    private val savedByVersion1 = VehicleProfile(
        gearRatios = listOf(3.363f, 1.947f, 1.300f, 1.029f, 0.837f, 0.680f), finalDriveRatio = 3.850f,
        luggingRpm = 1300f, luggingFill = 0.90f, aboutToLugRpm = 1400f, aboutToLugFill = 0.80f,
        fuelCostPerLiter = 1.71f
    )

    @Test
    fun oldSavedProfileGetsTheNewGearsAndLimits() {
        assertEquals(VehicleProfile(fuelCostPerLiter = 1.71f), upgradeSavedProfile(savedByVersion1, 1))
    }

    @Test
    fun limitsTheUserChoseAreKept() {
        val upgraded = upgradeSavedProfile(savedByVersion1.copy(luggingRpm = 1200f, aboutToLugFill = 0.85f), 1)
        assertEquals(1200f, upgraded.luggingRpm)
        assertEquals(0.85f, upgraded.aboutToLugFill)
        assertEquals(1600f, upgraded.aboutToLugRpm)
        assertEquals(VehicleProfile().gearRatios, upgraded.gearRatios)
        // Saved by this version: even the old numbers were chosen on purpose.
        assertEquals(savedByVersion1, upgradeSavedProfile(savedByVersion1, PROFILE_VERSION))
    }

    // ---------------- Trip recorder ----------------

    private fun recorder() = TripRecorder(tmp.newFolder("trips"), tmp.newFolder("exports"))

    private fun obd(t: Long, speed: Float, fuel: Float? = 3.6f, rpm: Float = 2000f) =
        TelemetrySample(timestampMs = t, obdSpeedKmh = speed, fuelFlowLph = fuel, rpm = rpm)

    @Test
    fun constantSpeedIntegratesExactly() {
        val r = recorder()
        r.startTrip()
        // 60 km/h for 10 minutes, one sample every 500 ms.
        for (t in 0L..600_000L step 500L) r.recordSample(obd(1_000_000L + t, 60f))
        val trip = r.finishTrip()!!
        assertEquals(10.0f, trip.distanceKm, 0.01f)
        assertEquals(3.6f / 6f, trip.fuelConsumedLiters, 0.001f)
    }

    @Test
    fun burstsOfDuplicateTimestampsAddNothing() {
        val r = recorder()
        r.startTrip()
        for (t in 0L..600_000L step 500L) {
            // Each sample delivered 6 times with the same timestamp, as the old per-PID calls did.
            repeat(6) { r.recordSample(obd(1_000_000L + t, 60f)) }
        }
        val trip = r.finishTrip()!!
        assertEquals("Duplicates must not inflate distance", 10.0f, trip.distanceKm, 0.01f)
        assertEquals(0.6f, trip.fuelConsumedLiters, 0.001f)
    }

    @Test
    fun gapsAreNotStretchedAcross() {
        val r = recorder()
        r.startTrip()
        r.recordSample(obd(1_000_000L, 60f))
        r.recordSample(obd(1_001_000L, 60f))           // +1 s -> 16.7 m
        r.recordSample(obd(1_061_000L, 60f))           // +60 s gap -> skipped
        r.recordSample(obd(1_062_000L, 60f))           // +1 s -> 16.7 m
        val trip = r.finishTrip()!!
        assertEquals(2 * 60.0 / 3600.0, trip.distanceKm.toDouble(), 0.0005)
    }

    @Test
    fun unknownFuelIsNotIntegratedAndGpsOnlyStandstillAddsNothing() {
        val r = recorder()
        r.startTrip()
        for (t in 0L..60_000L step 1000L) {
            r.recordSample(TelemetrySample(timestampMs = 1_000_000L + t, obdSpeedKmh = null, gpsSpeedKmh = 0f, fuelFlowLph = null,
                latitude = 49.19, longitude = -122.85, horizontalAccuracyM = 5f))
        }
        val trip = r.finishTrip()!!
        assertEquals(0f, trip.distanceKm, 0.0001f)
        assertEquals(0f, trip.fuelConsumedLiters, 0.0001f)
        assertEquals(0f, trip.gpsDistanceKm, 0.0001f)
        assertTrue("GPS-only rows are flagged as OBD-stale", trip.points.all { it.obdStale })
    }

    @Test
    fun endTimeIsLastActiveSampleNotFinishTime() {
        val r = recorder()
        r.startTrip()
        val base = System.currentTimeMillis()
        for (t in 0L..10_000L step 500L) r.recordSample(obd(base + t, 40f))
        val trip = r.finishTrip()!!
        assertEquals(base + 10_000L, trip.endTime)
    }

    @Test
    fun startTripIfIdleIsAtomic() {
        val r = recorder()
        assertTrue(r.startTripIfIdle())
        val id = r.currentTrip.value!!.id
        assertTrue(!r.startTripIfIdle())
        assertEquals(id, r.currentTrip.value!!.id)
    }

    // ---------------- Elevation ----------------

    private fun altPoint(t: Long, alt: Double, vAcc: Float? = 3f) =
        TripPoint(timestamp = t, altitudeMeters = alt, verticalAccuracyMeters = vAcc, speedKmh = 50f,
            engineRpm = 2000f, engineLoad = 30f, isDfcoActive = false)

    @Test
    fun gpsJitterOnFlatRoadGivesNoGain() {
        val rnd = java.util.Random(7)
        // ±2.5 m noise around a slow 20 m descent over 1600 points.
        val pts = (0 until 1600).map { i -> altPoint(i * 1000L, 20.0 - i * 0.0125 + (rnd.nextDouble() * 5 - 2.5)) }
        val gain = TripMath.elevationGainMeters(pts)!!
        assertTrue("Expected near-zero gain from noise, got $gain", gain < 15f)
    }

    @Test
    fun realClimbIsCounted() {
        val pts = (0 until 300).map { i -> altPoint(i * 1000L, 10.0 + i * 0.2) } // +60 m
        assertEquals(60f, TripMath.elevationGainMeters(pts)!!, 4f)
    }

    @Test
    fun inaccurateOrMissingAltitudeGivesNull() {
        assertNull(TripMath.elevationGainMeters(emptyList()))
        val bad = (0 until 50).map { i -> altPoint(i * 1000L, i.toDouble(), vAcc = 40f) }
        assertNull(TripMath.elevationGainMeters(bad))
        assertNotNull(TripMath.elevationGainMeters((0 until 10).map { altPoint(it * 1000L, 5.0) }))
    }
}
