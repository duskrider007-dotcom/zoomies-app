package com.example.zoomies.data.fuel.receipts

import com.example.zoomies.data.fuel.FillUpDetection
import com.example.zoomies.data.model.TripPoint

/** One accepted fuel-level reading and when it was taken. */
data class GaugeReading(val levelPercent: Float, val atMs: Long)

/** The fuel gauge just before and just after a suspected fill, either side possibly unknown. */
data class GaugeWindow(val before: GaugeReading?, val after: GaugeReading?) {
    /** (after − before) as litres of the 55 L tank; null unless both sides are known. */
    fun riseLitres(tankLitres: Float = FillUpDetection.TANK_LITRES): Double? {
        val start = before?.levelPercent ?: return null
        val end = after?.levelPercent ?: return null
        return (end - start) / 100.0 * tankLitres
    }
}

/**
 * Finds the fuel-gauge evidence around a pump time.
 *
 * The caller passes the points of the trip(s) adjacent to the pump time, concatenated: the last
 * trip that started at or before the pump time and the first trip that started after it. A
 * pay-at-pump stop is usually *inside* one trip (trips only auto-finish after 5 minutes of
 * engine-off), so the search looks for the engine-off gap rather than a trip boundary.
 *
 * Only fresh (`!obdStale`) parked rows (speed < 1) are used: the gauge is noisy while moving and
 * a stale row carries no real reading. The median of the rows near each anchor is the level, so
 * one bad PID frame cannot move a decision.
 */
object ReceiptGauge {

    private const val GAP_MS = 60_000L
    private const val BEFORE_WINDOW_MS = FillUpDetection.END_WINDOW_MS   // 30 s
    private const val AFTER_WINDOW_MS = FillUpDetection.START_WINDOW_MS  // 20 s
    private const val PAIR_LOOKAHEAD_MS = 15 * 60_000L

    fun around(points: List<TripPoint>, atMs: Long): GaugeWindow {
        val sorted = points.sortedBy { it.timestamp }
        val fresh = sorted.filter { !it.obdStale && it.fuelLevelPercent != null }
        val parked = sorted.filter { !it.obdStale && it.fuelLevelPercent != null && it.speedKmh < 1f }

        // The fuelling stop: the first engine-off gap in the fresh rows that brackets the pump
        // time (b at/after the pump, a not implausibly later than the pump).
        var stopBefore: TripPoint? = null
        var stopAfter: TripPoint? = null
        for (i in 0 until fresh.size - 1) {
            val a = fresh[i]
            val b = fresh[i + 1]
            if (b.timestamp - a.timestamp >= GAP_MS &&
                b.timestamp >= atMs &&
                a.timestamp <= atMs + PAIR_LOOKAHEAD_MS
            ) {
                stopBefore = a
                stopAfter = b
                break
            }
        }

        val beforeAnchor: TripPoint?
        val afterAnchor: TripPoint?
        if (stopBefore != null && stopAfter != null) {
            beforeAnchor = parked.lastOrNull { it.timestamp <= stopBefore.timestamp }
            afterAnchor = parked.firstOrNull { it.timestamp >= stopAfter.timestamp }
        } else {
            // No engine-off gap: fall back to the parked clusters straddling the pump time.
            beforeAnchor = parked.lastOrNull { it.timestamp <= atMs }
            afterAnchor = parked.firstOrNull { it.timestamp > atMs }
        }

        return GaugeWindow(
            before = medianBefore(parked, beforeAnchor),
            after = medianAfter(parked, afterAnchor)
        )
    }

    /** Median level of the parked rows in the 30 s ending at [anchor], timestamped at the anchor. */
    private fun medianBefore(parked: List<TripPoint>, anchor: TripPoint?): GaugeReading? {
        if (anchor == null) return null
        return medianReading(parked, anchor, BEFORE_WINDOW_MS) { p -> anchor.timestamp - p.timestamp }.let { level ->
            level?.let { GaugeReading(it, anchor.timestamp) }
        }
    }

    /** Median level of the parked rows in the 20 s starting at [anchor], timestamped at the anchor. */
    private fun medianAfter(parked: List<TripPoint>, anchor: TripPoint?): GaugeReading? {
        if (anchor == null) return null
        return medianReading(parked, anchor, AFTER_WINDOW_MS) { p -> p.timestamp - anchor.timestamp }.let { level ->
            level?.let { GaugeReading(it, anchor.timestamp) }
        }
    }

    /** Median of the parked levels whose age from [anchor] is 0..[windowMs]. */
    private fun medianReading(
        parked: List<TripPoint>,
        anchor: TripPoint,
        windowMs: Long,
        ageOf: (TripPoint) -> Long
    ): Float? {
        val values = parked.asSequence()
            .filter { ageOf(it) in 0..windowMs }
            .mapNotNull { it.fuelLevelPercent }
            .sorted()
            .toList()
        return if (values.isEmpty()) null else values[(values.size - 1) / 2]
    }
}
