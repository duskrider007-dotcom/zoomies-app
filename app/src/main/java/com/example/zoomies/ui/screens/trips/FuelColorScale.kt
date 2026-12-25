package com.example.zoomies.ui.screens.trips

import androidx.compose.ui.graphics.Color
import com.example.zoomies.data.model.TripPoint

/**
 * The one fuel-economy colour scale used by the trip map, its legend, the point card and
 * the trip averages.
 *
 * Fixed bands tuned to the 2012 Mazda3 2.0 SkyActiv-G 6MT: "Good" brackets the highway
 * rating and the owner's measured ~4.7 L/100 commute, "Fair" sits around the city rating.
 * Fuel cut and closed-throttle coasting get their own blues so they don't read as
 * "efficient driving under power".
 *
 * [argb] is the route colour (works on light and dark basemaps); [textArgb] is a darker
 * shade that stays readable as text on the white cards.
 */
enum class FuelBand(
    val label: String,
    val rangeText: String,
    private val argb: Long,
    private val textArgb: Long = argb
) {
    NO_DATA("No data", "OBD lost", 0xFF9AA39E),
    IDLE("Stopped", "idle ∞", 0xFF7D8A96, 0xFF56615B),
    FUEL_CUT("Fuel cut", "0.0", 0xFF2F6FD6),
    COASTING("Coasting", "pedal off", 0xFF5CB4E0, 0xFF1F7EAD),
    EXCELLENT("Excellent", "≤ 3.5", 0xFF1E7D45),
    GOOD("Good", "3.5–5.0", 0xFF6DB33F, 0xFF3F8A1F),
    FAIR("Fair", "5.0–7.0", 0xFFE8B419, 0xFF9A6F00),
    HEAVY("Heavy", "7.0–10", 0xFFEF7A1A, 0xFFC0560A),
    VERY_HEAVY("Very heavy", "> 10", 0xFFD32F2F);

    val color: Color get() = Color(argb)
    val textColor: Color get() = Color(textArgb)

    /** "#RRGGBB" for the map page. */
    val hex: String get() = "#%06X".format(argb and 0xFFFFFF)

    companion object {
        // L/100 km upper limits for the powered bands.
        const val EXCELLENT_MAX = 3.5f
        const val GOOD_MAX = 5.0f   // ≈ highway rating; the owner's commute averages ~4.7
        const val FAIR_MAX = 7.0f   // ≈ city rating
        const val HEAVY_MAX = 10.0f

        /** Below this the car counts as stopped (∞ L/100 territory). */
        const val MOVING_MIN_KMH = 5f

        /** Closed throttle in gear: MAP drops to 15–25 kPa (idle sits around 35–40 kPa). */
        const val COAST_MAX_MAP_KPA = 30f

        /** Wideband reads ~2.0 during a fuel cut the DFCO flag missed. */
        const val COAST_LEAN_LAMBDA = 1.6f

        fun classify(p: TripPoint): FuelBand {
            val l100 = p.instantLPer100Km
            val mapKpa = p.intakeMapKpa
            val lambda = p.measuredLambda
            return when {
                p.obdStale -> NO_DATA
                p.isDfcoActive -> FUEL_CUT
                p.speedKmh < MOVING_MIN_KMH || l100.isInfinite() -> IDLE
                (mapKpa != null && mapKpa > 0f && mapKpa <= COAST_MAX_MAP_KPA) ||
                    (lambda != null && lambda >= COAST_LEAN_LAMBDA) -> COASTING
                l100.isNaN() || l100 <= 0f -> NO_DATA
                else -> forLPer100(l100)
            }
        }

        /** Band for an L/100 value alone (trip averages). Null for no data. */
        fun forAverage(lPer100: Float): FuelBand? = when {
            lPer100.isNaN() || lPer100 <= 0f -> null
            lPer100.isInfinite() -> VERY_HEAVY
            else -> forLPer100(lPer100)
        }

        private fun forLPer100(v: Float): FuelBand = when {
            v <= EXCELLENT_MAX -> EXCELLENT
            v <= GOOD_MAX -> GOOD
            v <= FAIR_MAX -> FAIR
            v <= HEAVY_MAX -> HEAVY
            else -> VERY_HEAVY
        }

        /**
         * Share (0..1) of driven distance spent in each band, from speed × time between
         * samples. Gaps longer than [maxGapMs] are not counted. Bands with no distance are absent.
         */
        fun distanceShare(points: List<TripPoint>, maxGapMs: Long = 5_000L): Map<FuelBand, Float> {
            val km = DoubleArray(entries.size)
            for (i in 1 until points.size) {
                val dt = points[i].timestamp - points[i - 1].timestamp
                if (dt <= 0 || dt > maxGapMs) continue
                val p = points[i]
                km[classify(p).ordinal] += p.speedKmh * dt / 3_600_000.0
            }
            val total = km.sum()
            if (total <= 0.0) return emptyMap()
            return entries.filter { km[it.ordinal] > 0.0 }
                .associateWith { (km[it.ordinal] / total).toFloat() }
        }
    }
}
