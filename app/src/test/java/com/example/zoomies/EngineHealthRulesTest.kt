package com.example.zoomies

import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules.CoolantState
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules.KnockState
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules.TrimSeverity
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules.VoltageState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineHealthRulesTest {

    private fun reading(pid: ObdPid, value: Float, timestamp: Long) =
        SensorReading(pid = pid, rawValue = value, timestamp = timestamp)

    // ------------------------------------------------------------------------------------
    // Freshness
    // ------------------------------------------------------------------------------------

    @Test
    fun fastPidsAreStaleAfterFiveSeconds() {
        val now = 100_000L
        assertTrue(EngineHealthRules.isFresh(reading(ObdPid.TIMING_ADVANCE, 12f, now - 4_999), now))
        assertTrue(EngineHealthRules.isFresh(reading(ObdPid.TIMING_ADVANCE, 12f, now - 5_000), now))
        assertFalse(EngineHealthRules.isFresh(reading(ObdPid.TIMING_ADVANCE, 12f, now - 5_001), now))
    }

    @Test
    fun mediumPidsUseTheSameFiveSecondWindow() {
        val now = 100_000L
        assertTrue(EngineHealthRules.isFresh(reading(ObdPid.SHORT_TERM_FUEL_TRIM_1, 3f, now - 5_000), now))
        assertFalse(EngineHealthRules.isFresh(reading(ObdPid.SHORT_TERM_FUEL_TRIM_1, 3f, now - 5_001), now))
    }

    @Test
    fun lowPidsGetThirtySeconds() {
        val now = 100_000L
        assertTrue(EngineHealthRules.isFresh(reading(ObdPid.COOLANT_TEMP, 88f, now - 29_999), now))
        assertTrue(EngineHealthRules.isFresh(reading(ObdPid.COOLANT_TEMP, 88f, now - 30_000), now))
        assertFalse(EngineHealthRules.isFresh(reading(ObdPid.COOLANT_TEMP, 88f, now - 30_001), now))
    }

    @Test
    fun missingAndFutureReadingsAreNotFresh() {
        val now = 100_000L
        assertFalse(EngineHealthRules.isFresh(null, now))
        assertFalse(EngineHealthRules.isFresh(reading(ObdPid.TIMING_ADVANCE, 12f, now + 10), now))
    }

    @Test
    fun freshValueHidesStaleAndMissingPids() {
        val now = 100_000L
        val readings = mapOf(
            ObdPid.TIMING_ADVANCE to reading(ObdPid.TIMING_ADVANCE, 14f, now - 1_000),
            ObdPid.COOLANT_TEMP to reading(ObdPid.COOLANT_TEMP, 90f, now - 60_000),
            ObdPid.KNOCK_RETARD to reading(ObdPid.KNOCK_RETARD, -2f, now - 1_000)
        )
        assertEquals(14f, EngineHealthRules.freshValue(readings, ObdPid.TIMING_ADVANCE, now))
        assertEquals(-2f, EngineHealthRules.freshValue(readings, ObdPid.KNOCK_RETARD, now))
        assertNull(EngineHealthRules.freshValue(readings, ObdPid.COOLANT_TEMP, now))
        assertNull(EngineHealthRules.freshValue(readings, ObdPid.INTAKE_AIR_TEMP, now))
    }

    // ------------------------------------------------------------------------------------
    // Fuel trims
    // ------------------------------------------------------------------------------------

    @Test
    fun totalTrimNeedsBothSides() {
        assertEquals(11f, EngineHealthRules.totalTrim(4f, 7f))
        assertNull(EngineHealthRules.totalTrim(null, 7f))
        assertNull(EngineHealthRules.totalTrim(4f, null))
        assertNull(EngineHealthRules.totalTrim(null, null))
    }

    @Test
    fun trimSeverityBoundsMatchTheSpec() {
        assertEquals(TrimSeverity.OK, EngineHealthRules.trimSeverity(0f))
        assertEquals(TrimSeverity.OK, EngineHealthRules.trimSeverity(5f))
        assertEquals(TrimSeverity.OK, EngineHealthRules.trimSeverity(-5f))
        assertEquals(TrimSeverity.CAUTION, EngineHealthRules.trimSeverity(5.01f))
        assertEquals(TrimSeverity.CAUTION, EngineHealthRules.trimSeverity(-10f))
        assertEquals(TrimSeverity.ALERT, EngineHealthRules.trimSeverity(10.01f))
        assertEquals(TrimSeverity.ALERT, EngineHealthRules.trimSeverity(-10.01f))
    }

    @Test
    fun positiveTrimMeansLean() {
        assertEquals("adding fuel (running lean)", EngineHealthRules.trimDirection(8f))
        assertEquals("pulling fuel (running rich)", EngineHealthRules.trimDirection(-8f))
        assertEquals("near neutral", EngineHealthRules.trimDirection(0f))
        assertEquals("near neutral", EngineHealthRules.trimDirection(1f))
        assertEquals("near neutral", EngineHealthRules.trimDirection(-1f))
    }

    // ------------------------------------------------------------------------------------
    // Coolant
    // ------------------------------------------------------------------------------------

    @Test
    fun coolantStatesFollowWarmUpAndHotThresholds() {
        assertEquals(CoolantState.WARMING_UP, EngineHealthRules.coolantState(69.9f))
        assertEquals(CoolantState.NORMAL, EngineHealthRules.coolantState(70f))
        assertEquals(CoolantState.NORMAL, EngineHealthRules.coolantState(100f))
        assertEquals(CoolantState.CAUTION, EngineHealthRules.coolantState(100.1f))
        assertEquals(CoolantState.CAUTION, EngineHealthRules.coolantState(105f))
        assertEquals(CoolantState.ALERT, EngineHealthRules.coolantState(105.1f))
    }

    // ------------------------------------------------------------------------------------
    // Charging voltage
    // ------------------------------------------------------------------------------------

    @Test
    fun chargingVoltageWhileRunning() {
        assertEquals(VoltageState.NOT_CHARGING, EngineHealthRules.voltageState(12.39f, engineRunning = true))
        assertEquals(VoltageState.LOW, EngineHealthRules.voltageState(12.4f, engineRunning = true))
        assertEquals(VoltageState.LOW, EngineHealthRules.voltageState(13.49f, engineRunning = true))
        assertEquals(VoltageState.NORMAL, EngineHealthRules.voltageState(13.5f, engineRunning = true))
        assertEquals(VoltageState.NORMAL, EngineHealthRules.voltageState(14.8f, engineRunning = true))
        assertEquals(VoltageState.HIGH, EngineHealthRules.voltageState(14.81f, engineRunning = true))
    }

    @Test
    fun restingBatteryWithEngineOffIsNormal() {
        assertEquals(VoltageState.LOW, EngineHealthRules.voltageState(12.0f, engineRunning = false))
        assertEquals(VoltageState.NORMAL, EngineHealthRules.voltageState(12.6f, engineRunning = false))
    }

    @Test
    fun engineRunningUsesTheRpmThreshold() {
        assertFalse(EngineHealthRules.engineRunning(null))
        assertFalse(EngineHealthRules.engineRunning(299f))
        assertTrue(EngineHealthRules.engineRunning(300f))
    }

    // ------------------------------------------------------------------------------------
    // Knock
    // ------------------------------------------------------------------------------------

    @Test
    fun retardIsReportedAsPositiveDegrees() {
        assertEquals(3.5f, EngineHealthRules.retardDegrees(-3.5f))
        assertEquals(0f, EngineHealthRules.retardDegrees(2f))
        assertEquals(0f, EngineHealthRules.retardDegrees(0f))
        assertNull(EngineHealthRules.retardDegrees(null))
    }

    @Test
    fun knockStateFlagsExcusesAndIgnores() {
        assertEquals(KnockState.NONE, EngineHealthRules.knockState(0f, flagged = false, excused = false))
        assertEquals(KnockState.FLAGGED, EngineHealthRules.knockState(4f, flagged = true, excused = true))
        assertEquals(KnockState.EXCUSED, EngineHealthRules.knockState(2f, flagged = false, excused = true))
        assertEquals(KnockState.NONE, EngineHealthRules.knockState(0.4f, flagged = false, excused = false))
    }

    // ------------------------------------------------------------------------------------
    // Lambda and rail pressure
    // ------------------------------------------------------------------------------------

    @Test
    fun measuredLambdaFallsBackToCurrent() {
        assertEquals(0.98f, EngineHealthRules.measuredLambda(0.98f, 1.02f))
        assertEquals(1.02f, EngineHealthRules.measuredLambda(null, 1.02f))
        assertNull(EngineHealthRules.measuredLambda(null, null))
    }

    @Test
    fun lambdaDifferenceNeedsBothSides() {
        assertEquals(0.04f, EngineHealthRules.lambdaDifference(1f, 1.04f)!!, 0.0001f)
        assertNull(EngineHealthRules.lambdaDifference(1f, null))
        assertNull(EngineHealthRules.lambdaDifference(null, 1f))
    }

    @Test
    fun railDeviationIsPercentOfCommanded() {
        assertEquals(0f, EngineHealthRules.railDeviationPercent(100f, 100f)!!, 0.001f)
        assertEquals(20f, EngineHealthRules.railDeviationPercent(120f, 100f)!!, 0.001f)
        assertEquals(-25f, EngineHealthRules.railDeviationPercent(75f, 100f)!!, 0.001f)
        assertNull(EngineHealthRules.railDeviationPercent(100f, null))
        assertNull(EngineHealthRules.railDeviationPercent(null, 100f))
        assertNull(EngineHealthRules.railDeviationPercent(100f, 0f))
    }

    // ------------------------------------------------------------------------------------
    // Intake heat soak
    // ------------------------------------------------------------------------------------

    @Test
    fun heatSoakComparesIntakeToAmbient() {
        assertEquals(12f, EngineHealthRules.intakeRiseOverAmbient(34f, 22f))
        assertNull(EngineHealthRules.intakeRiseOverAmbient(34f, null))
        assertFalse(EngineHealthRules.isHeatSoak(41f, 22f))
        assertTrue(EngineHealthRules.isHeatSoak(42f, 22f))
        assertFalse(EngineHealthRules.isHeatSoak(42f, null))
    }
}
