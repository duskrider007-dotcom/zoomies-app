package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.VehicleProfile

enum class BsfcStatus(val label: String, val isOptimal: Boolean) {
    OPTIMAL_SWEET_SPOT("Target BSFC Sweet Spot", true),
    LIGHT_CRUISE("Efficient Cruise", true),
    ACCELERATION_OPTIMAL("Efficient Acceleration", true),
    ABOUT_TO_LUG("⚠️ PRE-LUGGING WARNING", false),
    LUGGING_DANGER("⚠️ LUGGING ENGINE!", false),
    HEAVY_LOAD("High Load / Fuel Enrichment", false),
    OVER_REV("High RPM Inefficiency", false),
    COASTING_DFCO("DFCO Coasting (0 Fuel)", true),
    IDLE("Idling (Fuel Wasted)", false)
}

data class HypermilingMetrics(
    /** L/100 km; [Float.POSITIVE_INFINITY] when stationary with fuel flowing (see EconomyFormat). */
    val instantLPer100Km: Float = 0f,
    val fuelFlowLitersPerHour: Float = 0f,
    /** False when no fuel source (fuel rate PID, MAF or MAP) was available; flow is then 0 and must not be integrated. */
    val fuelFlowKnown: Boolean = false,
    val isDfcoActive: Boolean = false,
    val bsfcStatus: BsfcStatus = BsfcStatus.IDLE,
    val bsfcLoadScore: Int = 50, // 0 - 100
    // Mazda 3 6MT Gear Intelligence (calculated from real RPM + Speed PIDs)
    val estimatedGear: GearDisplay = GearDisplay.NEUTRAL,
    val gearRatio: Float = 0f,
    val isNeutralCoasting: Boolean = false,
    val isLugging: Boolean = false,
    val isAboutToLug: Boolean = false,
    val luggingState: LuggingState = LuggingState.NONE,
    val suggestedDownshiftGear: Int? = null,
    val suggestedGearAdvice: String = "",
    /** Cylinder fill 0-1 (null when no load source is available). */
    val fill: Float? = null,
    val fillSource: FillSource? = null,
    val knock: KnockStatus = KnockStatus()
)

/**
 * Derives fuel flow, DFCO, gear and lugging from one coherent set of PID values.
 *
 * Stateful: gear stability and lugging persistence are tracked across calls, so call it
 * once per polling cycle with the cycle's timestamp.
 */
class HypermilingCalculator {

    private val gearEstimator = MazdaGearEstimator()
    private val luggingDetector = LuggingDetector()
    private val knockMonitor = KnockMonitor()
    private var lastGear: GearDisplay? = null
    private var gearSinceMs = 0L
    /** Lowest pedal reading seen: the pedal's rest position (≈15% on this car, not 0). */
    private var pedalRest: Float? = null

    fun reset() {
        luggingDetector.reset()
        knockMonitor.reset()
        lastGear = null
        gearSinceMs = 0L
    }

    fun calculate(
        speedKmh: Float,
        engineRpm: Float,
        mafGPerSec: Float?,
        throttlePosition: Float,
        engineLoad: Float,
        coolantTempC: Float,
        mapKpa: Float?,
        intakeTempC: Float?,
        profile: VehicleProfile,
        commandedLambda: Float? = null,
        measuredLambda: Float? = null,
        fuelRateLph: Float? = null,
        fuelSystemStatus: Int? = null,
        knockRetard: Float? = null,
        absoluteLoadPercent: Float? = null,
        baroKpa: Float? = null,
        pedalPercent: Float? = null,
        /** True when load/MAP were sampled within a few hundred ms of RPM. */
        loadRpmCoherent: Boolean = true,
        timestampMs: Long = System.currentTimeMillis()
    ): HypermilingMetrics {
        // 1. Deceleration fuel cut-off. Closed throttle alone is not enough: with the clutch
        //    in, the throttle is closed but the engine is idling and burning fuel. Require
        //    evidence of the cut itself (lean lambda or open-loop fuel status).
        //
        //    The foot must be off the pedal. Relative throttle is not a usable "closed"
        //    signal here: in fuel cut it read 2.3-9.8% in the 2026-09-26 logs, so the old
        //    ≤2% test missed 85 of 98 fuel-cut samples. The pedal sits at a fixed rest value.
        if (pedalPercent != null) pedalRest = minOf(pedalRest ?: pedalPercent, pedalPercent)
        val footOff = if (pedalPercent != null && pedalRest != null) {
            pedalPercent <= pedalRest!! + PEDAL_REST_MARGIN
        } else {
            throttlePosition <= 2.0f
        }
        val lambdaSaysCut = (commandedLambda ?: 0f) >= 1.5f || (measuredLambda ?: 0f) >= 1.6f
        val fuelCutEvidence = when {
            commandedLambda != null || measuredLambda != null ->
                // The O2 sensor stays lean for a moment after fuelling resumes; high airflow
                // means the engine is being fuelled again whatever the sensor says.
                lambdaSaysCut && (mafGPerSec == null || mafGPerSec <= DFCO_MAX_MAF_GPS)
            fuelSystemStatus != null -> fuelSystemStatus == 4 && engineLoad < 25f
            else -> engineLoad < 20f
        }
        val isDfcoActive = footOff && speedKmh > 10f && engineRpm >= profile.dfcoMinRpm && fuelCutEvidence

        // 2. Fuel flow (L/h)
        val calib = profile.fuelCalibrationFactor
        val afr = profile.fuelType.stoichiometricAfr
        val density = profile.fuelType.densityGramPerLiter
        // Commanded lambda < 1 means enrichment (more fuel per gram of air).
        val lambdaForFuel = (commandedLambda ?: 1.0f).coerceIn(0.7f, 1.2f)
        var fuelFlowKnown = true
        val fuelFlowLitersPerHour = when {
            isDfcoActive -> 0.0f
            fuelRateLph != null -> fuelRateLph * calib
            mafGPerSec != null && mafGPerSec > 0.1f ->
                (mafGPerSec * 3600f / (afr * lambdaForFuel) / density) * calib
            mapKpa != null && mapKpa > 5f && engineRpm > 0f -> {
                val iatKelvin = (intakeTempC ?: 25f) + 273.15f
                val intakeVolumeLPerSec = profile.engineDisplacementLiters * (engineRpm / 2f) / 60f
                val veFraction = profile.volumetricEfficiencyPercent / 100f
                val airDensityGPerL = (mapKpa * 1000f) / (287.058f * iatKelvin)
                val mafEstimated = intakeVolumeLPerSec * veFraction * airDensityGPerL
                (mafEstimated * 3600f / (afr * lambdaForFuel) / density) * calib
            }
            else -> {
                fuelFlowKnown = false
                0.0f
            }
        }

        // 3. Instant L/100km. Burning fuel at a standstill is infinitely many litres per 100 km.
        val instantLPer100Km = when {
            isDfcoActive -> 0.0f
            !fuelFlowKnown || fuelFlowLitersPerHour <= 0f -> 0f
            speedKmh >= 1.0f -> (fuelFlowLitersPerHour / speedKmh) * 100f
            engineRpm > 400f -> Float.POSITIVE_INFINITY
            else -> 0f
        }

        // Cylinder fill: the load signal for lugging, knock leeway and heavy load.
        val fillReading = EngineFill.compute(absoluteLoadPercent, mapKpa, baroKpa, engineLoad)
        val fill = fillReading?.fraction
        val knock = knockMonitor.update(timestampMs, knockRetard, fill, profile)

        // 4. Gear and time-aware lugging detection
        val gearResult = gearEstimator.estimateGear(speedKmh, engineRpm, engineLoad, profile)
        if (gearResult.gear != lastGear) {
            lastGear = gearResult.gear
            gearSinceMs = timestampMs
        }
        val lugging = luggingDetector.update(
            timestampMs = timestampMs,
            gear = gearResult.gear,
            gearStableMs = timestampMs - gearSinceMs,
            rpm = engineRpm,
            fill = fill,
            isDfco = isDfcoActive,
            coherent = loadRpmCoherent,
            knockRetard = knockRetard,
            profile = profile
        )
        val isLugging = lugging.state == LuggingState.LUGGING
        val isAboutToLug = lugging.state == LuggingState.ABOUT_TO_LUG

        val adviceText = when {
            isLugging && lugging.suggestedDownshiftGear != null ->
                "⚠️ DOWNSHIFT TO ${lugging.suggestedDownshiftGear}${getOrdinalSuffix(lugging.suggestedDownshiftGear)}! LUGGING DETECTED"
            isLugging -> "⚠️ LUGGING DETECTED - EASE OFF THE THROTTLE"
            isAboutToLug && lugging.suggestedDownshiftGear != null ->
                "⚠️ ABOUT TO LUG - DOWNSHIFT TO ${lugging.suggestedDownshiftGear}${getOrdinalSuffix(lugging.suggestedDownshiftGear)}"
            gearResult.isNeutralCoasting -> "🟢 NEUTRAL COASTING • IDLE CRUISE"
            isDfcoActive -> "🟢 DFCO IN GEAR • ZERO FUEL USAGE"
            else -> ""
        }

        // 5. BSFC (Brake Specific Fuel Consumption) Sweet Spot Evaluation
        val (bsfcStatus, bsfcScore) = evaluateBsfc(
            speedKmh = speedKmh,
            rpm = engineRpm,
            load = engineLoad,
            fill = fill,
            heavyLoadFill = profile.heavyLoadFill,
            isDfco = isDfcoActive,
            isLugging = isLugging,
            isAboutToLug = isAboutToLug
        )

        return HypermilingMetrics(
            instantLPer100Km = instantLPer100Km,
            fuelFlowLitersPerHour = fuelFlowLitersPerHour,
            fuelFlowKnown = fuelFlowKnown,
            isDfcoActive = isDfcoActive,
            bsfcStatus = bsfcStatus,
            bsfcLoadScore = bsfcScore,
            estimatedGear = gearResult.gear,
            gearRatio = gearResult.calculatedRatio,
            isNeutralCoasting = gearResult.isNeutralCoasting,
            isLugging = isLugging,
            isAboutToLug = isAboutToLug,
            luggingState = lugging.state,
            suggestedDownshiftGear = lugging.suggestedDownshiftGear,
            suggestedGearAdvice = adviceText,
            fill = fill,
            fillSource = fillReading?.source,
            knock = knock
        )
    }

    private fun evaluateBsfc(
        speedKmh: Float,
        rpm: Float,
        load: Float,
        fill: Float?,
        heavyLoadFill: Float,
        isDfco: Boolean,
        isLugging: Boolean,
        isAboutToLug: Boolean
    ): Pair<BsfcStatus, Int> {
        if (isDfco) return Pair(BsfcStatus.COASTING_DFCO, 100)
        if (isLugging) return Pair(BsfcStatus.LUGGING_DANGER, 20)
        if (isAboutToLug) return Pair(BsfcStatus.ABOUT_TO_LUG, 40)
        if (speedKmh < 1.0f) return Pair(BsfcStatus.IDLE, 15)
        if (rpm > 3400f) return Pair(BsfcStatus.OVER_REV, 35)
        if (fill != null && fill >= heavyLoadFill) return Pair(BsfcStatus.HEAVY_LOAD, 40)
        // Optimal BSFC sweet spot for acceleration (Pulse & Glide) is 60-80% load at 1300-2500 RPM
        if (load in 58f..82f && rpm in 1300f..2500f) return Pair(BsfcStatus.OPTIMAL_SWEET_SPOT, 95)
        if (load in 20f..55f && speedKmh >= 40f) return Pair(BsfcStatus.LIGHT_CRUISE, 88)
        return Pair(BsfcStatus.ACCELERATION_OPTIMAL, 75)
    }

    companion object {
        const val PEDAL_REST_MARGIN = 2.0f
        const val DFCO_MAX_MAF_GPS = 8.0f
    }

    private fun getOrdinalSuffix(n: Int): String {
        return when (n) {
            1 -> "ST"
            2 -> "ND"
            3 -> "RD"
            else -> "TH"
        }
    }
}
