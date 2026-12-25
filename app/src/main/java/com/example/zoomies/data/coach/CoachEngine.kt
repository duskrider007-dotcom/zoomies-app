package com.example.zoomies.data.coach

import com.example.zoomies.data.hypermiling.HypermilingMetrics
import com.example.zoomies.data.hypermiling.LuggingState
import com.example.zoomies.data.model.VehicleProfile
import com.example.zoomies.data.motion.MotionFrame
import com.example.zoomies.data.motion.RoadPitch
import com.example.zoomies.data.roads.RoadLimit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One polling cycle, already tire-corrected and gear-resolved. Null means "not read". */
data class CoachSample(
    val timestampMs: Long,
    val speedKmh: Float?,
    val rpm: Float?,
    /** Engaged gear, or null in neutral and while shifting. */
    val gear: Int?,
    /** Rolling with the engine at idle: neutral or clutch in. */
    val neutral: Boolean = false,
    val fuelCut: Boolean = false,
    val fill: Float? = null,
    val flowLph: Float? = null,
    val coolantC: Float? = null,
    /** Positive degrees of timing pulled for knock. */
    val knockRetardDeg: Float = 0f,
    val knockFlagged: Boolean = false,
    val lugging: LuggingState = LuggingState.NONE,
    /** Gear the lugging detector wants. */
    val downshiftGear: Int? = null,
    val gpsSlopePercent: Float? = null,
    /** The phone's motion sensors since the previous sample. */
    val motion: MotionFrame? = null,
    /** From the map; null where it knows no road. */
    val roadLimit: RoadLimit? = null
) {
    companion object {
        /** The one mapping from the app's per-cycle metrics, shared by live driving and trip replay. */
        fun from(
            timestampMs: Long,
            speedKmh: Float?,
            rpm: Float?,
            coolantC: Float?,
            gpsSlopePercent: Float?,
            metrics: HypermilingMetrics,
            motion: MotionFrame? = null,
            roadLimit: RoadLimit? = null
        ) = CoachSample(
            timestampMs = timestampMs,
            speedKmh = speedKmh,
            rpm = rpm,
            gear = metrics.estimatedGear.gearNumber,
            neutral = metrics.isNeutralCoasting,
            fuelCut = metrics.isDfcoActive,
            fill = metrics.fill,
            flowLph = metrics.fuelFlowLitersPerHour.takeIf { metrics.fuelFlowKnown },
            coolantC = coolantC,
            knockRetardDeg = metrics.knock.retardDeg,
            knockFlagged = metrics.knock.flagged,
            lugging = metrics.luggingState,
            downshiftGear = metrics.suggestedDownshiftGear,
            gpsSlopePercent = gpsSlopePercent,
            motion = motion,
            roadLimit = roadLimit
        )
    }
}

/**
 * Turns live samples into one cue at a time.
 *
 * Order of importance: danger, knock, lugging, load past the knock limit, back in gear on a downhill,
 * shift up, slow down, pulse and glide, then a quiet "good" or "drive". Warnings show at once;
 * everything else must hold for a moment first, so the screen does not flicker.
 *
 * Two rules keep the advice livable. The coach never names a speed above one the driver has
 * just been holding, because it does not know the traffic. And if a glide is
 * offered and not taken, it stops offering for a few minutes.
 *
 * Not thread-safe: call [update] from the polling cycle only.
 */
class CoachEngine {

    private class Timed(val atMs: Long, val value: Float)

    private val speeds = ArrayDeque<Timed>()
    private var lastSampleMs = 0L
    private var fill: Float? = null
    private var limit: Float? = null
    private var grade: Float? = null

    private var gear: Int? = null
    private var gearSinceMs = 0L

    private var state = CoachState()
    private var stateSinceMs = 0L
    private var pending: CoachState? = null
    private var pendingSinceMs = 0L

    private var knockSinceMs = 0L
    private var pastLimitSinceMs = 0L
    private var downhillNeutralSinceMs = 0L
    private var aboveCeilingSinceMs = 0L

    // Pulse and glide
    private var plan: PulsePlan? = null
    private var planKey: Any? = null
    private var cachedPlan: PulsePlan? = null
    private var top: Float? = null
    private var pulsing = false
    private var aboveTopSinceMs = 0L
    private var offerSinceMs = 0L
    private var pausedUntilMs = 0L
    private var glidingSinceMs = 0L

    // Climbing
    private var climb: ClimbPlan? = null
    private var climbPace = 0f
    private var climbSinceMs = 0L
    private var climbLostSinceMs = 0L
    private var climbStartMs = 0L

    // Danger
    private var danger: CoachState? = null
    private var dangerUntilMs = 0L
    private var hardKnockSinceMs = 0L
    private var hardLugSinceMs = 0L

    // The road, for the speed bar
    private var road: RoadLimit? = null
    private var best: SpeedZone? = null
    private var bestKey: Any? = null
    /** The engaged gear, kept through a gear change so the screen does not blink. */
    private var gearShown: Int? = null

    private val roadPitch = RoadPitch()
    /** Road slope from the phone's motion sensors, or null while it has not proved itself. */
    val motionSlopePercent: Float? get() = roadPitch.slopePercent

    private var zone: SpeedZone? = null
    private var zoneKey: Any? = null
    private var zonePace = 0f

    fun reset() {
        speeds.clear()
        lastSampleMs = 0L
        fill = null
        limit = null
        grade = null
        gear = null
        gearSinceMs = 0L
        state = CoachState()
        stateSinceMs = 0L
        pending = null
        knockSinceMs = 0L
        pastLimitSinceMs = 0L
        downhillNeutralSinceMs = 0L
        aboveCeilingSinceMs = 0L
        dropPulse()
        pausedUntilMs = 0L
        glidingSinceMs = 0L
        dropClimb()
        zone = null
        zoneKey = null
        danger = null
        hardKnockSinceMs = 0L
        hardLugSinceMs = 0L
        road = null
        best = null
        bestKey = null
        gearShown = null
    }

    fun update(sample: CoachSample, profile: VehicleProfile, model: CoachModel): CoachState {
        val now = sample.timestampMs
        // A gap (adapter dropped, app frozen) or a clock step: history no longer describes now.
        if (lastSampleMs != 0L && (now < lastSampleMs || now - lastSampleMs > MAX_GAP_MS)) reset()
        val dtMs = if (lastSampleMs == 0L) 0L else now - lastSampleMs
        lastSampleMs = now

        val speed = sample.speedKmh
        val rpm = sample.rpm
        if (speed == null || rpm == null || rpm < 300f) {
            reset()
            lastSampleMs = now
            roadPitch.update(now, sample.motion, speed, null)
            return show(CoachState(CoachCue.NO_DATA), now, urgent = true)
        }

        roadPitch.update(now, sample.motion, speed, referenceSlope(sample.gpsSlopePercent))
        speeds.addLast(Timed(now, speed))
        while (speeds.first().atMs < now - HISTORY_MS) speeds.removeFirst()
        smoothFill(sample, dtMs)
        limit = model.fillLimit(rpm)
        if (sample.gear != gear) {
            gear = sample.gear
            gearSinceMs = now
        }
        if (gear != null || now - gearSinceMs > SHIFT_HOLD_MS) gearShown = gear
        updateRoad(sample.roadLimit, speed, now)
        updateBest(profile, model)

        if (speed < STOPPED_KMH) {
            dropPulse()
            dropClimb()
            grade = null
            return show(CoachState(CoachCue.STOPPED), now, urgent = true)
        }

        val accel = accelerationKmhPerS(now)
        if (accel != null) updateGrade(sample, speed, rpm, accel, dtMs, model)
        updateZone(speed, now, profile, model)
        val drive = Drive(sample, speed, rpm, accel ?: 0f, profile, model)

        updateClimb(drive)

        danger(drive)?.let { return show(it, now, urgent = true) }
        warning(drive)?.let { return show(it, now, urgent = true) }

        // Clutch in, between gears: keep what was showing, except a shift the driver is making.
        if (sample.gear == null && !sample.neutral && !sample.fuelCut) {
            val shifting = state.cue == CoachCue.SHIFT_UP || state.cue == CoachCue.SHIFT_DOWN
            return if (shifting || now - gearSinceMs > SHIFT_HOLD_MS) {
                show(CoachState(CoachCue.DRIVE), now, urgent = true)
            } else {
                decorate(state, now)
            }
        }

        val advice = backInGear(drive)
            ?: climbing(drive)
            ?: shiftUp(drive)
            ?: slowDown(drive)
            ?: pulseAndGlide(drive)
            ?: quiet(drive)
        // First to third are over in two or three seconds; waiting to be sure would be too late.
        val quickShift = advice.cue == CoachCue.SHIFT_UP && (sample.gear ?: 0) <= 3
        return show(advice, now, urgent = quickShift)
    }

    private inner class Drive(
        val sample: CoachSample,
        val speed: Float,
        val rpm: Float,
        /** km/h per second. */
        val accel: Float,
        val profile: VehicleProfile,
        val model: CoachModel
    ) {
        val now get() = sample.timestampMs
        val fuelled get() = sample.gear != null && !sample.neutral && !sample.fuelCut
        val warm get() = (sample.coolantC ?: 0f) >= WARM_C

        /** GPS, the engine's own effort or the phone's tilt says the road drops. Unknown counts as downhill. */
        val downhill: Boolean
            get() {
                val slopes = listOfNotNull(sample.gpsSlopePercent, grade, motionSlopePercent)
                return slopes.isEmpty() || slopes.any { it <= -DOWNHILL_PERCENT }
            }
        val climbing get() = (motionSlopePercent ?: grade ?: 0f) >= CLIMB_PERCENT
    }

    // --- Signals -----------------------------------------------------------

    private fun smoothFill(sample: CoachSample, dtMs: Long) {
        val raw = sample.fill ?: run { fill = null; return }
        val previous = fill
        fill = if (previous == null) raw else previous + (raw - previous) * weight(dtMs, FILL_TAU_MS)
    }

    private fun weight(dtMs: Long, tauMs: Float): Float = 1f - exp(-dtMs / tauMs)

    /** Least-squares slope of recent speed; OBD speed moves in 1 km/h steps, so two points lie. Null until known. */
    private fun accelerationKmhPerS(now: Long): Float? {
        val recent = speeds.filter { it.atMs >= now - ACCEL_WINDOW_MS }
        if (recent.size < 3) return null
        val meanT = recent.map { (it.atMs - now) / 1000f }.average().toFloat()
        val meanV = recent.map { it.value }.average().toFloat()
        var top = 0f
        var bottom = 0f
        for (s in recent) {
            val t = (s.atMs - now) / 1000f - meanT
            top += t * (s.value - meanV)
            bottom += t * t
        }
        return if (bottom < 0.1f) null else top / bottom
    }

    /**
     * Road grade from what the engine is doing: fuel burned beyond what this speed and
     * acceleration need must be climbing. Tracks GPS slope at r = 0.92 on this car's logs and
     * needs no satellites. Wind reads as grade, which is right for fuel advice.
     */
    private fun updateGrade(sample: CoachSample, speed: Float, rpm: Float, accel: Float, dtMs: Long, model: CoachModel) {
        if (speed < 25f || sample.fuelCut) return
        val accelPercent = accel / CoachModel.GRAVITY_KMH_PER_S * 100f
        val raw = when {
            sample.neutral -> -accelPercent - model.roadLoadPercent(speed)
            sample.gear != null && sample.flowLph != null ->
                (sample.flowLph - model.flowLph(speed, rpm)) / (model.perEffort * speed / 100f) - accelPercent
            else -> return
        }.coerceIn(-12f, 12f)
        val previous = grade
        grade = if (previous == null) raw else previous + (raw - previous) * weight(dtMs, GRADE_TAU_MS)
    }

    private fun updateZone(speed: Float, now: Long, profile: VehicleProfile, model: CoachModel) {
        val pace = top ?: speeds.filter { it.atMs >= now - PACE_WINDOW_MS }.map { it.value }.sorted()
            .let { if (it.isEmpty()) speed else it[it.size / 2] }
        val key = Triple(profile.gearRatios, profile.fittedTireCircumferenceKm, model)
        if (key != zoneKey || abs(pace - zonePace) >= 2f) {
            zoneKey = key
            zonePace = pace
            zone = model.efficientZone(pace, profile)
        }
    }

    /**
     * A posted limit counts as it is. Without one, the map's guess or the last road's limit stands
     * until the driver keeps a pace that does not fit it; then the pace itself is the middle.
     */
    private fun updateRoad(limit: RoadLimit?, speed: Float, now: Long) {
        if (limit != null && limit.posted) {
            road = limit
            return
        }
        val recent = speeds.filter { it.atMs >= now - PACE_WINDOW_MS }.map { it.value }.sorted()
        val pace = if (recent.isEmpty()) speed else recent[recent.size / 2]
        val base = limit?.kmh ?: road?.kmh
        val held = road?.takeIf { !it.posted && abs(pace - it.kmh) <= PACE_FITS_KMH }?.kmh
        val kmh = when {
            base != null && (pace < 20f || abs(pace - base) <= PACE_FITS_KMH) -> base
            held != null -> held
            else -> ((pace / 10f).roundToInt() * 10).coerceIn(30, 120)
        }
        road = RoadLimit(kmh, posted = false)
    }

    private fun updateBest(profile: VehicleProfile, model: CoachModel) {
        val limit = road?.kmh ?: return
        val hill = climb?.gradePercent ?: 0f
        val key = listOf(limit, gearShown, hill, profile.gearRatios, profile.fittedTireCircumferenceKm, model)
        if (key != bestKey) {
            bestKey = key
            best = model.bestSpeeds(gearShown, limit, hill, profile)
        }
    }

    // --- Danger ------------------------------------------------------------

    /**
     * The red signal: heavy knock, full load at revs that shake the engine, or revs under idle with
     * the car moving. It stays up for [DANGER_SHOWN_MS] so that a short one can still be read.
     */
    private fun danger(d: Drive): CoachState? {
        val s = d.sample
        val now = d.now
        val load = s.fill ?: 0f
        hardKnockSinceMs = if (d.fuelled && s.knockRetardDeg >= HARD_KNOCK_DEG) since(hardKnockSinceMs, now) else 0L
        val labouring = d.fuelled && s.gear!! >= 2 &&
            (d.rpm < HARD_LUG_RPM && load >= HARD_LUG_FILL || d.rpm < NEAR_IDLE_RPM && load >= NEAR_IDLE_FILL)
        hardLugSinceMs = if (labouring) since(hardLugSinceMs, now) else 0L

        val found = when {
            d.rpm < STALL_RPM -> CoachState(CoachCue.EASE_OFF, danger = CoachDanger.STALL)
            d.fuelled && s.knockRetardDeg >= WORST_KNOCK_DEG || held(hardKnockSinceMs, now, HARD_KNOCK_HOLD_MS) ->
                CoachState(CoachCue.EASE_OFF, CoachReason.KNOCK, knockRetardDeg = s.knockRetardDeg, danger = CoachDanger.KNOCK)
            held(hardLugSinceMs, now, HARD_LUG_HOLD_MS) -> {
                val lower = lowerGear(d)
                CoachState(
                    if (lower != null) CoachCue.SHIFT_DOWN else CoachCue.EASE_OFF, CoachReason.LUGGING,
                    gear = lower, danger = CoachDanger.LUGGING
                )
            }
            else -> null
        }
        if (found != null) {
            danger = found
            dangerUntilMs = now + DANGER_SHOWN_MS
        } else if (now >= dangerUntilMs) {
            danger = null
        }
        return danger
    }

    /** The tallest lower gear that gets the engine out of the lugging range. Never 1st on the move. */
    private fun lowerGear(d: Drive): Int? {
        val current = d.sample.gear ?: return null
        if (current <= 2) return null
        return (current - 1 downTo 2).firstOrNull { rpmInGear(d, current, it) >= d.profile.aboutToLugRpm } ?: 2
    }

    // --- Warnings ----------------------------------------------------------

    private fun warning(d: Drive): CoachState? {
        val s = d.sample
        val now = d.now
        if (!d.fuelled) {
            knockSinceMs = 0L
            pastLimitSinceMs = 0L
            return null
        }

        knockSinceMs = if (s.knockRetardDeg >= KNOCK_NOW_DEG) since(knockSinceMs, now) else 0L
        if (s.knockFlagged || held(knockSinceMs, now, KNOCK_HOLD_MS)) {
            // At low revs a gear down cures it; higher up only less throttle does.
            val lower = if (d.rpm < DOWNSHIFT_BELOW_RPM) lowerGear(d) else null
            return CoachState(
                if (lower != null) CoachCue.SHIFT_DOWN else CoachCue.EASE_OFF, CoachReason.KNOCK,
                gear = lower, knockRetardDeg = s.knockRetardDeg
            )
        }
        if (s.lugging != LuggingState.NONE) {
            return if (s.downshiftGear != null) {
                CoachState(CoachCue.SHIFT_DOWN, CoachReason.LUGGING, gear = s.downshiftGear)
            } else {
                CoachState(CoachCue.EASE_OFF, CoachReason.LUGGING)
            }
        }

        val load = fill
        val limit = d.model.fillLimit(d.rpm)
        val acting = state.reason == CoachReason.PAST_KNOCK_LIMIT ||
            state.reason == CoachReason.CLIMB && state.cue != CoachCue.SHIFT_UP
        val margin = if (acting) 0f else LIMIT_MARGIN
        pastLimitSinceMs = if (load != null && load > limit + margin) since(pastLimitSinceMs, now) else 0L
        // On a climb the cure is a gear and a speed, which climbing() names.
        if (load != null && climb == null && held(pastLimitSinceMs, now, PAST_LIMIT_HOLD_MS)) {
            // Knock starts at lighter load above 2,000 rpm, so mid-pull the cure is the next gear.
            shiftUp(d)?.let { return it }
            // At low revs one gear down often carries the same power without knock.
            val current = s.gear
            if (current != null && current > 2 && d.rpm < DOWNSHIFT_BELOW_RPM) {
                val lower = rpmInGear(d, current, current - 1)
                val lowerFill = d.model.fillAfterShift(load, d.rpm, lower)
                if (lowerFill <= d.model.fillLimit(lower) - LIMIT_MARGIN) {
                    return CoachState(CoachCue.SHIFT_DOWN, CoachReason.PAST_KNOCK_LIMIT, gear = current - 1)
                }
            }
            // Holding a fast pace on the flat is what loads the engine here; name the speed that cures it.
            if (!d.climbing) slowDown(d)?.let { return it }
            return CoachState(CoachCue.EASE_OFF, CoachReason.PAST_KNOCK_LIMIT)
        }
        return null
    }

    /** Coasting downhill in neutral burns idle fuel for nothing, and BC does not allow it. */
    private fun backInGear(d: Drive): CoachState? {
        val rolling = d.sample.neutral && d.speed > 20f && d.downhill && (grade != null || d.sample.gpsSlopePercent != null)
        downhillNeutralSinceMs = if (rolling) since(downhillNeutralSinceMs, d.now) else 0L
        if (!held(downhillNeutralSinceMs, d.now, DOWNHILL_HOLD_MS)) return null
        return CoachState(CoachCue.BACK_IN_GEAR, gear = d.model.bestCruiseGear(d.speed, d.profile))
    }

    // --- Shifting and speed ------------------------------------------------

    private fun rpmInGear(d: Drive, from: Int, to: Int): Float {
        val ratios = d.profile.gearRatios
        return d.rpm * ratios[to - 1] / ratios[from - 1]
    }

    /**
     * Two ways a taller gear is right. Holding speed or climbing, it must carry the same power
     * without lugging or knock. Pulling away on the flat, the driver can simply accept a little
     * less push, so it only has to land at [PULL_LANDING_RPM] or above.
     */
    private fun shiftUp(d: Drive): CoachState? {
        val current = d.sample.gear ?: return null
        val load = fill ?: return null
        if (!d.fuelled || d.now - gearSinceMs < GEAR_SETTLE_MS || d.accel < SLOWING_KMH_PER_S) return null
        if (current >= d.profile.gearRatios.size) return null
        val pulling = d.accel > PULLING_KMH_PER_S && !d.climbing
        // Where the revs will be by the time the driver has read the cue and moved.
        val ahead = (1f + d.accel * REACTION_S / d.speed).coerceIn(1f, MAX_ANTICIPATION)
        val flow = max(d.sample.flowLph ?: 0f, d.model.flowLph(d.speed, d.rpm) * 0.5f)
        for (target in d.profile.gearRatios.size downTo current + 1) {
            val rpm = rpmInGear(d, current, target)
            val landing = rpm * ahead
            val newFill = d.model.fillAfterShift(load, d.rpm, rpm)
            val showing = state.cue == CoachCue.SHIFT_UP && state.gear == target
            val holdsPower = landing >= d.model.rpmFloor(newFill) - (if (showing) 60f else 0f) &&
                newFill <= d.model.fillLimit(landing) - (if (showing) -0.01f else 0.02f)
            if (!holdsPower && !(pulling && landing >= PULL_LANDING_RPM)) continue
            val saving = d.model.perRpm * (d.rpm - rpm) / 1000f / flow * 100f
            if (saving < MIN_SHIFT_SAVING) return null
            return CoachState(
                CoachCue.SHIFT_UP, CoachReason.TALLER_GEAR, gear = target,
                savingPercent = min(saving, 40f).roundToInt()
            )
        }
        return null
    }

    // --- Climbing ----------------------------------------------------------

    /** Keeps [climb] matched to the hill: starts once a climb is certain, replans when it changes. */
    private fun updateClimb(d: Drive) {
        val now = d.now
        val gps = d.sample.gpsSlopePercent
        val tilt = motionSlopePercent
        val g = tilt ?: hillGrade(gps)
        // A headwind feels like a hill to the engine, so GPS has to agree that the road goes up.
        // The phone's tilt is not fooled by wind, and waiting for GPS would waste its head start.
        val up = d.fuelled && d.warm && d.speed >= MIN_CLIMB_ADVICE_KMH && d.accel < PULLING_KMH_PER_S &&
            g != null && g >= (if (climb == null) CLIMB_START_PERCENT else CLIMB_END_PERCENT) &&
            (tilt != null || gps == null || gps >= GPS_AGREES_PERCENT)
        if (!up) {
            climbSinceMs = 0L
            climbLostSinceMs = since(climbLostSinceMs, now)
            // Changing gear or a dip should not throw the plan away.
            if (held(climbLostSinceMs, now, CLIMB_LOST_MS)) dropClimb()
            return
        }
        climbLostSinceMs = 0L
        climbSinceMs = since(climbSinceMs, now)
        // Tilt says whether the road climbs, but a load past the limit is measured: plan for that much.
        val planFor = if (pastLimitSinceMs != 0L) max(g!!, loadGrade(d) ?: g) else g!!
        val current = climb
        if (current == null) {
            if (!held(climbSinceMs, now, if (tilt != null) CLIMB_TILT_CERTAIN_MS else CLIMB_CERTAIN_MS)) return
            climbStartMs = now
            climbPace = min(max(d.speed, zonePace), d.speed + 5f)
        } else {
            val newPace = d.speed > climbPace + 4f || d.speed < current.speedKmh - 6f
            if (!newPace && abs(planFor - current.gradePercent) < CLIMB_REPLAN_PERCENT) return
            if (newPace) climbPace = d.speed
        }
        // Over the cruising ceiling, come down towards it a step at a time as on the flat.
        val pace = min(climbPace, max(d.model.cruiseCeilingKmh, climbPace - MAX_SLOW_STEP_KMH))
        climb = d.model.climbPlan(pace, planFor, d.profile)
    }

    /**
     * The engine's effort and the GPS slope miss in different ways; on this car's trips their
     * average is off by 1.25 points where either alone is off by 1.4 to 1.5. While the engine is
     * past its knock limit the steeper of the two counts, because the load is measured, not guessed.
     */
    private fun hillGrade(gps: Float?): Float? {
        val felt = grade ?: return null
        val mean = referenceSlope(gps) ?: felt
        return if (pastLimitSinceMs != 0L) max(mean, felt) else mean
    }

    /** The grade that takes the load the engine is carrying right now. [grade] is steadier but seconds behind. */
    private fun loadGrade(d: Drive): Float? {
        val load = fill ?: return grade
        val spare = d.model.flowAtFill(load, d.rpm) - d.model.flowLph(d.speed, d.rpm)
        val now = spare / (d.model.perEffort * d.speed / 100f) - d.accel / CoachModel.GRAVITY_KMH_PER_S * 100f
        return max(now, grade ?: now)
    }

    /** The slope the phone's motion sensors have to agree with. Needs GPS: wind can fool the engine alone. */
    private fun referenceSlope(gps: Float?): Float? {
        val felt = grade
        return if (gps == null || felt == null) null else (felt + gps) / 2f
    }

    private fun dropClimb() {
        climb = null
        climbSinceMs = 0L
        climbLostSinceMs = 0L
    }

    /**
     * Gear and speed for the hill. Measured load decides whether anything needs to change: a
     * taller gear when it would stay under the knock limit, the plan's gear and speed when the
     * engine is past it. Otherwise this only confirms the gear.
     *
     * The phone's tilt sees the hill before the load has built up. So as a climb starts, the load
     * this gear is about to need counts like measured load. After that the driver has settled on
     * a pace, perhaps letting the speed fade, and only the measured load speaks.
     */
    private fun climbing(d: Drive): CoachState? {
        val plan = climb ?: return null
        val current = d.sample.gear ?: return null
        if (!d.fuelled) return null
        offerSinceMs = 0L
        aboveCeilingSinceMs = 0L

        fun advise(cue: CoachCue, gear: Int, with: ClimbPlan?, saving: Int? = null) = CoachState(
            cue, CoachReason.CLIMB, gear = gear, targetSpeedKmh = with?.speedKmh, savingPercent = saving,
            zone = with?.zone, gradePercent = plan.gradePercent
        )
        fun inGear(gear: Int) = if (gear == plan.gear) plan else
            d.model.climbPlan(min(climbPace, d.speed + 3f), plan.gradePercent, d.profile, onlyGear = gear)

        val limitHere = d.model.fillLimit(d.rpm)
        fun willNeed(gear: Int) = d.model.fillOnGrade(d.speed, gear, plan.gradePercent, d.profile)
        val seesAhead = motionSlopePercent != null

        shiftUp(d)?.takeIf {
            !seesAhead || willNeed(it.gear!!) <= d.model.fillLimit(rpmInGear(d, current, it.gear))
        }?.let { return advise(it.cue, it.gear!!, inGear(it.gear), it.savingPercent) }

        val overloaded = held(pastLimitSinceMs, d.now, PAST_LIMIT_HOLD_MS)
        val aboutTo = seesAhead && d.now - climbStartMs < HILL_START_MS && willNeed(current) > limitHere + LIMIT_MARGIN
        if (overloaded || aboutTo) {
            val now = d.model.climbCost(d.speed, current, plan.gradePercent, d.profile)
            val planned = d.model.climbCost(plan.speedKmh, plan.gear, plan.gradePercent, d.profile)
            if (planned != null && (now == null || planned < now * CLIMB_WORTH_IT)) {
                if (plan.gear < current) return advise(CoachCue.SHIFT_DOWN, plan.gear, plan)
                if (plan.gear > current) return advise(CoachCue.SHIFT_UP, plan.gear, plan)
                if (plan.speedKmh < d.speed - 2f) return advise(CoachCue.SLOW_DOWN, current, plan)
            }
        }
        // Name the speed only when the car is near it; nothing is wrong, so there is nothing to chase.
        val here = inGear(current)
        val holding = advise(CoachCue.CLIMB, current, here?.takeIf { abs(it.speedKmh - d.speed) <= 5f })
        // Nothing nearby is worth changing to, but do not call a load past the limit right.
        return if (overloaded) holding.copy(reason = CoachReason.PAST_KNOCK_LIMIT) else holding
    }

    private fun slowDown(d: Drive): CoachState? {
        val ceiling = d.model.cruiseCeilingKmh
        val margin = if (state.cue == CoachCue.SLOW_DOWN) 1f else 3f
        aboveCeilingSinceMs = if (d.fuelled && d.speed > ceiling + margin) since(aboveCeilingSinceMs, d.now) else 0L
        if (!held(aboveCeilingSinceMs, d.now, CEILING_HOLD_MS)) return null
        // The number asked for stays put until it is reached, instead of sliding down with the car.
        val asked = state.takeIf { it.cue == CoachCue.SLOW_DOWN }?.targetSpeedKmh
        val target = if (asked != null && d.speed > asked + 1f && d.speed <= asked + MAX_SLOW_STEP_KMH + 3f) {
            asked
        } else {
            max(ceiling, (d.speed - MAX_SLOW_STEP_KMH).roundToInt().toFloat())
        }
        val gear = d.sample.gear ?: return null
        val saving = (1f - d.model.steadyLPer100(target, gear, d.profile) / d.model.steadyLPer100(d.speed, gear, d.profile)) * 100f
        return CoachState(
            CoachCue.SLOW_DOWN, CoachReason.ABOVE_CEILING,
            targetSpeedKmh = target, savingPercent = saving.roundToInt()
        )
    }

    // --- Pulse and glide ---------------------------------------------------

    private fun pulseAndGlide(d: Drive): CoachState? {
        val now = d.now
        val gliding = d.sample.neutral || d.sample.fuelCut
        glidingSinceMs = if (gliding) since(glidingSinceMs, now) else 0L

        // The driver started a glide unprompted: they are playing again.
        if (now < pausedUntilMs && held(glidingSinceMs, now, RESUME_GLIDE_MS) && d.speed > 45f) pausedUntilMs = 0L
        if (!d.warm || d.speed < MIN_PULSE_KMH || now < pausedUntilMs) {
            dropPulse()
            return null
        }

        val active = engagePulse(d) ?: return null
        val topSpeed = active.topKmh
        val bottom = active.bottomKmh

        if (gliding) {
            offerSinceMs = 0L
            pulsing = false
            if (d.speed > bottom + 0.5f) {
                return CoachState(
                    CoachCue.GLIDING, targetSpeedKmh = bottom,
                    glideInNeutral = d.sample.neutral && !d.downhill
                )
            }
            pulsing = true
        } else if (pulsing && d.speed >= topSpeed - 1f) {
            pulsing = false
            offerSinceMs = 0L
        } else if (!pulsing && d.speed <= bottom + 1f) {
            pulsing = true
            offerSinceMs = 0L
        }

        // Climbing: hold speed and let the next flat stretch carry the glide.
        if (d.climbing) {
            offerSinceMs = 0L
            return null
        }

        // An offer the driver leaves alone means traffic, cruise control or no interest.
        val following = pulsing && d.accel > 0.3f
        offerSinceMs = if (following) now else since(offerSinceMs, now)
        if (now - offerSinceMs > (if (pulsing) IGNORED_PULSE_MS else IGNORED_GLIDE_MS)) {
            pausedUntilMs = now + PAUSE_MS
            dropPulse()
            return null
        }

        return if (pulsing) {
            CoachState(
                CoachCue.PULSE, gear = active.gear, targetSpeedKmh = topSpeed,
                targetFill = active.fill, savingPercent = active.savingPercent.roundToInt()
            )
        } else {
            CoachState(
                CoachCue.GLIDE, targetSpeedKmh = bottom, glideInNeutral = !d.downhill,
                savingPercent = active.savingPercent.roundToInt()
            )
        }
    }

    /** The running plan, or a new one once the driver has held a pace. */
    private fun engagePulse(d: Drive): PulsePlan? {
        val now = d.now
        val current = plan
        if (current != null) {
            aboveTopSinceMs = if (d.speed > current.topKmh + 4f) since(aboveTopSinceMs, now) else 0L
            val fasterRoad = held(aboveTopSinceMs, now, FASTER_ROAD_MS)
            if (!fasterRoad && d.speed > current.bottomKmh - 8f) return current
            dropPulse()
        }
        if (speeds.isEmpty() || now - speeds.first().atMs < PACE_WINDOW_MS) return null
        val recent = speeds.filter { it.atMs >= now - PACE_WINDOW_MS }
        val fastest = recent.maxOf { it.value }
        if (recent.minOf { it.value } < fastest - PACE_SPREAD_KMH) return null
        // Rounded down so the top is never faster than the pace the driver chose.
        val newTop = min(fastest, d.model.cruiseCeilingKmh).toInt().toFloat()
        val key = listOf(newTop, d.profile.gearRatios, d.profile.fittedTireCircumferenceKm, d.model)
        if (key != planKey) {
            planKey = key
            cachedPlan = d.model.pulsePlan(newTop, d.profile)
        }
        val fresh = cachedPlan ?: return null
        plan = fresh
        top = fresh.topKmh
        pulsing = d.speed <= fresh.bottomKmh + 1f
        offerSinceMs = 0L
        return fresh
    }

    private fun dropPulse() {
        plan = null
        top = null
        pulsing = false
        aboveTopSinceMs = 0L
        offerSinceMs = 0L
    }

    // --- Nothing to do -----------------------------------------------------

    private fun quiet(d: Drive): CoachState = when {
        d.sample.fuelCut -> CoachState(CoachCue.FUEL_CUT)
        d.sample.neutral -> CoachState(CoachCue.GLIDING, glideInNeutral = true)
        (d.sample.coolantC ?: WARM_C) < COLD_C -> CoachState(CoachCue.WARMING_UP)
        abs(d.accel) < STEADY_KMH_PER_S && zone?.let { d.speed in it } == true -> CoachState(CoachCue.GOOD)
        else -> CoachState(CoachCue.DRIVE)
    }

    // --- Showing one cue at a time -----------------------------------------

    private fun show(wanted: CoachState, now: Long, urgent: Boolean): CoachState {
        val sameCue = wanted.cue == state.cue && wanted.gear == state.gear && wanted.reason == state.reason &&
            wanted.danger == state.danger
        if (sameCue) {
            pending = null
            state = wanted
            return decorate(wanted, now)
        }
        // A shift cue is stale the moment the gear changes, so it never waits to be replaced.
        val stale = (state.cue == CoachCue.SHIFT_UP || state.cue == CoachCue.SHIFT_DOWN) && gearSinceMs > stateSinceMs
        val waiting = pending
        if (!urgent && !stale) {
            if (waiting == null || waiting.cue != wanted.cue || waiting.gear != wanted.gear) {
                pending = wanted
                pendingSinceMs = now
                return decorate(state, now)
            }
            if (now - pendingSinceMs < SETTLE_MS) return decorate(state, now)
        }
        pending = null
        state = wanted
        stateSinceMs = now
        return decorate(wanted, now)
    }

    private fun decorate(base: CoachState, now: Long): CoachState {
        val moving = base.cue != CoachCue.NO_DATA && base.cue != CoachCue.STOPPED
        return base.copy(
            zone = (base.zone ?: zone).takeIf { moving },
            fill = fill,
            fillLimit = limit.takeIf { moving },
            currentGear = gearShown.takeIf { moving },
            road = road,
            best = best,
            timestampMs = now
        )
    }

    private fun since(previous: Long, now: Long): Long = if (previous == 0L) now else previous
    private fun held(sinceMs: Long, now: Long, forMs: Long): Boolean = sinceMs != 0L && now - sinceMs >= forMs

    companion object {
        // Tuned on 57 hours of this car's driving to about 1.5 reds per hour.
        private const val WORST_KNOCK_DEG = 3f
        private const val HARD_KNOCK_DEG = 2f
        private const val HARD_KNOCK_HOLD_MS = 1_000L
        private const val HARD_LUG_RPM = 1_250f
        private const val HARD_LUG_FILL = 0.90f
        private const val NEAR_IDLE_RPM = 1_000f
        private const val NEAR_IDLE_FILL = 0.75f
        private const val HARD_LUG_HOLD_MS = 700L
        /** Warm idle is about 750. */
        private const val STALL_RPM = 600f
        private const val DANGER_SHOWN_MS = 1_500L

        /** How far the pace may stray from an unposted limit before the limit is taken to be wrong. */
        private const val PACE_FITS_KMH = 15f

        private const val MAX_GAP_MS = 6_000L
        private const val HISTORY_MS = 32_000L
        private const val PACE_WINDOW_MS = 25_000L
        private const val PACE_SPREAD_KMH = 12f
        private const val ACCEL_WINDOW_MS = 3_500L
        private const val FILL_TAU_MS = 1_000f
        private const val GRADE_TAU_MS = 4_000f
        private const val STOPPED_KMH = 3f
        private const val WARM_C = 75f
        private const val COLD_C = 60f

        private const val KNOCK_NOW_DEG = 1.0f
        private const val KNOCK_HOLD_MS = 600L
        private const val LIMIT_MARGIN = 0.03f
        private const val PAST_LIMIT_HOLD_MS = 1_200L
        private const val DOWNSHIFT_BELOW_RPM = 1_700f
        private const val DOWNHILL_PERCENT = 1.0f
        private const val CLIMB_PERCENT = 2.5f
        private const val DOWNHILL_HOLD_MS = 2_000L

        private const val CLIMB_START_PERCENT = 1.5f
        private const val CLIMB_END_PERCENT = 1.0f
        private const val GPS_AGREES_PERCENT = 0.5f
        private const val CLIMB_CERTAIN_MS = 2_500L
        private const val CLIMB_TILT_CERTAIN_MS = 1_000L
        private const val HILL_START_MS = 6_000L
        private const val CLIMB_LOST_MS = 3_000L
        private const val CLIMB_REPLAN_PERCENT = 0.7f
        private const val MIN_CLIMB_ADVICE_KMH = 35f
        /** A change has to be at least 5% better, or it is not worth moving the stick for. */
        private const val CLIMB_WORTH_IT = 0.95f

        private const val GEAR_SETTLE_MS = 700L
        private const val SLOWING_KMH_PER_S = -0.6f
        private const val STEADY_KMH_PER_S = 0.8f
        private const val MIN_SHIFT_SAVING = 4f
        private const val PULLING_KMH_PER_S = 1.0f
        /** The "about to lug" limit: any lower and pressing on in the new gear would set off the warning. */
        private const val PULL_LANDING_RPM = 1_600f
        private const val REACTION_S = 0.8f
        private const val MAX_ANTICIPATION = 1.15f
        private const val CEILING_HOLD_MS = 5_000L
        private const val MAX_SLOW_STEP_KMH = 10f

        private const val MIN_PULSE_KMH = 38f
        private const val FASTER_ROAD_MS = 4_000L
        private const val IGNORED_GLIDE_MS = 20_000L
        private const val IGNORED_PULSE_MS = 15_000L
        private const val PAUSE_MS = 180_000L
        private const val RESUME_GLIDE_MS = 3_000L

        private const val SETTLE_MS = 600L
        private const val SHIFT_HOLD_MS = 2_500L
    }
}
