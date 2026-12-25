package com.example.zoomies

import com.example.zoomies.data.hypermiling.BsfcStatus
import com.example.zoomies.data.hypermiling.GearDisplay
import com.example.zoomies.data.hypermiling.HypermilingCalculator
import com.example.zoomies.data.hypermiling.MazdaGearEstimator
import com.example.zoomies.data.model.FuelType
import com.example.zoomies.data.model.TireSize
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.data.model.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HypermilingCalculatorTest {

    private val calculator = HypermilingCalculator()
    private val mazdaGearEstimator = MazdaGearEstimator()

    private val mazdaProfile = VehicleProfile(
        name = "2012 Mazda 3 GS-SKY (2.0L 6MT)",
        fuelType = FuelType.GASOLINE,
        engineDisplacementLiters = 2.0f,
        volumetricEfficiencyPercent = 88f,
        speedCorrectionFactor = 1.0f,
        fuelTankCapacityLiters = 55f,
        fuelCostPerLiter = 1.55f,
        targetLPer100Km = 5.8f,
        unitSystem = UnitSystem.METRIC,
        tireSets = listOf(TireSize.MAZDA3_STOCK) // 205/55R16: test speeds are raw factory-tire speeds
    )

    @Test
    fun testDfcoActiveWhenCoastingWithThrottleClosed() {
        // Coasting at 70 km/h, 1600 RPM, throttle 0%, warm engine
        val metrics = calculator.calculate(
            speedKmh = 70f,
            engineRpm = 1600f,
            mafGPerSec = 1.0f,
            throttlePosition = 0.0f,
            engineLoad = 12f,
            coolantTempC = 85f,
            mapKpa = null,
            intakeTempC = 20f,
            profile = mazdaProfile
        )

        assertTrue("DFCO must be active when coasting with zero throttle in-gear", metrics.isDfcoActive)
        assertEquals("Fuel flow must be zero during DFCO", 0.0f, metrics.fuelFlowLitersPerHour, 0.001f)
        assertEquals("Instant L/100km must be 0.0 during DFCO", 0.0f, metrics.instantLPer100Km, 0.001f)
        assertEquals(BsfcStatus.COASTING_DFCO, metrics.bsfcStatus)
        assertEquals(100, metrics.bsfcLoadScore)
    }

    @Test
    fun testBsfcSweetSpotDetectionDuringOptimalAcceleration() {
        // Pulse acceleration: 68% load, 1900 RPM, 45 km/h
        val metrics = calculator.calculate(
            speedKmh = 45f,
            engineRpm = 1900f,
            mafGPerSec = 15f,
            throttlePosition = 35f,
            engineLoad = 68f,
            coolantTempC = 85f,
            mapKpa = null,
            intakeTempC = 20f,
            profile = mazdaProfile
        )

        assertFalse("DFCO must not be active under throttle", metrics.isDfcoActive)
        assertEquals(BsfcStatus.OPTIMAL_SWEET_SPOT, metrics.bsfcStatus)
        assertTrue("BSFC load score must be high in sweet spot", metrics.bsfcLoadScore >= 90)
    }

    @Test
    fun testIdlingFuelWastePenalty() {
        // Idling at 0 km/h, 750 RPM
        val metrics = calculator.calculate(
            speedKmh = 0f,
            engineRpm = 750f,
            mafGPerSec = 2.0f,
            throttlePosition = 0f,
            engineLoad = 18f,
            coolantTempC = 85f,
            mapKpa = null,
            intakeTempC = 20f,
            profile = mazdaProfile
        )

        assertTrue("Burning fuel at a standstill is infinite L/100 km", metrics.instantLPer100Km.isInfinite())
        assertEquals("∞", com.example.zoomies.data.hypermiling.EconomyFormat.lPer100(metrics.instantLPer100Km))
        assertEquals(BsfcStatus.IDLE, metrics.bsfcStatus)
        assertTrue("BSFC score must be penalised when idling", metrics.bsfcLoadScore < 30)
    }

    @Test
    fun testMazda3GearEstimationAcrossRatios() {
        // Engine speeds as this car's logs show them: rpm = wheel rpm x 8.26 / 5.52 / 4.12 / 3.38 / 2.74.
        // 6th gear at 100 km/h: ~2300 RPM
        val res6 = mazdaGearEstimator.estimateGear(100f, 2300f, 35f, mazdaProfile)
        assertEquals(GearDisplay.GEAR_6, res6.gear)
        assertFalse(res6.isLugging)

        // 5th gear at 90 km/h: ~2550 RPM
        val res5 = mazdaGearEstimator.estimateGear(90f, 2550f, 40f, mazdaProfile)
        assertEquals(GearDisplay.GEAR_5, res5.gear)

        // 4th gear at 70 km/h: ~2420 RPM
        val res4 = mazdaGearEstimator.estimateGear(70f, 2420f, 45f, mazdaProfile)
        assertEquals(GearDisplay.GEAR_4, res4.gear)

        // 3rd gear at 50 km/h: ~2320 RPM
        val res3 = mazdaGearEstimator.estimateGear(50f, 2320f, 50f, mazdaProfile)
        assertEquals(GearDisplay.GEAR_3, res3.gear)

        // 2nd gear at 35 km/h: ~2430 RPM
        val res2 = mazdaGearEstimator.estimateGear(35f, 2430f, 55f, mazdaProfile)
        assertEquals(GearDisplay.GEAR_2, res2.gear)

        // 1st gear at 20 km/h: ~2400 RPM
        val res1 = mazdaGearEstimator.estimateGear(20f, 2400f, 60f, mazdaProfile)
        assertEquals(GearDisplay.GEAR_1, res1.gear)
    }

    @Test
    fun testMazda3NeutralCoastingDetection() {
        // Speed > 5 km/h (e.g. 65 km/h) with engine idling at 800 RPM
        val result = mazdaGearEstimator.estimateGear(65f, 800f, 18f, mazdaProfile)
        assertEquals(GearDisplay.NEUTRAL, result.gear)
        assertTrue("Must detect neutral coasting when rolling with idle RPM", result.isNeutralCoasting)
    }

    @Test
    fun testEngineLuggingDetectionAndDownshiftAdvice() {
        // 6th gear at 50 km/h: engine at only ~1100 RPM with the manifold near atmospheric (fill ≈ 0.94).
        val result = mazdaGearEstimator.estimateGear(50f, 1100f, 75f, mazdaProfile)
        assertEquals(GearDisplay.GEAR_6, result.gear)

        // A single sample is never enough: lugging must persist (gear stable 1 s + 1.5 s hold).
        var metrics = calculator.calculate(
            speedKmh = 50f, engineRpm = 1100f, mafGPerSec = 14f, throttlePosition = 45f, engineLoad = 75f,
            coolantTempC = 88f, mapKpa = 95f, intakeTempC = 22f, profile = mazdaProfile, baroKpa = 101f, timestampMs = 0L
        )
        assertFalse("One sample must not flag lugging", metrics.isLugging)

        for (t in 250L..3000L step 250L) {
            metrics = calculator.calculate(
                speedKmh = 50f, engineRpm = 1100f, mafGPerSec = 14f, throttlePosition = 45f, engineLoad = 75f,
                coolantTempC = 88f, mapKpa = 95f, intakeTempC = 22f, profile = mazdaProfile, baroKpa = 101f, timestampMs = t
            )
        }
        assertTrue("Sustained high load at 1100 RPM in 6th must be lugging", metrics.isLugging)
        assertEquals(BsfcStatus.LUGGING_DANGER, metrics.bsfcStatus)
        assertNotNull(metrics.suggestedDownshiftGear)
        assertTrue("Lugging advice must include downshift instruction", metrics.suggestedGearAdvice.contains("DOWNSHIFT"))
    }

    @Test
    fun testClutchInWithClosedThrottleIsNotDfco() {
        // Clutch pressed at 60 km/h: RPM falling toward idle, throttle closed, engine still fuelled (lambda 1.0).
        val metrics = calculator.calculate(
            speedKmh = 60f, engineRpm = 1400f, mafGPerSec = 3.0f, throttlePosition = 0f, engineLoad = 25f,
            coolantTempC = 88f, mapKpa = 35f, intakeTempC = 20f, profile = mazdaProfile,
            commandedLambda = 1.0f, measuredLambda = 1.0f
        )
        assertFalse("Closed throttle with lambda 1.0 is idling, not fuel cut", metrics.isDfcoActive)
        assertTrue(metrics.fuelFlowLitersPerHour > 0f)
    }

    @Test
    fun testDfcoDetectedFromLeanLambda() {
        val metrics = calculator.calculate(
            speedKmh = 70f, engineRpm = 1800f, mafGPerSec = 2.0f, throttlePosition = 0f, engineLoad = 15f,
            coolantTempC = 88f, mapKpa = 25f, intakeTempC = 20f, profile = mazdaProfile,
            commandedLambda = 1.0f, measuredLambda = 1.99f
        )
        assertTrue(metrics.isDfcoActive)
        assertEquals(0f, metrics.fuelFlowLitersPerHour, 0.0001f)
    }

    @Test
    fun testFuelFlowUnknownWithoutAnySource() {
        val metrics = calculator.calculate(
            speedKmh = 50f, engineRpm = 2000f, mafGPerSec = null, throttlePosition = 20f, engineLoad = 40f,
            coolantTempC = 88f, mapKpa = null, intakeTempC = null, profile = mazdaProfile
        )
        assertFalse("No MAF/MAP/fuel-rate means fuel flow is unknown, not invented", metrics.fuelFlowKnown)
    }
}
