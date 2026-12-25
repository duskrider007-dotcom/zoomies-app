package com.example.zoomies.data.fuel

import com.example.zoomies.data.model.TripPoint

/**
 * A fill-up inferred from the fuel-level gauge. It is only ever a suggestion: the UI must ask,
 * and the owner confirms grade/brand/price, before anything is written to the fuel log.
 */
data class FillUpSuggestion(
    /** Stable id used to remember a dismissal. */
    val id: String,
    val estimatedLitres: Double,
    val levelBeforePercent: Float,
    val levelAfterPercent: Float,
    /** End of the previous trip and start of the trip after the suspected fill. */
    val previousTripEndMs: Long,
    val thisTripStartMs: Long
) {
    /** A sensible default timestamp for the fill-up: the midpoint of the parked gap. */
    val suggestedTimestampMs: Long
        get() = if (thisTripStartMs > previousTripEndMs) (previousTripEndMs + thisTripStartMs) / 2 else thisTripStartMs
}

/**
 * Fuel-level based fill-up detection. Pure and unit-tested; no Android types.
 *
 * The level gauge is noisy while driving, so only readings taken at a standstill are used: a
 * median of the first ~20 s parked at the start of a trip, compared with the median of the last
 * ~30 s parked at the end of the previous trip. A rise of at least
 * [MIN_RISE_PERCENT_POINTS] of the [TANK_LITRES] tank is treated as a possible fill-up.
 */
object FillUpDetection {

    /** 2012 Mazda 3 SkyActiv-G tank. */
    const val TANK_LITRES = 55f

    /** ~4.4 L at 55 L: large enough to ignore gauge noise and small top-ups. */
    const val MIN_RISE_PERCENT_POINTS = 8f

    const val START_WINDOW_MS = 20_000L
    const val END_WINDOW_MS = 30_000L

    /** Median of fuel level on fresh, stationary rows inside the requested end window. */
    fun parkedLevel(points: List<TripPoint>, fromStart: Boolean, windowMs: Long): Float? {
        if (points.isEmpty()) return null
        val anchor = if (fromStart) points.first().timestamp else points.last().timestamp
        val values = points.asSequence()
            .filter { !it.obdStale && it.speedKmh < 1f }
            .filter { p ->
                val age = if (fromStart) p.timestamp - anchor else anchor - p.timestamp
                age in 0..windowMs
            }
            .mapNotNull { it.fuelLevelPercent }
            .sorted()
            .toList()
        if (values.isEmpty()) return null
        return values[(values.size - 1) / 2]
    }

    fun levelAtTripStart(points: List<TripPoint>): Float? = parkedLevel(points, fromStart = true, windowMs = START_WINDOW_MS)

    fun levelAtTripEnd(points: List<TripPoint>): Float? = parkedLevel(points, fromStart = false, windowMs = END_WINDOW_MS)

    /**
     * Android-independent detection step.
     *
     * @param previousEndLevel parked level at the end of the previous trip (null when unknown).
     * @param startLevel parked level at the start of this trip.
     * @return the suggestion when the rise crosses the threshold, otherwise null.
     */
    fun detect(
        previousEndLevel: Float?,
        previousTripEndMs: Long,
        startLevel: Float?,
        thisTripStartMs: Long,
        tankLitres: Float = TANK_LITRES,
        minRisePoints: Float = MIN_RISE_PERCENT_POINTS
    ): FillUpSuggestion? {
        if (previousEndLevel == null || startLevel == null) return null
        val rise = startLevel - previousEndLevel
        if (rise < minRisePoints) return null
        val litres = (rise / 100f * tankLitres).toDouble()
        if (litres <= 0.0) return null
        return FillUpSuggestion(
            id = "auto-$thisTripStartMs",
            estimatedLitres = litres,
            levelBeforePercent = previousEndLevel,
            levelAfterPercent = startLevel,
            previousTripEndMs = previousTripEndMs,
            thisTripStartMs = thisTripStartMs
        )
    }

    /** The fill-up form prefill for a confirmed suggestion (never saved without the user). */
    fun toFuelFillUp(suggestion: FillUpSuggestion): FuelFillUp = FuelFillUp(
        timestampMs = suggestion.suggestedTimestampMs,
        grade = FuelGrade.REGULAR_87,
        octane = 87,
        litres = suggestion.estimatedLitres,
        filledToFull = true,
        note = "Detected from fuel level"
    )
}
