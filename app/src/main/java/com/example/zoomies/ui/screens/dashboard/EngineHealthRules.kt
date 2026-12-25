package com.example.zoomies.ui.screens.dashboard

import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.PidPriority
import com.example.zoomies.data.model.SensorReading
import kotlin.math.abs

/**
 * Thresholds and classifications for the live dash's Engine tab.
 *
 * All functions here are pure so the UI only formats and colours what they return. The
 * dashboard follows the app's "zero is not a value" rule: a PID that is unsupported or
 * older than its freshness window has no value at all (the UI shows "—"), never 0.
 */
object EngineHealthRules {

    /** Fast PIDs (HIGH/MEDIUM priority) are polled every cycle or two; 5 s means lost data. */
    const val FRESH_WINDOW_MS = 5_000L

    /** Slow PIDs (LOW priority) are polled every 8th cycle; 30 s means lost data. */
    const val SLOW_FRESH_WINDOW_MS = 30_000L

    /** |total trim| at or below this is healthy. */
    const val TRIM_OK_PERCENT = 5f

    /** |total trim| above this is an alert (P0171 territory). */
    const val TRIM_ALERT_PERCENT = 10f

    /** Below this the direction text says "near neutral" instead of lean/rich. */
    const val TRIM_DIRECTION_DEADBAND_PERCENT = 1f

    const val COOLANT_WARM_C = 70f
    const val COOLANT_CAUTION_C = 100f
    const val COOLANT_ALERT_C = 105f

    /** Charging system thresholds while the engine is running. */
    const val LOW_VOLTAGE_V = 12.4f
    const val NORMAL_VOLTAGE_LOW_V = 13.5f
    const val NORMAL_VOLTAGE_HIGH_V = 14.8f

    /** Intake air this much warmer than ambient is heat soak, which brings knock closer. */
    const val HEAT_SOAK_DELTA_C = 20f

    /** At or above this RPM the engine is considered running for charging checks. */
    const val ENGINE_RUNNING_RPM = 300f

    /** "Not reported" marker used by the UI. */
    const val NO_VALUE = "—"

    // ------------------------------------------------------------------------------------
    // Freshness
    // ------------------------------------------------------------------------------------

    fun maxAgeMs(priority: PidPriority): Long = when (priority) {
        PidPriority.LOW -> SLOW_FRESH_WINDOW_MS
        PidPriority.HIGH, PidPriority.MEDIUM -> FRESH_WINDOW_MS
    }

    fun isFresh(reading: SensorReading?, nowMs: Long): Boolean =
        reading != null && isFresh(reading, reading.pid, nowMs)

    fun isFresh(reading: SensorReading?, pid: ObdPid, nowMs: Long): Boolean {
        if (reading == null) return false
        val age = nowMs - reading.timestamp
        return age in 0..maxAgeMs(pid.priority)
    }

    fun freshReading(readings: Map<ObdPid, SensorReading>, pid: ObdPid, nowMs: Long): SensorReading? =
        readings[pid]?.takeIf { isFresh(it, pid, nowMs) }

    /** Current value, or null when the PID is missing, unsupported or stale. */
    fun freshValue(readings: Map<ObdPid, SensorReading>, pid: ObdPid, nowMs: Long): Float? =
        freshReading(readings, pid, nowMs)?.rawValue

    fun engineRunning(engineRpm: Float?): Boolean = (engineRpm ?: 0f) >= ENGINE_RUNNING_RPM

    // ------------------------------------------------------------------------------------
    // Fuel trims (P0171 relevance)
    // ------------------------------------------------------------------------------------

    enum class TrimSeverity { OK, CAUTION, ALERT }

    /** STFT + LTFT; null unless both were read (a missing side is unknown, not 0%). */
    fun totalTrim(shortTermPercent: Float?, longTermPercent: Float?): Float? =
        if (shortTermPercent == null || longTermPercent == null) null else shortTermPercent + longTermPercent

    fun trimSeverity(totalPercent: Float): TrimSeverity = when {
        abs(totalPercent) <= TRIM_OK_PERCENT -> TrimSeverity.OK
        abs(totalPercent) <= TRIM_ALERT_PERCENT -> TrimSeverity.CAUTION
        else -> TrimSeverity.ALERT
    }

    /**
     * Positive trim means the ECU is adding fuel, i.e. the engine is running lean.
     * A sustained high positive total is what triggers P0171 on this car.
     */
    fun trimDirection(totalPercent: Float): String = when {
        totalPercent > TRIM_DIRECTION_DEADBAND_PERCENT -> "adding fuel (running lean)"
        totalPercent < -TRIM_DIRECTION_DEADBAND_PERCENT -> "pulling fuel (running rich)"
        else -> "near neutral"
    }

    // ------------------------------------------------------------------------------------
    // Coolant
    // ------------------------------------------------------------------------------------

    enum class CoolantState(val label: String) {
        WARMING_UP("warming up"),
        NORMAL("normal"),
        CAUTION("running hot"),
        ALERT("overheating")
    }

    fun coolantState(celsius: Float): CoolantState = when {
        celsius < COOLANT_WARM_C -> CoolantState.WARMING_UP
        celsius <= COOLANT_CAUTION_C -> CoolantState.NORMAL
        celsius <= COOLANT_ALERT_C -> CoolantState.CAUTION
        else -> CoolantState.ALERT
    }

    // ------------------------------------------------------------------------------------
    // Charging voltage
    // ------------------------------------------------------------------------------------

    enum class VoltageState(val label: String) {
        NOT_CHARGING("not charging?"),
        LOW("low voltage"),
        NORMAL("normal"),
        HIGH("high voltage")
    }

    fun voltageState(volts: Float, engineRunning: Boolean): VoltageState = when {
        engineRunning && volts < LOW_VOLTAGE_V -> VoltageState.NOT_CHARGING
        volts < LOW_VOLTAGE_V -> VoltageState.LOW
        // 12.4-13.5 V is a weak alternator with the engine running, but a rested
        // battery with the engine off sits there legitimately.
        volts < NORMAL_VOLTAGE_LOW_V -> if (engineRunning) VoltageState.LOW else VoltageState.NORMAL
        volts <= NORMAL_VOLTAGE_HIGH_V -> VoltageState.NORMAL
        else -> VoltageState.HIGH
    }

    // ------------------------------------------------------------------------------------
    // Knock
    // ------------------------------------------------------------------------------------

    enum class KnockState(val label: String) {
        NONE("within leeway"),
        EXCUSED("excused (hard pull / small)"),
        FLAGGED("flagged — timing pulled")
    }

    /** The Mazda knock PID is negative when the ECU pulls timing; display it as positive retard. */
    fun retardDegrees(rawKnockRetard: Float?): Float? = rawKnockRetard?.let {
        val retard = -it
        // Normalise -0.0 to +0.0 so "0.0°" and equality checks behave.
        if (retard <= 0f) 0f else retard
    }

    fun knockState(retardDeg: Float, flagged: Boolean, excused: Boolean): KnockState = when {
        retardDeg <= 0f -> KnockState.NONE
        flagged -> KnockState.FLAGGED
        excused -> KnockState.EXCUSED
        // Retard below the monitor's ignore threshold: visible, but no note needed.
        else -> KnockState.NONE
    }

    // ------------------------------------------------------------------------------------
    // Lambda
    // ------------------------------------------------------------------------------------

    fun measuredLambda(wideband: Float?, current: Float?): Float? = wideband ?: current

    fun lambdaDifference(commanded: Float?, measured: Float?): Float? =
        if (commanded == null || measured == null) null else measured - commanded

    // ------------------------------------------------------------------------------------
    // DI fuel rail
    // ------------------------------------------------------------------------------------

    fun railDeviationPercent(actualBar: Float?, commandedBar: Float?): Float? = when {
        actualBar == null || commandedBar == null || commandedBar <= 0f -> null
        else -> (actualBar - commandedBar) / commandedBar * 100f
    }

    // ------------------------------------------------------------------------------------
    // Intake heat soak
    // ------------------------------------------------------------------------------------

    fun intakeRiseOverAmbient(intakeC: Float?, ambientC: Float?): Float? =
        if (intakeC == null || ambientC == null) null else intakeC - ambientC

    fun isHeatSoak(intakeC: Float?, ambientC: Float?): Boolean {
        val rise = intakeRiseOverAmbient(intakeC, ambientC) ?: return false
        return rise >= HEAT_SOAK_DELTA_C
    }
}
