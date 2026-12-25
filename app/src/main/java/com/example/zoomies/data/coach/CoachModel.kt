package com.example.zoomies.data.coach

import com.example.zoomies.data.model.VehicleProfile
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What the coach knows about this car, fitted to its own trips by [CoachStats].
 *
 * Fuel flow (L/h), with v in km/h and the climb/acceleration term in percent of gravity:
 *
 *     flow = [perRpm]·rpm/1000 + [perSpeed]·v/100 + [perSpeedCubed]·(v/100)³
 *            + [perEffort]·(v/100)·(acceleration + grade)
 *
 * The first term is what the engine spends turning over, so it is exactly what a higher gear
 * saves. The next two are rolling and air resistance. Fitted on 7,800 nine-second windows from
 * the trips of 2026-09-25 to 2026-12-23 it explains 91% of the variance, and total fuel in trips
 * left out of the fit came out within 1.1%. The defaults below are that fit; they are used until
 * the phone has worked through its own trip files.
 */
data class CoachModel(
    val perRpm: Float = 0.811f,
    val perSpeed: Float = 0.938f,
    val perSpeedCubed: Float = 1.79f,
    val perEffort: Float = 0.975f,
    /** flow = rpm/1000 · ([flowAtZeroFill] + [flowPerFill]·fill) */
    val flowAtZeroFill: Float = -0.106f,
    val flowPerFill: Float = 3.299f,
    /** Warm idle, L/h: the cost of a neutral glide. */
    val idleLph: Float = 0.84f,
    /**
     * Measured rpm ÷ the rpm the profile's ratios predict: the same few percent in every gear.
     */
    val rpmScale: Float = VehicleProfile.MEASURED_RPM_SCALE,
    /** Highest cruising speed before steady-state cost per km steps up (about 8% above it). */
    val cruiseCeilingKmh: Float = 95f,
    /** Highest cylinder fill per 200 rpm band from [LIMIT_BASE_RPM] at which knock retard stays rare. */
    val fillLimits: List<Float> = DEFAULT_FILL_LIMITS,
    val tripCount: Int = 137,
    val distanceKm: Float = 3164f
) {

    fun rpmAt(speedKmh: Float, gear: Int, profile: VehicleProfile): Float {
        val ratio = profile.gearRatios.getOrNull(gear - 1) ?: return 0f
        return speedKmh * ratio * profile.finalDriveRatio * rpmScale /
            (profile.fittedTireCircumferenceKm * 60f)
    }

    /** Fuel flow in L/h at this speed and rpm; [effortPercent] is acceleration plus grade, % of g. */
    fun flowLph(speedKmh: Float, rpm: Float, effortPercent: Float = 0f): Float {
        val v = speedKmh / 100f
        return perRpm * rpm / 1000f + perSpeed * v + perSpeedCubed * v * v * v + perEffort * v * effortPercent
    }

    fun steadyLPer100(speedKmh: Float, gear: Int, profile: VehicleProfile): Float =
        flowLph(speedKmh, rpmAt(speedKmh, gear, profile)) / speedKmh * 100f

    /** Cylinder fill the engine needs for [flowLph] at [rpm]. */
    fun fillFor(flowLph: Float, rpm: Float): Float =
        if (rpm <= 0f) 1f else (flowLph / (rpm / 1000f) - flowAtZeroFill) / flowPerFill

    /** Fill needed to hold [speedKmh] in [gear] on this grade. */
    fun fillOnGrade(speedKmh: Float, gear: Int, gradePercent: Float, profile: VehicleProfile): Float {
        val rpm = rpmAt(speedKmh, gear, profile)
        return fillFor(flowLph(speedKmh, rpm, gradePercent), rpm)
    }

    fun flowAtFill(fill: Float, rpm: Float): Float = max(0f, rpm / 1000f * (flowAtZeroFill + flowPerFill * fill))

    /** Rolling plus air resistance, in % of g: how fast the car slows in neutral on the flat. */
    fun roadLoadPercent(speedKmh: Float): Float {
        val v = speedKmh / 100f
        return (perSpeed + perSpeedCubed * v * v) / perEffort
    }

    /**
     * Fill needed to hold the same power after changing gear. The part of fill that only turns
     * the engine over does not grow with the taller gear; the part that moves the car does.
     */
    fun fillAfterShift(fill: Float, rpm: Float, newRpm: Float): Float {
        if (rpm <= 0f || newRpm <= 0f) return fill
        val turningOver = (perRpm - flowAtZeroFill) / flowPerFill
        return turningOver + (fill - turningOver) * rpm / newRpm
    }

    /** Highest fill that keeps knock retard rare at this rpm. */
    fun fillLimit(rpm: Float): Float {
        if (fillLimits.isEmpty()) return DEFAULT_FILL_LIMITS.first()
        val band = ((rpm - LIMIT_BASE_RPM) / LIMIT_BAND_RPM).toInt().coerceIn(0, fillLimits.lastIndex)
        return fillLimits[band]
    }

    /** Lowest rpm the coach will send the engine to at this fill; heavier load needs more revs. */
    fun rpmFloor(fill: Float): Float = when {
        fill <= 0.55f -> 1350f
        fill <= 0.80f -> 1350f + (fill - 0.55f) / 0.25f * 150f
        else -> 1500f + min(1f, (fill - 0.80f) / 0.10f) * 100f
    }

    /** Tallest gear that holds [speedKmh] on the flat without going under [rpmFloor]. */
    fun bestCruiseGear(speedKmh: Float, profile: VehicleProfile): Int {
        for (gear in profile.gearRatios.size downTo 2) {
            val rpm = rpmAt(speedKmh, gear, profile)
            val fill = fillFor(flowLph(speedKmh, rpm), rpm)
            if (rpm >= rpmFloor(fill) && fill <= fillLimit(rpm)) return gear
        }
        return 1
    }

    /**
     * The efficient band around the road's pace. Cost per km climbs steadily with speed, except
     * that it drops each time a taller gear becomes usable, so the natural sweet spots start
     * where 4th, 5th and 6th come in. From the start of 6th the band runs to [cruiseCeilingKmh]
     * in two steps so it always describes the road being driven.
     */
    fun efficientZone(paceKmh: Float, profile: VehicleProfile): SpeedZone? {
        val top = profile.gearRatios.size
        if (top < 5) return null
        val inTop = lowestSpeedFor(top, profile)
        val inFifth = lowestSpeedFor(top - 1, profile)
        val inFourth = lowestSpeedFor(top - 2, profile)
        val split = inTop + 12f
        return when {
            paceKmh < inFourth - 5f -> null
            paceKmh < inFifth - 1f -> SpeedZone(inFourth, inFifth)
            paceKmh < inTop - 1f -> SpeedZone(inFifth, inTop)
            paceKmh < split -> SpeedZone(inTop, split)
            else -> SpeedZone(split, max(cruiseCeilingKmh, split + 5f))
        }
    }

    /**
     * The best speeds to hold on a road with this limit, in this gear and on this grade.
     *
     * Slower is always cheaper, so the road decides: the 10 km/h under its limit, which keeps up
     * with traffic. Above [cruiseCeilingKmh] the range sits up to 5 km/h lower, where cost per km
     * drops. Inside that, only the speeds at which the gear neither labours nor passes the knock
     * limit count. A gear that does not suit the road at all gets the range of the tallest one
     * that does, because that is where the driver is heading.
     */
    fun bestSpeeds(gear: Int?, limitKmh: Int, gradePercent: Float, profile: VehicleProfile): SpeedZone {
        val high = if (limitKmh <= cruiseCeilingKmh) limitKmh else max(cruiseCeilingKmh.roundToInt(), limitKmh - 5)
        val low = max(high - 10, 5)
        val taller = (profile.gearRatios.size downTo 2).toList()
        for (candidate in listOfNotNull(gear) + taller) {
            val suits = (low..high).filter { suitsGrade(it.toFloat(), candidate, gradePercent, profile) }
            if (suits.size > MIN_BEST_WIDTH_KMH) return SpeedZone(suits.first().toFloat(), suits.last().toFloat())
        }
        return SpeedZone(low.toFloat(), high.toFloat())
    }

    /** Neither labouring, nor past the knock limit, nor faster than the trips have data for. */
    private fun suitsGrade(speedKmh: Float, gear: Int, gradePercent: Float, profile: VehicleProfile): Boolean {
        val rpm = rpmAt(speedKmh, gear, profile)
        val fill = fillFor(flowLph(speedKmh, rpm, gradePercent), rpm)
        return rpm >= rpmFloor(fill) && fill <= fillLimit(rpm) && rpm <= MAX_CLIMB_RPM
    }

    /** Lowest whole km/h at which [gear] is the best cruising gear. */
    fun lowestSpeedFor(gear: Int, profile: VehicleProfile): Float {
        for (v in 15..110) if (bestCruiseGear(v.toFloat(), profile) >= gear) return v.toFloat()
        return 110f
    }

    /**
     * What holding [speedKmh] in [gear] up a grade costs: L/100 km, weighted for knock. Past
     * [fillLimit] this car's climbs burned about 5.5% more than the formula says, and on top of
     * that each point of load beyond it counts as another percent, to lean away from knock.
     * Null when the engine would labour, could not hold the speed, or would turn faster than the
     * trips have data for.
     */
    fun climbCost(speedKmh: Float, gear: Int, gradePercent: Float, profile: VehicleProfile): Float? {
        val rpm = rpmAt(speedKmh, gear, profile)
        val flow = flowLph(speedKmh, rpm, gradePercent)
        val fill = fillFor(flow, rpm)
        if (rpm > MAX_CLIMB_RPM || rpm < rpmFloor(fill) || fill > MAX_HOLD_FILL) return null
        val over = max(0f, fill - fillLimit(rpm))
        return flow / speedKmh * 100f * (1f + OVER_LIMIT_LOSS * min(1f, over / 0.03f)) * (1f + over)
    }

    /**
     * The gear and speed that climb this grade most cheaply without knock, at or a little under
     * [paceKmh]. Slowing always saves something, on the flat too, so each km/h given up has to earn
     * [SLOWING_PRICE]: speed only drops when that brings in a taller gear or takes the load off the
     * knock limit. Pass [onlyGear] to ask about one gear. Null when no gear can hold the climb.
     */
    fun climbPlan(paceKmh: Float, gradePercent: Float, profile: VehicleProfile, onlyGear: Int? = null): ClimbPlan? {
        val pace = paceKmh.roundToInt()
        val gears = if (onlyGear != null) listOf(onlyGear) else (profile.gearRatios.size downTo 2).toList()
        for (most in listOf(MAX_CLIMB_DROP_KMH, 2 * MAX_CLIMB_DROP_KMH)) {
            var best: ClimbPlan? = null
            var bestCost = Float.MAX_VALUE
            for (gear in gears) for (drop in 0..most) {
                val speed = (pace - drop).toFloat()
                if (speed < MIN_CLIMB_KMH) break
                val cost = (climbCost(speed, gear, gradePercent, profile) ?: continue) * (1f + SLOWING_PRICE * drop)
                if (cost < bestCost) {
                    bestCost = cost
                    best = ClimbPlan(gear, speed, gradePercent, SpeedZone(speed, speed))
                }
            }
            if (best != null) return best.copy(zone = climbZone(best, profile))
        }
        return null
    }

    /** The speeds around the plan's own at which its gear carries this grade within the knock limit. */
    private fun climbZone(plan: ClimbPlan, profile: VehicleProfile): SpeedZone {
        fun suits(speed: Float) = suitsGrade(speed, plan.gear, plan.gradePercent, profile)
        var low = plan.speedKmh
        var high = plan.speedKmh
        while (low > MIN_CLIMB_KMH && suits(low - 1f)) low -= 1f
        while (high < cruiseCeilingKmh && suits(high + 1f)) high += 1f
        return SpeedZone(low, high)
    }

    /**
     * The best pulse-and-glide cycle whose top is [topKmh], or null when none beats holding a
     * steady speed by [MIN_PULSE_SAVING]. The pulse runs just under the knock limit in the tallest
     * gear that is not lugging at the bottom; the glide is in neutral at idle.
     */
    fun pulsePlan(topKmh: Float, profile: VehicleProfile): PulsePlan? {
        if (topKmh < MIN_PULSE_TOP_KMH) return null
        var best: PulsePlan? = null
        for (drop in PULSE_DROPS_KMH) {
            val bottom = topKmh - drop
            for (gear in profile.gearRatios.size downTo MIN_PULSE_GEAR) {
                val bottomRpm = rpmAt(bottom, gear, profile)
                val fill = min(PULSE_FILL, fillLimit(rpmAt(topKmh, gear, profile)) - 0.05f)
                if (bottomRpm < rpmFloor(fill)) continue
                val plan = simulatePulse(topKmh, bottom, gear, fill, profile)
                if (plan != null && plan.savingPercent >= MIN_PULSE_SAVING &&
                    plan.savingPercent > (best?.savingPercent ?: 0f)
                ) best = plan
                break // Shorter gears only turn the engine faster for the same work.
            }
        }
        return best
    }

    private fun simulatePulse(top: Float, bottom: Float, gear: Int, fill: Float, profile: VehicleProfile): PulsePlan? {
        val dt = 0.25f
        val hours = dt / 3600f
        var v = bottom
        var fuel = 0f
        var km = 0f
        var seconds = 0f
        // Matching revs to end the glide: the engine turns at road speed before it moves the car.
        fuel += perRpm * rpmAt(bottom, gear, profile) / 1000f * REV_MATCH_SECONDS / 3600f
        while (v < top) {
            val rpm = rpmAt(v, gear, profile)
            val flow = flowAtFill(fill, rpm)
            val accelPercent = (flow - flowLph(v, rpm)) / (perEffort * v / 100f)
            if (accelPercent < 0.8f || seconds > 60f) return null // Too weak to be worth calling a pulse.
            fuel += flow * hours
            km += v * hours
            v += accelPercent / 100f * GRAVITY_KMH_PER_S * dt
            seconds += dt
        }
        while (v > bottom) {
            fuel += idleLph * hours
            km += v * hours
            v -= roadLoadPercent(v) / 100f * GRAVITY_KMH_PER_S * dt
            seconds += dt
        }
        if (km <= 0f) return null
        val average = km / (seconds / 3600f)
        val steady = steadyLPer100(average, bestCruiseGear(average, profile), profile)
        val saving = (1f - fuel / km * 100f / steady) * 100f
        return PulsePlan(topKmh = top, bottomKmh = ceil(bottom), gear = gear, fill = fill, savingPercent = saving)
    }

    companion object {
        const val LIMIT_BASE_RPM = 1000f
        const val LIMIT_BAND_RPM = 200f
        /** 1000-1999 rpm: 85%. 2000: 80%. 2200 and up: 70%. */
        val DEFAULT_FILL_LIMITS = listOf(0.85f, 0.85f, 0.85f, 0.85f, 0.85f, 0.80f, 0.70f, 0.70f, 0.70f, 0.70f)
        const val PULSE_FILL = 0.80f
        /**
         * Percent on paper before a cycle is offered. Real stretches do worse than the formula: on
         * this car's logs hard pulls and wide swings cost about 4% more than holding steady, and
         * only gentle, narrow cycles came out ahead. The margin leaves room for that.
         */
        const val MIN_PULSE_SAVING = 5f
        const val MIN_PULSE_TOP_KMH = 52f
        const val MIN_PULSE_GEAR = 4
        private const val REV_MATCH_SECONDS = 1.2f
        /** Under 8 km/h the shifting never stops; over 10 is more than traffic will take. */
        val PULSE_DROPS_KMH = listOf(8f, 10f)
        const val GRAVITY_KMH_PER_S = 9.80665f * 3.6f

        /** Extra fuel past the knock limit: 639 of the 9-second windows, +5% to +8% over the formula. */
        private const val OVER_LIMIT_LOSS = 0.055f
        /** About what each km/h saves on the flat, so the flat's best speed is the pace itself. */
        private const val SLOWING_PRICE = 0.009f
        /** Fuller than this the car was at full throttle and losing speed. */
        private const val MAX_HOLD_FILL = 0.93f
        /** The trips hold almost nothing above this, so the coach has no opinion there. */
        const val MAX_CLIMB_RPM = 2_800f
        const val MIN_CLIMB_KMH = 30f
        /** A narrower range than this is not worth aiming for. */
        private const val MIN_BEST_WIDTH_KMH = 3
        private const val MAX_CLIMB_DROP_KMH = 10
    }
}

data class SpeedZone(val lowKmh: Float, val highKmh: Float) {
    operator fun contains(speedKmh: Float): Boolean = speedKmh in lowKmh..highKmh
}

/** Best gear and speed for a climb. */
data class ClimbPlan(
    val gear: Int,
    val speedKmh: Float,
    val gradePercent: Float,
    /** Speeds at which [gear] carries this grade within the knock limit. */
    val zone: SpeedZone
)

data class PulsePlan(
    val topKmh: Float,
    val bottomKmh: Float,
    val gear: Int,
    /** Cylinder fill to hold during the pulse. */
    val fill: Float,
    val savingPercent: Float
)
