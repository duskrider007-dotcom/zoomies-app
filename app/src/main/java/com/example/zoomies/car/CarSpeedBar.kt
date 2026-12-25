package com.example.zoomies.car

import com.example.zoomies.data.coach.CoachState
import kotlin.math.roundToInt

/** How far the speed bar reaches on either side of the road's limit. */
const val SPEED_BAR_REACH_KMH = 20

/**
 * The speed bar for one stretch of road: the limit in the middle, [SPEED_BAR_REACH_KMH] on either
 * side, and the best speeds in green. Whole km/h, so that a hair's change in the coach's sums does
 * not count as a new bar. Labels are converted for display; positions never are.
 */
data class SpeedBar(
    val limitKmh: Int,
    val posted: Boolean,
    val bestLowKmh: Int?,
    val bestHighKmh: Int?
) {
    val lowKmh: Int = (limitKmh - SPEED_BAR_REACH_KMH).coerceAtLeast(0)
    val highKmh: Int = lowKmh + 2 * SPEED_BAR_REACH_KMH

    /** Where [kmh] lies on the bar, 0 at the left end and 1 at the right; speeds off the bar stop at its ends. */
    fun fraction(kmh: Float): Float = ((kmh - lowKmh) / (highKmh - lowKmh)).coerceIn(0f, 1f)

    /** -1 when [kmh] is off the left end, 1 off the right end, 0 on the bar. */
    fun side(kmh: Float): Int = when {
        kmh < lowKmh -> -1
        kmh > highKmh -> 1
        else -> 0
    }
}

/** Null while the road is unknown or the coach has gone quiet. */
fun speedBar(coach: CoachState, nowMs: Long): SpeedBar? {
    val road = coach.road ?: return null
    if (coachIsStale(coach, nowMs)) return null
    return SpeedBar(road.kmh, road.posted, coach.best?.lowKmh?.roundToInt(), coach.best?.highKmh?.roundToInt())
}

/**
 * Centres for labels of the given [widths] that want to sit at [wanted], most important first. Each
 * is pushed inside [left]..[right]; one that would then come within [gap] of a more important one
 * is dropped (null).
 */
fun placeLabels(wanted: List<Float>, widths: List<Float>, left: Float, right: Float, gap: Float): List<Float?> {
    val placed = mutableListOf<Float?>()
    for (i in wanted.indices) {
        val half = widths[i] / 2f
        if (widths[i] > right - left) {
            placed += null
            continue
        }
        val centre = wanted[i].coerceIn(left + half, right - half)
        val clear = placed.withIndex().all { (j, other) ->
            other == null || kotlin.math.abs(centre - other) >= half + widths[j] / 2f + gap
        }
        placed += centre.takeIf { clear }
    }
    return placed
}
