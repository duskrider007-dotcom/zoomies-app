package com.example.zoomies.ui.alive

import androidx.compose.ui.graphics.toArgb
import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.DriveSignal
import com.example.zoomies.data.coach.signal
import com.example.zoomies.theme.SignalDanger
import com.example.zoomies.theme.SignalDown
import com.example.zoomies.theme.SignalUp
import kotlin.math.abs
import kotlin.math.exp

/** What the world should be showing right now. The scene eases towards this. */
data class WorldAim(
    /** Speed of the road, km/h: the car's, or the replayed drive's. */
    val speedKmh: Float = 0f,
    val gradePercent: Float = 0f,
    /** The replayed drive and how far along it the car is; null on a plain straight road. */
    val track: DriveFilm? = null,
    val trackM: Float = 0f,
    val glow: Int = WorldGlow.RED,
    val lights: Float = 0f,
    val lookX: Float = 0f,
    val lookY: Float = 0f
)

/** What the glow on the horizon means. Never red for a warning: red is simply this car at rest. */
object WorldGlow {
    const val RED = 0xFFD0202E.toInt()
    const val GOOD = 0xFF35B87A.toInt()
    const val GLIDE = 0xFF5FAEDB.toInt()
    /** Behind a car with nothing to change: quiet, so that the other three colours stand out. */
    const val CALM = 0xFFB9C2CB.toInt()

    /** The horizon while driving takes the coach's signal, on the phone and on the car screen; [resting] when it has none. */
    fun forCoach(coach: CoachState, resting: Int): Int = when {
        coach.danger == null && (coach.cue == CoachCue.NO_DATA || coach.cue == CoachCue.STOPPED) -> resting
        else -> when (coach.signal) {
            DriveSignal.UP -> SignalUp.toArgb()
            DriveSignal.GOOD -> CALM
            DriveSignal.DOWN -> SignalDown.toArgb()
            DriveSignal.DANGER -> SignalDanger.toArgb()
        }
    }
}

/**
 * Moves a [RoadScene] towards a [WorldAim] a little every frame, inside the limits of the motion
 * level. Shared by the phone and the car screen; pure, so the driving limits are tested.
 */
object WorldMath {
    /** Nothing about the view itself (tilt, look) may hurry while driving. */
    const val CALM_VIEW_TAU_S = 4f
    const val CALM_GLOW_TAU_S = 0.5f
    /** How gently a replayed road rolls to a stop when the page is left. */
    private const val COAST_TAU_S = 0.9f
    /** One road's lines fade out and the next road's fade in where they stand. */
    private const val ROAD_OUT_S = 0.35f
    private const val ROAD_IN_S = 0.7f
    /** Further than any one frame can drive: the replay has jumped. */
    private const val JUMP_M = 15f

    fun advance(scene: RoadScene, aim: WorldAim, level: MotionLevel, shownKmh: Float, dtS: Float): Pair<RoadScene, Float> {
        val dt = dtS.coerceIn(0f, 0.25f)
        if (level == MotionLevel.STILL) {
            return scene.copy(
                gradePercent = 0f, track = null, trackM = 0f, roadShown = 1f, lookX = 0f, lookY = 0f, lights = aim.lights, glow = aim.glow,
                nearestM = MotionPolicy.CALM_NEAREST_M, nearestPostM = MotionPolicy.CALM_NEAREST_POST_M
            ) to 0f
        }
        val calm = level == MotionLevel.CALM
        val view = if (calm) CALM_VIEW_TAU_S else 0.7f
        // Only a replay has bends, and only parked: while driving the road is always straight.
        val wanted = aim.track.takeIf { !calm }
        val follows = wanted != null && wanted === scene.track && abs(aim.trackM - scene.trackM) < JUMP_M
        val kmh = when {
            follows -> aim.speedKmh // the film's own speed, exactly: easing it would lag every ramp
            wanted != null -> ease(shownKmh, 0f, dt, COAST_TAU_S)
            else -> ease(shownKmh, MotionPolicy.roadKmh(level, aim.speedKmh), dt, if (calm) 2f else COAST_TAU_S)
                // Entering CALM must not leave the road racing while the pace eases down.
                .let { if (calm) it.coerceAtMost(MotionPolicy.CALM_ROAD_KMH) else it }
        }
        val moved = if (follows) aim.trackM - scene.trackM else kmh / 3.6f * dt
        val road = nextRoad(scene, aim, wanted, follows, moved, calm, dt)
        return road.copy(
            rolledM = (scene.rolledM + moved).mod(ROLL_M),
            gradePercent = ease(scene.gradePercent, aim.gradePercent, dt, view),
            lookX = ease(scene.lookX, if (calm) 0f else aim.lookX, dt, if (calm) view else 0.45f),
            lookY = ease(scene.lookY, if (calm) 0f else aim.lookY, dt, if (calm) view else 0.45f),
            lights = ease(scene.lights, aim.lights, dt, if (calm) 0.35f else 0.8f),
            glow = blend(scene.glow, aim.glow, dt, if (calm) CALM_GLOW_TAU_S else 1.4f),
            seconds = scene.seconds + dt,
            nearestM = if (calm) MotionPolicy.CALM_NEAREST_M else 0f,
            nearestPostM = if (calm) MotionPolicy.CALM_NEAREST_POST_M else 0f
        ) to kmh
    }

    /** Which road is in view and where on it: along the replay, coasting to rest, or changing over. */
    private fun nextRoad(scene: RoadScene, aim: WorldAim, wanted: DriveFilm?, follows: Boolean, moved: Float, calm: Boolean, dt: Float): RoadScene {
        val track = scene.track
        // While driving a bend may not swing past, so it holds still until it has faded.
        val at = if (follows) aim.trackM else if (track == null || calm) scene.trackM else scene.trackM + moved
        val heading = scene.headingRad + if (track == null) 0f else RoadView.lookAt(track, at) - RoadView.lookAt(track, scene.trackM)
        val leaves = if (wanted != null) !follows else calm && track != null
        if (!leaves) {
            return scene.copy(trackM = at, headingRad = heading, roadShown = (scene.roadShown + dt / ROAD_IN_S).coerceAtMost(1f))
        }
        val alike = track?.isStraightFrom(at) != false && wanted?.isStraightFrom(aim.trackM) != false
        val shown = scene.roadShown - dt / ROAD_OUT_S
        return if (alike || shown <= 0f) {
            scene.copy(track = wanted, trackM = if (wanted == null) 0f else aim.trackM, headingRad = heading, roadShown = if (alike) scene.roadShown else 0f)
        } else {
            scene.copy(trackM = at, headingRad = heading, roadShown = shown)
        }
    }

    /** True while something other than the slow sky is still changing. */
    fun isBusy(scene: RoadScene, aim: WorldAim, shownKmh: Float): Boolean =
        shownKmh > 0.3f || aim.speedKmh > 0.3f || scene.glow != aim.glow || abs(scene.lights - aim.lights) > 0.01f ||
            abs(scene.lookX - aim.lookX) > 0.01f || abs(scene.lookY - aim.lookY) > 0.01f || aim.track != null || scene.roadShown < 1f

    fun ease(from: Float, to: Float, dtS: Float, tauS: Float): Float {
        val next = from + (to - from) * (1f - exp(-dtS / tauS))
        return if (abs(next - to) < 0.0015f) to else next
    }

    private fun blend(from: Int, to: Int, dtS: Float, tauS: Float): Int {
        if (from == to) return to
        val k = 1f - exp(-dtS / tauS)
        var out = 0xFF000000.toInt()
        for (shift in intArrayOf(16, 8, 0)) {
            val a = from ushr shift and 0xFF
            val b = to ushr shift and 0xFF
            // At least one step, so the blend always finishes.
            val step = ((b - a) * k).let { if (abs(it) < 1f) (b - a).coerceIn(-1, 1).toFloat() else it }
            out = out or ((a + step.toInt()).coerceIn(0, 255) shl shift)
        }
        return out
    }

    /** Dashes repeat every 9 m and posts every 27 m, so wrapping here is invisible. */
    private const val ROLL_M = 27f * 400f
}
