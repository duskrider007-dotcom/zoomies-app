package com.example.zoomies.data.hypermiling

enum class FillSource(val csvName: String) {
    ABSOLUTE_LOAD("ABS_LOAD"),
    MAP_BARO("MAP_BARO"),
    CALCULATED_LOAD("CALC_LOAD")
}

data class FillReading(val fraction: Float, val source: FillSource)

/**
 * How full the cylinders are, as a fraction of a full charge (≈1.0 at wide-open throttle).
 *
 * This is the load signal for lugging, knock leeway and the heavy-load rating. Throttle is
 * unsuitable on the SkyActiv-G: relative throttle tops out near 23% even with the manifold
 * at atmospheric pressure. Calculated load (PID 04) is scaled to the maximum airflow at the
 * *current* RPM, so it reads high at low RPM even when torque is modest.
 *
 * Sources, best first:
 * 1. MAP ÷ barometric pressure: 1.0 means the intake is fully open to the atmosphere,
 *    i.e. the engine is making close to the most it can at this RPM. Dividing by baro
 *    keeps it valid at altitude.
 * 2. Absolute load (PID 43): air per intake stroke relative to the engine's best charge.
 *    Logged 2026-09-26: on the SkyActiv-G it reads only 45-78% with the manifold at
 *    90-97 kPa below 2500 RPM (96% only near 4100 RPM, where volumetric efficiency peaks),
 *    so it understates a hard pull at normal driving RPM. Used only when MAP/baro is missing.
 * 3. Calculated load (PID 04) as a last resort.
 */
object EngineFill {

    fun compute(absoluteLoadPercent: Float?, mapKpa: Float?, baroKpa: Float?, calculatedLoadPercent: Float?): FillReading? {
        if (mapKpa != null && baroKpa != null && baroKpa in 50f..115f) {
            return FillReading((mapKpa / baroKpa).coerceIn(0f, 1.2f), FillSource.MAP_BARO)
        }
        if (absoluteLoadPercent != null && absoluteLoadPercent >= 0f) {
            return FillReading((absoluteLoadPercent / 100f).coerceIn(0f, 1.5f), FillSource.ABSOLUTE_LOAD)
        }
        if (calculatedLoadPercent != null) {
            return FillReading((calculatedLoadPercent / 100f).coerceIn(0f, 1f), FillSource.CALCULATED_LOAD)
        }
        return null
    }
}
