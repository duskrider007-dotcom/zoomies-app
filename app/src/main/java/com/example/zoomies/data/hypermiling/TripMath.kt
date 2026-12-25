package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.TripPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object TripMath {

    /** Intervals longer than this are gaps in the data and are not integrated across. */
    const val MAX_INTEGRATION_GAP_MS = 3000L

    /** Minimum climb before gain is counted, to reject GPS vertical noise. */
    const val ELEVATION_HYSTERESIS_M = 3.0

    /** Moving-average window (points, ~1 per second) applied after the median filter. */
    const val SMOOTHING_WINDOW = 15

    /** Fixes with worse vertical accuracy than this are ignored for elevation. */
    const val MAX_VERTICAL_ACCURACY_M = 10f

    /**
     * Trapezoidal integral of [rate] (units per hour) between two timestamps.
     * Returns 0 for non-positive or over-long intervals.
     */
    fun integrateHourly(prevRate: Float, prevTimeMs: Long, rate: Float, timeMs: Long): Double {
        val dtMs = timeMs - prevTimeMs
        if (dtMs <= 0L || dtMs > MAX_INTEGRATION_GAP_MS) return 0.0
        return (prevRate + rate) / 2.0 * (dtMs / 3_600_000.0)
    }

    /**
     * Total climb in metres from mean-sea-level altitude, robust to GPS jitter:
     * 1. drop fixes with poor vertical accuracy,
     * 2. 5-point median filter, then a [SMOOTHING_WINDOW]-point moving average,
     * 3. count a climb only once it exceeds [ELEVATION_HYSTERESIS_M] above the running low.
     *
     * Returns null when there is not enough altitude data to say anything.
     */
    fun elevationGainMeters(points: List<TripPoint>): Float? {
        val alts = points.mapNotNull { p ->
            val alt = p.altitudeMeters ?: return@mapNotNull null
            val vAcc = p.verticalAccuracyMeters
            if (vAcc != null && vAcc > MAX_VERTICAL_ACCURACY_M) null else alt
        }
        if (alts.size < 5) return null

        // Median removes spikes; the moving average then removes the remaining white noise.
        val median = alts.indices.map { i ->
            val from = maxOf(0, i - 2)
            val to = minOf(alts.size - 1, i + 2)
            alts.subList(from, to + 1).sorted().let { it[it.size / 2] }
        }
        val half = SMOOTHING_WINDOW / 2
        val smoothed = median.indices.map { i ->
            val from = maxOf(0, i - half)
            val to = minOf(median.size - 1, i + half)
            median.subList(from, to + 1).average()
        }

        var gain = 0.0
        var anchor = smoothed.first()
        for (v in smoothed) {
            if (v - anchor >= ELEVATION_HYSTERESIS_M) {
                gain += v - anchor
                anchor = v
            } else if (v < anchor) {
                anchor = v
            }
        }
        return gain.toFloat()
    }

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return r * 2 * atan2(sqrt(a), sqrt(1.0 - a))
    }
}
