package com.example.zoomies.data.model

enum class FuelType(
    val displayName: String,
    val stoichiometricAfr: Float, // Air to fuel ratio (mass)
    val densityGramPerLiter: Float // Grams per liter
) {
    GASOLINE("Gasoline (no ethanol)", 14.7f, 740f),
    GASOLINE_E10("Gasoline E10 (up to 10% ethanol)", 14.1f, 745f),
    DIESEL("Diesel", 14.5f, 840f),
    ETHANOL_E85("E85 Ethanol", 9.76f, 785f),
    HYBRID_GASOLINE("Gasoline Hybrid", 14.7f, 740f)
}

enum class UnitSystem(val displayName: String) {
    IMPERIAL("Imperial (MPH, MPG, °F, psi)"),
    METRIC("Metric (km/h, L/100km, °C, kPa)")
}

data class VehicleProfile(
    val name: String = "2012 Mazda 3 GS-SKY (2.0L 6MT)",
    val fuelType: FuelType = FuelType.GASOLINE,
    val engineDisplacementLiters: Float = 2.0f,
    val volumetricEfficiencyPercent: Float = 88f,
    /** Extra fine-tune on top of the tire correction; 1.0 unless the speedometer itself is off. */
    val speedCorrectionFactor: Float = 1.0f,
    /** Multiplies computed fuel flow; tune so trip fuel matches pump fill-ups. */
    val fuelCalibrationFactor: Float = 1.0f,
    val fuelTankCapacityLiters: Float = 55f,
    val fuelCostPerLiter: Float = 1.55f, // Canadian CAD $/L
    val targetLPer100Km: Float = 5.8f,
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    val pollingIntervalMs: Long = 0L,
    val prioritizeFastPids: Boolean = true,
    /** Mazda Canada's figures for the 2012 GS-SKY 6-speed manual. See [MEASURED_RPM_SCALE]. */
    val gearRatios: List<Float> = listOf(3.363f, 1.947f, 1.300f, 0.971f, 0.795f, 0.645f),
    val finalDriveRatio: Float = 4.105f,
    val autoTripRecording: Boolean = true, // Auto-starts when the engine runs (RPM ≥ 300), finishes 5 min after engine off
    val luggingAudioAlertsEnabled: Boolean = true,
    /** Soft tick on the car screen when the coach says to change gear. */
    val coachShiftSoundsEnabled: Boolean = true,
    val luggingAudioVolume: Float = 0.8f,

    // --- Tires ---
    /** The size the ECU was programmed for; OBD speed is calculated from it. */
    val stockTire: TireSize = TireSize.MAZDA3_STOCK,
    /** Tire sets the user owns; [activeTireIndex] selects the fitted one. */
    val tireSets: List<TireSize> = listOf(TireSize(215, 60, 16)),
    val activeTireIndex: Int = 0,
    /** Measured rolling circumference (mm) of the fitted set; overrides the size-based value. */
    val tireRolloutOverrideMm: Float? = null,

    // --- Deceleration fuel cut-off ---
    /** SkyActiv-G resumes fuelling below roughly this RPM, so DFCO cannot be active under it. */
    val dfcoMinRpm: Float = 1000f,

    // --- Cylinder fill thresholds (fraction 0-1, see EngineFill) ---
    /**
     * Lugging: fill at or above this below [luggingRpm], sustained [luggingHoldMs].
     *
     * This engine is happy at 80-90% fill, so only a nearly full charge counts. On this car's
     * logs the timing is pulled back 1° or more 8-12% of the time at 90% fill under 1600 rpm
     * and about 3.5% by 1800-2000.
     */
    val luggingRpm: Float = 1500f,
    val luggingFill: Float = 0.90f,
    val aboutToLugRpm: Float = 1600f,
    val aboutToLugFill: Float = 0.90f,
    val luggingHoldMs: Long = 1500L,
    val aboutToLugHoldMs: Long = 2000L,
    /** "Heavy load" efficiency rating at or above this fill. */
    val heavyLoadFill: Float = 0.90f,

    // --- Knock leeway ---
    /** Retard at or below this many degrees is ignored entirely. */
    val knockIgnoreDeg: Float = 0.1f,
    /** A pull at or above this fill is a "hard pull" and gets the leeway below. */
    val knockHardPullFill: Float = 0.85f,
    /** Under a hard pull, retard up to this is always excused. */
    val knockHardPullMaxDeg: Float = 1.0f,
    /** Under a hard pull, larger retard is excused if it lasts less than this. */
    val knockHardPullMaxMs: Long = 3000L,
    /** At light load, retard above [knockIgnoreDeg] is flagged once it lasts this long. */
    val knockLightLoadHoldMs: Long = 1000L
) {
    val activeTire: TireSize get() = tireSets.getOrNull(activeTireIndex) ?: tireSets.firstOrNull() ?: stockTire

    val fittedTireCircumferenceMm: Double
        get() = tireRolloutOverrideMm?.toDouble()?.takeIf { it in 1000.0..3500.0 } ?: activeTire.circumferenceMm

    val fittedTireCircumferenceKm: Float get() = (fittedTireCircumferenceMm / 1_000_000.0).toFloat()

    /** OBD speed assumes the stock tire; a larger fitted tire covers more ground per turn. */
    val tireSpeedCorrection: Float get() = (fittedTireCircumferenceMm / stockTire.circumferenceMm).toFloat()

    /** Multiply raw OBD speed by this to get true road speed. */
    val totalSpeedCorrection: Float get() = tireSpeedCorrection * speedCorrectionFactor

    companion object {
        /**
         * Measured rpm ÷ the rpm that road speed, [gearRatios], [finalDriveRatio] and the printed
         * tire size predict. This car's logs show the same 3.3-3.5% in every gear from 2nd to 6th:
         * a loaded tire rolls a little shorter than its printed size. The fitted size cancels out,
         * because road speed is scaled by it too.
         */
        const val MEASURED_RPM_SCALE = 1.034f
    }
}
