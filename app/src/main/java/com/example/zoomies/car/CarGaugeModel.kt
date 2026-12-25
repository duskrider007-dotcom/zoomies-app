package com.example.zoomies.car

import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.hypermiling.EconomyFormat
import com.example.zoomies.data.hypermiling.HypermilingMetrics
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.ui.components.ConnectionLook
import com.example.zoomies.ui.components.connectionLook
import com.example.zoomies.ui.screens.dashboard.ClusterDialRules
import com.example.zoomies.ui.screens.dashboard.DialReading
import com.example.zoomies.ui.screens.dashboard.DialScale
import com.example.zoomies.ui.screens.dashboard.DialTone
import com.example.zoomies.ui.screens.dashboard.DialZone
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules
import kotlin.math.round

enum class CarGaugeId { SPEED, RPM, COOLANT, ECONOMY }

data class CarGauge(
    val id: CarGaugeId,
    val label: String,
    val reading: DialReading,
    val scale: DialScale,
    val zones: List<DialZone> = emptyList()
)

data class CarGaugeInput(
    val readings: Map<ObdPid, SensorReading>,
    val metrics: HypermilingMetrics,
    val unitSystem: UnitSystem,
    val connectionState: ConnectionState,
    val hasSavedAdapter: Boolean,
    val nowMs: Long,
    val coach: CoachState = CoachState()
)

data class CarDashboard(
    val speed: CarGauge,
    val strips: List<CarGauge>,
    val status: ConnectionLook?,
    /** Fresh vehicle speed in km/h, or null when missing or stale (the speed bar's scale unit). */
    val speedKmh: Float? = null
)

/**
 * Builds the four car gauges from one snapshot. Pure: all thresholds/scales come from the
 * phone dial rules, freshness from [EngineHealthRules], and [CarGaugeInput.nowMs] is wall
 * clock because `SensorReading.timestamp` is.
 */
object CarGaugeModel {

    private val SPEED_SCALE_METRIC = DialScale(
        0f, 160f, listOf(0f, 20f, 40f, 60f, 80f, 100f, 120f, 140f, 160f), 1
    )
    private val SPEED_SCALE_IMPERIAL = DialScale(
        0f, 100f, listOf(0f, 20f, 40f, 60f, 80f, 100f), 1
    )
    private val RPM_SCALE = DialScale(
        0f, 7000f, listOf(0f, 1000f, 2000f, 3000f, 4000f, 5000f, 6000f, 7000f), 0
    )
    private val ECONOMY_SCALE_IMPERIAL = DialScale(
        0f, 60f, listOf(0f, 10f, 20f, 30f, 40f, 50f, 60f), 0
    )

    fun build(input: CarGaugeInput): CarDashboard {
        val imperial = input.unitSystem == UnitSystem.IMPERIAL
        val speed = speedGauge(input, imperial)
        val rpmValue = EngineHealthRules.freshValue(input.readings, ObdPid.ENGINE_RPM, input.nowMs)
        val strips = listOf(
            rpmGauge(rpmValue),
            coolantGauge(
                EngineHealthRules.freshValue(input.readings, ObdPid.COOLANT_TEMP, input.nowMs),
                imperial
            ),
            economyGauge(input, imperial, rpmValue != null)
        )
        val speedKmh = EngineHealthRules.freshValue(input.readings, ObdPid.VEHICLE_SPEED, input.nowMs)
        val status = if (input.connectionState == ConnectionState.CONNECTED) {
            null
        } else {
            connectionLook(input.connectionState, input.hasSavedAdapter)
        }
        return CarDashboard(speed = speed, strips = strips, status = status, speedKmh = speedKmh)
    }

    private fun missing(unit: String): DialReading =
        DialReading(needleValue = null, readout = EngineHealthRules.NO_VALUE, unit = unit, tone = DialTone.MUTED, caption = null)

    private fun speedGauge(input: CarGaugeInput, imperial: Boolean): CarGauge {
        // VEHICLE_SPEED is already tire-corrected by the repository; never correct it again.
        val kmh = EngineHealthRules.freshValue(input.readings, ObdPid.VEHICLE_SPEED, input.nowMs)
        return if (imperial) {
            val reading = if (kmh == null) {
                missing("mph")
            } else {
                val mph = kmh * 0.621371f
                DialReading(mph, "%.0f".format(mph), "mph", DialTone.NORMAL, null)
            }
            CarGauge(CarGaugeId.SPEED, "SPEED", reading, SPEED_SCALE_IMPERIAL)
        } else {
            val reading = if (kmh == null) {
                missing("km/h")
            } else {
                DialReading(kmh, "%.0f".format(kmh), "km/h", DialTone.NORMAL, null)
            }
            CarGauge(CarGaugeId.SPEED, "SPEED", reading, SPEED_SCALE_METRIC)
        }
    }

    private fun rpmGauge(rpm: Float?): CarGauge {
        val reading = if (rpm == null) {
            missing("rpm")
        } else {
            // Round the readout to the nearest 50 so the digits do not flicker; the needle
            // keeps the unrounded value. No redline zone: the redline is unknown.
            val rounded = round(rpm / 50f) * 50f
            DialReading(rpm, "%.0f".format(rounded), "rpm", DialTone.NORMAL, null)
        }
        return CarGauge(CarGaugeId.RPM, "RPM", reading, RPM_SCALE)
    }

    private fun coolantGauge(celsius: Float?, imperial: Boolean): CarGauge {
        val coolant = ClusterDialRules.coolant(celsius)
        val reading = if (imperial) {
            // Needle and scale stay in °C; only the readout is converted.
            val readout = if (celsius == null) coolant.readout else "%.0f".format(celsius * 9f / 5f + 32f)
            coolant.copy(readout = readout, unit = "°F")
        } else {
            coolant
        }
        // "normal" is noise while driving; warming-up/caution/alert captions stay.
        val captioned = if (reading.tone == DialTone.NORMAL) reading.copy(caption = null) else reading
        return CarGauge(CarGaugeId.COOLANT, "COOLANT", captioned, ClusterDialRules.COOLANT_SCALE, ClusterDialRules.COOLANT_ZONES)
    }

    private fun economyGauge(input: CarGaugeInput, imperial: Boolean, hasFreshRpm: Boolean): CarGauge {
        // Metrics can be left over from before a disconnect; trust them only with fresh RPM.
        val isDfco = hasFreshRpm && input.metrics.isDfcoActive
        val fuelFlowKnown = hasFreshRpm && input.metrics.fuelFlowKnown
        val instant = input.metrics.instantLPer100Km
        // Fuel cut is a plain 0.0 here, not the phone dial's "DFCO": no abbreviations at the wheel.
        val metricReading = ClusterDialRules.economy(false, isDfco || fuelFlowKnown, if (isDfco) 0f else instant)
        if (!imperial) {
            return CarGauge(CarGaugeId.ECONOMY, "ECONOMY", metricReading, ClusterDialRules.ECONOMY_SCALE)
        }
        // Burning nothing has no MPG to show, and "0.0" would read as the worst there is.
        if (isDfco) return CarGauge(CarGaugeId.ECONOMY, "ECONOMY", missing("MPG"), ECONOMY_SCALE_IMPERIAL)
        if (!fuelFlowKnown) return CarGauge(CarGaugeId.ECONOMY, "ECONOMY", metricReading, ECONOMY_SCALE_IMPERIAL)
        val mpg = if (instant.isInfinite() || instant <= 0f || instant.isNaN()) {
            0f
        } else {
            235.214583f / instant
        }
        val reading = DialReading(
            needleValue = mpg,
            readout = EconomyFormat.mpg(instant),
            unit = "MPG",
            tone = DialTone.NORMAL,
            caption = if (instant == Float.POSITIVE_INFINITY) "idling" else null
        )
        return CarGauge(CarGaugeId.ECONOMY, "ECONOMY", reading, ECONOMY_SCALE_IMPERIAL)
    }
}
