package com.example.zoomies.car

import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.hypermiling.HypermilingMetrics
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.ui.screens.dashboard.DialTone
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exact model outputs for the car gauges, in both unit systems and every no-data state. */
class CarGaugeModelTest {

    private val now = 1_000_000L

    private fun reading(pid: ObdPid, value: Float, timestamp: Long = now) =
        SensorReading(pid, value, timestamp)

    private fun input(
        readings: Map<ObdPid, SensorReading> = emptyMap(),
        metrics: HypermilingMetrics = HypermilingMetrics(instantLPer100Km = 5.4f, fuelFlowKnown = true),
        unitSystem: UnitSystem = UnitSystem.METRIC,
        connectionState: ConnectionState = ConnectionState.CONNECTED,
        hasSavedAdapter: Boolean = true,
        coach: CoachState = CoachState(timestampMs = now)
    ) = CarGaugeInput(readings, metrics, unitSystem, connectionState, hasSavedAdapter, now, coach)

    private fun liveReadings(
        speed: Float = 88.4f,
        rpm: Float = 2374f,
        coolant: Float = 91f,
        timestamp: Long = now
    ) = mapOf(
        ObdPid.VEHICLE_SPEED to reading(ObdPid.VEHICLE_SPEED, speed, timestamp),
        ObdPid.ENGINE_RPM to reading(ObdPid.ENGINE_RPM, rpm, timestamp),
        ObdPid.COOLANT_TEMP to reading(ObdPid.COOLANT_TEMP, coolant, timestamp)
    )

    // --- Metric --------------------------------------------------------------

    @Test
    fun metricGaugesShowExactStrings() {
        val dash = CarGaugeModel.build(input(readings = liveReadings()))

        assertEquals("SPEED", dash.speed.label)
        assertEquals("88", dash.speed.reading.readout)
        assertEquals("km/h", dash.speed.reading.unit)
        assertEquals(88.4f, dash.speed.reading.needleValue)
        assertEquals(DialTone.NORMAL, dash.speed.reading.tone)
        assertEquals(160f, dash.speed.scale.max)
        assertEquals(listOf(0f, 20f, 40f, 60f, 80f, 100f, 120f, 140f, 160f), dash.speed.scale.majorTicks)
        assertEquals(1, dash.speed.scale.minorPerMajor)

        val (rpm, coolant, economy) = dash.strips
        assertEquals(listOf(CarGaugeId.RPM, CarGaugeId.COOLANT, CarGaugeId.ECONOMY), dash.strips.map { it.id })

        assertEquals("RPM", rpm.label)
        assertEquals("2350", rpm.reading.readout)
        assertEquals("rpm", rpm.reading.unit)
        assertEquals(2374f, rpm.reading.needleValue) // needle stays unrounded
        assertEquals(7000f, rpm.scale.max)
        assertEquals(0, rpm.scale.minorPerMajor)
        assertTrue(rpm.zones.isEmpty())

        assertEquals("COOLANT", coolant.label)
        assertEquals("91", coolant.reading.readout)
        assertEquals("°C", coolant.reading.unit)
        assertEquals(91f, coolant.reading.needleValue)
        assertNull(coolant.reading.caption) // "normal" is noise while driving
        assertEquals(40f, coolant.scale.min)
        assertEquals(120f, coolant.scale.max)
        assertEquals(2, coolant.zones.size)

        assertEquals("ECONOMY", economy.label)
        assertEquals("5.4", economy.reading.readout)
        assertEquals("L/100 km", economy.reading.unit)
        assertEquals(5.4f, economy.reading.needleValue)
        assertEquals(DialTone.NORMAL, economy.reading.tone)
        assertEquals(20f, economy.scale.max)
    }

    @Test
    fun rpmReadoutRoundsToNearestFifty() {
        val down = CarGaugeModel.build(input(readings = liveReadings(rpm = 2374f)))
        assertEquals("2350", down.strips[0].reading.readout)
        val up = CarGaugeModel.build(input(readings = liveReadings(rpm = 2376f)))
        assertEquals("2400", up.strips[0].reading.readout)
        assertEquals(2376f, up.strips[0].reading.needleValue)
    }

    // --- Imperial ------------------------------------------------------------

    @Test
    fun imperialGaugesShowExactStrings() {
        val dash = CarGaugeModel.build(
            input(readings = liveReadings(speed = 100f), unitSystem = UnitSystem.IMPERIAL)
        )

        assertEquals("62", dash.speed.reading.readout)
        assertEquals("mph", dash.speed.reading.unit)
        assertEquals(62.1371f, dash.speed.reading.needleValue!!, 0.001f)
        assertEquals(100f, dash.speed.scale.max)
        assertEquals(listOf(0f, 20f, 40f, 60f, 80f, 100f), dash.speed.scale.majorTicks)

        val (rpm, coolant, economy) = dash.strips
        assertEquals("2350", rpm.reading.readout)
        assertEquals("rpm", rpm.reading.unit)

        // Needle and scale stay in °C; only the readout converts (91 °C = 195.8 °F).
        assertEquals("196", coolant.reading.readout)
        assertEquals("°F", coolant.reading.unit)
        assertEquals(91f, coolant.reading.needleValue)
        assertEquals(120f, coolant.scale.max)
        assertNull(coolant.reading.caption)

        assertEquals("43.6", economy.reading.readout)
        assertEquals("MPG", economy.reading.unit)
        assertEquals(235.214583f / 5.4f, economy.reading.needleValue!!, 0.001f)
        assertEquals(60f, economy.scale.max)
        assertEquals(listOf(0f, 10f, 20f, 30f, 40f, 50f, 60f), economy.scale.majorTicks)
        assertEquals(0, economy.scale.minorPerMajor)
        assertNull(economy.reading.caption)
    }

    // --- Missing / stale -----------------------------------------------------

    @Test
    fun missingValuesShowNoValueWithNullNeedle() {
        val dash = CarGaugeModel.build(input(readings = emptyMap()))

        assertEquals(EngineHealthRules.NO_VALUE, dash.speed.reading.readout)
        assertNull(dash.speed.reading.needleValue)
        assertEquals("km/h", dash.speed.reading.unit)
        assertEquals(DialTone.MUTED, dash.speed.reading.tone)

        val (rpm, coolant, economy) = dash.strips
        assertEquals(EngineHealthRules.NO_VALUE, rpm.reading.readout)
        assertNull(rpm.reading.needleValue)
        assertEquals("rpm", rpm.reading.unit)
        assertEquals(DialTone.MUTED, rpm.reading.tone)

        assertEquals(EngineHealthRules.NO_VALUE, coolant.reading.readout)
        assertNull(coolant.reading.needleValue)
        assertEquals(DialTone.MUTED, coolant.reading.tone)
        assertEquals("no coolant data", coolant.reading.caption)

        // Metrics are left over from before the disconnect, but with no fresh RPM they
        // must not be shown as live economy.
        assertEquals(EngineHealthRules.NO_VALUE, economy.reading.readout)
        assertNull(economy.reading.needleValue)
        assertEquals(DialTone.MUTED, economy.reading.tone)
        assertEquals("no fuel data", economy.reading.caption)
    }

    @Test
    fun staleValuesAreTreatedAsMissing() {
        val old = now - 60_000L
        val dash = CarGaugeModel.build(
            input(readings = liveReadings(timestamp = old), unitSystem = UnitSystem.IMPERIAL)
        )
        assertEquals(EngineHealthRules.NO_VALUE, dash.speed.reading.readout)
        assertNull(dash.speed.reading.needleValue)
        assertEquals("mph", dash.speed.reading.unit)
        assertEquals(EngineHealthRules.NO_VALUE, dash.strips[0].reading.readout)
        assertEquals(EngineHealthRules.NO_VALUE, dash.strips[1].reading.readout)
        assertEquals("°F", dash.strips[1].reading.unit)
        assertEquals(EngineHealthRules.NO_VALUE, dash.strips[2].reading.readout)
    }

    @Test
    fun leftoverMetricsWithoutFreshRpmShowUnknownEconomy() {
        // Only RPM is stale; speed/coolant fresh. Economy still goes unknown.
        val readings = liveReadings().toMutableMap()
        readings[ObdPid.ENGINE_RPM] = reading(ObdPid.ENGINE_RPM, 2400f, now - 60_000L)
        val dash = CarGaugeModel.build(input(readings = readings))
        assertEquals("88", dash.speed.reading.readout)
        assertEquals(EngineHealthRules.NO_VALUE, dash.strips[2].reading.readout)
        assertEquals("no fuel data", dash.strips[2].reading.caption)
    }

    // --- Economy special states ----------------------------------------------

    @Test
    fun fuelCutReadsAsNothingBurnedWithoutAbbreviations() {
        // The flow is often reported as unknown while the injectors are off.
        val metrics = HypermilingMetrics(instantLPer100Km = 5.4f, fuelFlowKnown = false, isDfcoActive = true)
        val metric = CarGaugeModel.build(input(readings = liveReadings(), metrics = metrics)).strips[2].reading
        assertEquals("0.0", metric.readout)
        assertEquals("L/100 km", metric.unit)
        assertEquals(DialTone.NORMAL, metric.tone)
        // "0.0 MPG" would say the opposite of what is happening.
        val imperial = CarGaugeModel.build(
            input(readings = liveReadings(), metrics = metrics, unitSystem = UnitSystem.IMPERIAL)
        ).strips[2].reading
        assertEquals(EngineHealthRules.NO_VALUE, imperial.readout)
        assertEquals("MPG", imperial.unit)
    }

    @Test
    fun idlingInfinityInBothUnitSystems() {
        val metrics = HypermilingMetrics(instantLPer100Km = Float.POSITIVE_INFINITY, fuelFlowKnown = true)

        val metric = CarGaugeModel.build(input(readings = liveReadings(), metrics = metrics))
        assertEquals("∞", metric.strips[2].reading.readout)
        assertEquals("L/100 km", metric.strips[2].reading.unit)
        assertEquals(Float.POSITIVE_INFINITY, metric.strips[2].reading.needleValue)
        assertEquals("idling", metric.strips[2].reading.caption)

        val imperial = CarGaugeModel.build(
            input(readings = liveReadings(), metrics = metrics, unitSystem = UnitSystem.IMPERIAL)
        )
        assertEquals("0.0", imperial.strips[2].reading.readout)
        assertEquals("MPG", imperial.strips[2].reading.unit)
        assertEquals(0f, imperial.strips[2].reading.needleValue)
        assertEquals("idling", imperial.strips[2].reading.caption)
        assertEquals(60f, imperial.strips[2].scale.max)
    }

    // --- Speed correction ----------------------------------------------------

    @Test
    fun speedIsNotCorrectedTwice() {
        // VEHICLE_SPEED in the readings map is already tire-corrected by the repository;
        // the model must pass the value through untouched (in km/h) or convert units only.
        val dash = CarGaugeModel.build(input(readings = liveReadings(speed = 88.4f)))
        assertEquals(88.4f, dash.speed.reading.needleValue)
    }

    @Test
    fun coolantCaptionsStayForNonNormalStates() {
        val warming = CarGaugeModel.build(input(readings = liveReadings(coolant = 50f)))
        assertEquals("warming up", warming.strips[1].reading.caption)
        val hot = CarGaugeModel.build(input(readings = liveReadings(coolant = 103f)))
        assertEquals("running hot", hot.strips[1].reading.caption)
        val overheating = CarGaugeModel.build(input(readings = liveReadings(coolant = 110f)))
        assertEquals("overheating", overheating.strips[1].reading.caption)
    }

    // --- Status --------------------------------------------------------------

    @Test
    fun statusIsNullOnlyWhenConnected() {
        assertNull(CarGaugeModel.build(input(connectionState = ConnectionState.CONNECTED)).status)
        assertEquals(
            "No adapter set up",
            CarGaugeModel.build(
                input(connectionState = ConnectionState.DISCONNECTED, hasSavedAdapter = false)
            ).status?.detail
        )
        assertEquals(
            "Adapter not connected",
            CarGaugeModel.build(
                input(connectionState = ConnectionState.DISCONNECTED, hasSavedAdapter = true)
            ).status?.detail
        )
        assertEquals(
            "Connecting to the adapter…",
            CarGaugeModel.build(input(connectionState = ConnectionState.CONNECTING)).status?.detail
        )
    }
}
