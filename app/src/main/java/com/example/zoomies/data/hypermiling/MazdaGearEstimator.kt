package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.VehicleProfile
import kotlin.math.abs

enum class GearDisplay(val symbol: String, val gearNumber: Int?) {
    GEAR_1("1", 1),
    GEAR_2("2", 2),
    GEAR_3("3", 3),
    GEAR_4("4", 4),
    GEAR_5("5", 5),
    GEAR_6("6", 6),
    NEUTRAL("N", null),
    SHIFTING("—", null);

    companion object {
        fun forNumber(n: Int): GearDisplay = entries.firstOrNull { it.gearNumber == n } ?: SHIFTING
    }
}

enum class LuggingState {
    NONE,
    ABOUT_TO_LUG,
    LUGGING
}

data class GearEstimationResult(
    val gear: GearDisplay,
    val calculatedRatio: Float,
    val isNeutralCoasting: Boolean = false,
    // Lugging is decided by the time-aware LuggingDetector, not by a single sample.
    // These fields are kept for API compatibility and are always false/NONE here.
    val isLugging: Boolean = false,
    val isAboutToLug: Boolean = false,
    val luggingState: LuggingState = LuggingState.NONE,
    val suggestedDownshiftGear: Int? = null
)

class MazdaGearEstimator {

    /**
     * Estimates the engaged gear from vehicle speed and engine RPM by matching the
     * effective ratio against the profile's gear ratios (±8%), after taking out the constant
     * [VehicleProfile.MEASURED_RPM_SCALE]. Anything outside every
     * band is reported as SHIFTING (clutch disengaged or mid-shift).
     */
    fun estimateGear(
        speedKmh: Float,
        engineRpm: Float,
        engineLoad: Float,
        profile: VehicleProfile
    ): GearEstimationResult {
        // Vehicle stopped or creeping under 4 km/h
        if (speedKmh < 4.0f) {
            return if (engineRpm in 400f..1150f) {
                GearEstimationResult(gear = GearDisplay.NEUTRAL, calculatedRatio = 0f)
            } else {
                GearEstimationResult(gear = GearDisplay.SHIFTING, calculatedRatio = 0f)
            }
        }

        // Rolling with the engine at idle and light load: neutral / clutch in.
        if (speedKmh >= 5.0f && engineRpm in 400f..1000f && engineLoad <= 30f) {
            return GearEstimationResult(gear = GearDisplay.NEUTRAL, calculatedRatio = 0f, isNeutralCoasting = true)
        }

        // speedKmh is true road speed (tire-corrected), so use the fitted tire here.
        val wheelRpm = speedKmh / (profile.fittedTireCircumferenceKm * 60f)
        if (wheelRpm <= 0f || engineRpm <= 0f) {
            return GearEstimationResult(gear = GearDisplay.SHIFTING, calculatedRatio = 0f)
        }
        val calculatedRatio = engineRpm / (wheelRpm * profile.finalDriveRatio * VehicleProfile.MEASURED_RPM_SCALE)

        var bestGear: Int? = null
        var bestError = Float.MAX_VALUE
        profile.gearRatios.forEachIndexed { idx, ratio ->
            val err = abs(calculatedRatio - ratio) / ratio
            if (err < bestError) {
                bestError = err
                bestGear = idx + 1
            }
        }
        val gear = if (bestGear != null && bestError <= RATIO_TOLERANCE) GearDisplay.forNumber(bestGear!!) else GearDisplay.SHIFTING

        return GearEstimationResult(gear = gear, calculatedRatio = calculatedRatio)
    }

    companion object {
        const val RATIO_TOLERANCE = 0.08f
    }
}
