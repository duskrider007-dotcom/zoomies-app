package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.TripPoint

/**
 * Pure rules about what counts as part of a trip.
 *
 * The recorder keeps writing GPS-only rows through the five-minute engine-off auto-finish wait.
 * Those parked rows are not "missing engine data" — the engine was deliberately switched off —
 * so they are trimmed from the end of the finished trip and excluded from digest coverage.
 * GPS-only rows *inside* the trip are kept: those are real data gaps (or a short stop).
 */
object TripTail {

    /** Above this speed an OBD-stale row is a real gap, not a parked row. */
    const val MOVING_STALE_MIN_KMH = 3f

    /**
     * Removes trailing rows that are OBD-stale and later than the trip's end (the last moment
     * the car was actually in use). Everything before the end — including GPS-only rows while
     * moving or stopped briefly — stays.
     */
    fun trimParkedTail(points: List<TripPoint>, endTimeMs: Long): List<TripPoint> =
        points.dropLastWhile { it.obdStale && it.timestamp > endTimeMs }

    /**
     * Digest/summary coverage: fresh rows over (fresh + OBD-stale rows while the car was moving).
     * Parked stale rows are not missing data and must never reduce coverage.
     */
    fun coverageRows(points: List<TripPoint>): Pair<Int, Int> {
        val fresh = points.count { !it.obdStale }
        val movingStale = points.count { it.obdStale && it.speedKmh > MOVING_STALE_MIN_KMH }
        return fresh to (fresh + movingStale)
    }

    /** Percentage of the countable rows that had fresh OBD data; null with no rows. */
    fun coveragePercent(points: List<TripPoint>): Double? {
        val (fresh, denominator) = coverageRows(points)
        return if (denominator > 0) fresh * 100.0 / denominator else null
    }
}
