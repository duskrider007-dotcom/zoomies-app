package com.example.zoomies.data.model

/**
 * One quiet read of the ECU's status counters and readiness monitors, taken once per trip (and
 * re-reading 0101 every 15 minutes so monitors have time to complete while driving).
 *
 * All values are nullable: a PID the ECU does not support (per the supported-PID bitmap) or that
 * did not answer is unknown, never 0. This matters for the stored P0171: "codes cleared N km ago"
 * and "O2/fuel-system monitors complete" are the useful context, and a fake zero would lie.
 */
data class EcuStatusSnapshot(
    val timestampMs: Long,
    /** 011F engine run time since start, seconds. */
    val engineRunTimeSeconds: Long? = null,
    /** 0130 warm-ups since codes cleared. */
    val warmUpsSinceCodesCleared: Int? = null,
    /** 0131 distance since codes cleared, km. */
    val kmSinceCodesCleared: Int? = null,
    /** 014E minutes since codes cleared. */
    val minutesSinceCodesCleared: Int? = null,
    /** 0121 distance with MIL on, km. */
    val kmWithMilOn: Int? = null,
    /** 014D minutes with MIL on. */
    val minutesWithMilOn: Int? = null,
    /** 0101 MIL lamp state. */
    val milOn: Boolean? = null,
    /** 0101 low 7 bits: number of DTCs this drive cycle. */
    val dtcCount: Int? = null,
    /** 0101 readiness monitors (supported/complete per monitor). */
    val readinessMonitors: List<ReadinessMonitor> = emptyList()
) {
    /** True when this is the first read of a trip that started well after the engine did. */
    val joinedAfterEngineStartSeconds: Long?
        get() = engineRunTimeSeconds?.takeIf { it > JOINED_AFTER_ENGINE_SECONDS }

    companion object {
        /** A first read above this means the app joined a trip already in progress. */
        const val JOINED_AFTER_ENGINE_SECONDS = 60L
    }
}

/**
 * A full Mode 06 monitor read repeated once per day for trend tracking. Reuses
 * [CylinderMisfireSummary]'s sibling record type; the value/limits/pass come straight from the
 * ECU's Mode 06 response.
 */
data class Mode06MonitorRecord(
    val mid: String,
    val tid: String,
    val name: String,
    val value: Float,
    val minLimit: Float,
    val maxLimit: Float,
    val unit: String,
    val passed: Boolean,
    val cylinderNumber: Int? = null
)

/** Human label for PID 0103's bank-1 fuel system status code. */
fun fuelSystemStatusLabel(code: Float?): String? = when (code?.toInt()) {
    0 -> "Off"
    1 -> "Open · cold"
    2 -> "Closed loop"
    4 -> "Open · decel"
    8 -> "Open · fault"
    16 -> "Closed · fault"
    null -> null
    else -> code.toInt().toString()
}

/** True for the two closed-loop codes (2 normal, 16 closed loop with a fault). */
fun isClosedLoop(code: Float?): Boolean = code?.toInt() == 2 || code?.toInt() == 16

