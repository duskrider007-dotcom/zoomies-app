package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.VehicleProfile

data class LuggingResult(
    val state: LuggingState,
    val suggestedDownshiftGear: Int? = null
)

/**
 * Time-aware lugging detector.
 *
 * A single OBD sample cannot prove lugging: PIDs are read one after another, so a
 * load value read during a hard pull can be paired with an RPM value read after the
 * clutch went in. This detector only flags lugging when:
 *
 * 1. a real gear is engaged and has been stable for [GEAR_STABLE_MS] (never while shifting),
 * 2. the engine is being fuelled (no DFCO),
 * 3. cylinder fill and RPM were sampled close together ([coherent]),
 * 4. the condition persists for profile.luggingHoldMs / aboutToLugHoldMs.
 *
 * Load is cylinder fill (see [EngineFill]), a 0-1 fraction of a full charge. With the clutch
 * in or the pedal released the manifold empties within a fraction of a second, so fill drops
 * on its own; no throttle floor is needed (throttle tops out near 23% on this engine).
 *
 * Knock retard at low RPM and high load is treated as direct evidence and shortens the hold. It
 * has its own limits ([KNOCK_LUG_FILL], [KNOCK_LUG_RPM]), so moving the "About to lug" setting
 * does not change what counts as evidence.
 * Exits use hysteresis so the state does not flicker at the threshold.
 */
class LuggingDetector {

    private var state = LuggingState.NONE
    private var aboutSince: Long? = null
    private var lugSince: Long? = null

    fun reset() {
        state = LuggingState.NONE
        aboutSince = null
        lugSince = null
    }

    fun update(
        timestampMs: Long,
        gear: GearDisplay,
        gearStableMs: Long,
        rpm: Float,
        fill: Float?,
        isDfco: Boolean,
        coherent: Boolean,
        knockRetard: Float?,
        profile: VehicleProfile
    ): LuggingResult {
        val gearNo = gear.gearNumber
        val eligible = gearNo != null && gearNo >= 2 &&
            gearStableMs >= GEAR_STABLE_MS &&
            fill != null && !isDfco && coherent

        if (!eligible) {
            reset()
            return LuggingResult(LuggingState.NONE)
        }
        val lugBandRpm = if (state == LuggingState.LUGGING) profile.luggingRpm + EXIT_RPM_MARGIN else profile.luggingRpm
        val lugBandFill = if (state == LuggingState.LUGGING) profile.luggingFill - EXIT_FILL_MARGIN else profile.luggingFill
        val aboutBandRpm = if (state != LuggingState.NONE) profile.aboutToLugRpm + EXIT_RPM_MARGIN else profile.aboutToLugRpm
        val aboutBandFill = if (state != LuggingState.NONE) profile.aboutToLugFill - EXIT_FILL_MARGIN else profile.aboutToLugFill

        val knockEvidence = knockRetard != null && knockRetard <= -KNOCK_LUG_DEG && fill >= KNOCK_LUG_FILL && rpm < KNOCK_LUG_RPM
        val lugCondition = (rpm < lugBandRpm && fill >= lugBandFill) || knockEvidence
        val aboutCondition = lugCondition || (rpm < aboutBandRpm && fill >= aboutBandFill)

        aboutSince = if (aboutCondition) (aboutSince ?: timestampMs) else null
        lugSince = if (lugCondition) (lugSince ?: timestampMs) else null

        val lugHold = if (knockEvidence) minOf(500L, profile.luggingHoldMs) else profile.luggingHoldMs
        state = when {
            lugSince != null && timestampMs - lugSince!! >= lugHold -> LuggingState.LUGGING
            aboutSince != null && timestampMs - aboutSince!! >= profile.aboutToLugHoldMs -> LuggingState.ABOUT_TO_LUG
            // Already flagged and still inside the (hysteresis) band: keep the flag.
            state == LuggingState.LUGGING && lugCondition -> LuggingState.LUGGING
            state != LuggingState.NONE && aboutCondition -> LuggingState.ABOUT_TO_LUG
            else -> LuggingState.NONE
        }

        val suggestion = if (state == LuggingState.NONE) null else suggestDownshift(gearNo, rpm, profile)
        return LuggingResult(state, suggestion)
    }

    /**
     * Highest lower gear that brings the engine to at least ~1800 RPM at this road speed. Never
     * 1st, which is for pulling away: null in 2nd, where the cure is less throttle.
     */
    private fun suggestDownshift(gear: Int, rpm: Float, profile: VehicleProfile): Int? {
        if (gear <= 2) return null
        val currentRatio = profile.gearRatios.getOrNull(gear - 1) ?: return gear - 1
        for (candidate in gear - 1 downTo 2) {
            val ratio = profile.gearRatios.getOrNull(candidate - 1) ?: continue
            if (rpm * ratio / currentRatio >= 1800f) return candidate
        }
        return 2
    }

    companion object {
        const val GEAR_STABLE_MS = 1000L
        const val EXIT_RPM_MARGIN = 150f
        const val EXIT_FILL_MARGIN = 0.05f

        /** Timing pulled back this much, at this fill, below this rpm, is lugging in itself. */
        const val KNOCK_LUG_DEG = 1.0f
        const val KNOCK_LUG_FILL = 0.80f
        const val KNOCK_LUG_RPM = 1600f
    }
}
