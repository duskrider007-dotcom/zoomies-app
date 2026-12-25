package com.example.zoomies.data.coach

import com.example.zoomies.data.roads.RoadLimit

/** The one thing the driver should do now. Exactly one is active at a time. */
enum class CoachCue {
    /** No fresh engine data. */
    NO_DATA,
    /** Standing still with the engine running. */
    STOPPED,
    /** Engine cold: no shift-early or pulse advice yet. */
    WARMING_UP,
    /** Change up to [CoachState.gear]. */
    SHIFT_UP,
    /** Change down to [CoachState.gear]. */
    SHIFT_DOWN,
    /** Lift a little: knock, or load past the knock limit. */
    EASE_OFF,
    /** Slow to [CoachState.targetSpeedKmh]. */
    SLOW_DOWN,
    /** Accelerate to [CoachState.targetSpeedKmh] in [CoachState.gear]. */
    PULSE,
    /** Stop accelerating and coast down to [CoachState.targetSpeedKmh]. */
    GLIDE,
    /** Already gliding; keep going to [CoachState.targetSpeedKmh]. */
    GLIDING,
    /** Rolling downhill in neutral: select [CoachState.gear]. */
    BACK_IN_GEAR,
    /** Foot off in gear, burning nothing. */
    FUEL_CUT,
    /**
     * Climbing in the right gear: [CoachState.gear] at [CoachState.targetSpeedKmh] suits this grade.
     * With [CoachReason.PAST_KNOCK_LIMIT] the load is too high, but no nearby gear or speed is better.
     */
    CLIMB,
    /** Steady inside the efficient zone in the right gear. */
    GOOD,
    /** Driving, nothing to say. */
    DRIVE
}

enum class CoachReason {
    /** A taller gear saves [CoachState.savingPercent]. */
    TALLER_GEAR,
    LUGGING,
    /** The ECU is pulling timing now ([CoachState.knockRetardDeg]). */
    KNOCK,
    /** Load is above [CoachState.fillLimit], where knock starts on this car. */
    PAST_KNOCK_LIMIT,
    /** Above the speed where cost per km steps up. */
    ABOVE_CEILING,
    /** The gear and speed are chosen for the climb being driven ([CoachState.gradePercent]). */
    CLIMB
}

data class CoachState(
    val cue: CoachCue = CoachCue.NO_DATA,
    val reason: CoachReason? = null,
    val gear: Int? = null,
    val targetSpeedKmh: Float? = null,
    val savingPercent: Int? = null,
    /** GLIDE/GLIDING only: true for neutral, false when the glide must stay in gear. */
    val glideInNeutral: Boolean = false,
    val knockRetardDeg: Float? = null,
    /** Efficient band for the road's pace; null when unknown or too slow to have one. */
    val zone: SpeedZone? = null,
    /** Cylinder fill now, 0-1, smoothed. */
    val fill: Float? = null,
    /** Highest fill at this rpm that keeps knock rare. */
    val fillLimit: Float? = null,
    /** PULSE only: the fill to hold. */
    val targetFill: Float? = null,
    /** Climb advice only: the grade it was worked out for. */
    val gradePercent: Float? = null,
    /** Set while the engine is in trouble. [cue] is then EASE_OFF, or SHIFT_DOWN to [gear]; for a stall the cure is the clutch. */
    val danger: CoachDanger? = null,
    /** The gear engaged now; null between gears and in neutral. */
    val currentGear: Int? = null,
    /** Middle of the speed bar: the road's limit, or the pace being kept where that is unknown. */
    val road: RoadLimit? = null,
    /** The best speeds for this gear on this road: 10 km/h wide, or less where the gear's range ends. */
    val best: SpeedZone? = null,
    val timestampMs: Long = 0L
)
