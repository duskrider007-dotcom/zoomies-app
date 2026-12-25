package com.example.zoomies.data.model

import com.example.zoomies.data.diagnostics.CylinderMisfireSummary

/**
 * One Mode 06 misfire read taken during a trip.
 *
 * [cylinders] keeps the same shape the Diagnostics screen uses: `currentCycleCount` is TID $0C
 * (the current/last driving cycle) and `historyCount` is TID $0B (the EWMA over the last ten
 * driving cycles). [allCylindersCurrentCycle] is the TID $0C value of OBDMID $A1, the general
 * misfire monitor that covers all cylinders.
 */
data class MisfireSnapshot(
    val timestampMs: Long,
    val cylinders: List<CylinderMisfireSummary> = emptyList(),
    val allCylindersCurrentCycle: Int? = null
) {
    fun cylinder(number: Int): CylinderMisfireSummary? = cylinders.find { it.cylinder == number }
}

/** Per-cylinder misfire change over a trip, derived from its [MisfireSnapshot] list. */
data class CylinderMisfireChange(
    val cylinder: Int,
    /** TID $0C count at the last read during the trip; null when that cylinder was not reported. */
    val lastCycleCount: Int?,
    /** TID $0C count at the first read during the trip. */
    val firstCycleCount: Int?,
    /**
     * last − first. The $0C counter is per ignition/drive cycle, so a first read that is already
     * non-zero means misfires happened before the trip's first read; a negative change means the
     * ECU restarted the counter (new drive cycle).
     */
    val changeDuringTrip: Int?,
    /** TID $0B ten-cycle EWMA at the last read. */
    val tenCycleAverage: Int?,
    /** TID $0B ten-cycle EWMA at the first read. */
    val firstTenCycleAverage: Int? = null
)
