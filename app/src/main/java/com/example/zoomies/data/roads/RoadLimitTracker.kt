package com.example.zoomies.data.roads

import kotlin.math.max

/**
 * Follows which road the car is on and gives its speed limit.
 *
 * GPS wanders by several metres, so near crossings, overpasses and side roads the closest road is
 * often the wrong one. Three things keep the answer steady: a road has to run the way the car is
 * heading, it gets a head start when its limit is the one already showing, and a slow side road is
 * unlikely while the car goes much faster than its limit. A new limit also has to hold for
 * [SETTLE_MS]. On ramps, which are rarely signed, the last limit stays.
 *
 * Not thread-safe: call it from the polling cycle only.
 */
class RoadLimitTracker(private val map: SpeedLimitMap) {

    private var current: RoadLimit? = null
    private var pending: RoadLimit? = null
    private var pendingSinceMs = 0L
    private var lastOnRoadMs = 0L
    private var lastFixMs = 0L

    /** [fixMs] is the time of the GPS fix: the same fix again changes nothing. Null while no road is known. */
    fun update(fixMs: Long, latitude: Double, longitude: Double, speedKmh: Float, headingDeg: Float?): RoadLimit? {
        if (fixMs == lastFixMs) return current
        if (fixMs < lastFixMs || fixMs - lastFixMs > FORGET_MS) reset()
        lastFixMs = fixMs
        // Below walking pace the heading is noise; the road has not changed while standing still either.
        if (current != null && speedKmh < 5f) return current

        val best = map.roadsNear(latitude, longitude, headingDeg.takeIf { speedKmh >= 8f })
            .filter { it.alignment >= MIN_ALIGNMENT }
            .minByOrNull { cost(it, speedKmh) }
        if (best == null) {
            if (fixMs - lastOnRoadMs > FORGET_MS) current = null
            pending = null
            return current
        }
        lastOnRoadMs = fixMs
        if (best.kmh == 0) {
            pending = null
            return current
        }
        val limit = RoadLimit(best.kmh, posted = !best.guessed)
        when {
            current == null || limit.kmh == current?.kmh -> {
                current = limit
                pending = null
            }
            limit != pending -> {
                pending = limit
                pendingSinceMs = fixMs
            }
            fixMs - pendingSinceMs >= SETTLE_MS -> {
                current = limit
                pending = null
            }
        }
        return current
    }

    fun reset() {
        current = null
        pending = null
        lastOnRoadMs = 0L
        lastFixMs = 0L
    }

    /** Metres away, with the other clues turned into metres. */
    private fun cost(road: SpeedLimitMap.Road, speedKmh: Float): Float {
        val turned = 40f * (1f - road.alignment)
        val tooFast = if (road.kmh == 0) 0f else max(0f, speedKmh - road.kmh - 20f) * 0.8f
        val headStart = if (road.kmh == current?.kmh) 8f else 0f
        return road.distanceM + turned + tooFast - headStart
    }

    private companion object {
        /** About 35 degrees off. */
        const val MIN_ALIGNMENT = 0.82f
        const val SETTLE_MS = 2_000L
        const val FORGET_MS = 15_000L
    }
}
