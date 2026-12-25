package com.example.zoomies.ui.alive

/** How much the interface may move. */
enum class MotionLevel {
    /** Parked: the road, page slides, needle sweeps and replays all run. */
    FULL,
    /** Driving: only short fades in place and a faint, slow road. Nothing slides, sweeps or pulses. */
    CALM,
    /** Turned off by the user or by Android's "remove animations": nothing moves by itself. */
    STILL
}

/**
 * Decides [MotionLevel]. The rule that matters: a moving car never gets large movement on a
 * screen, and a red light is still driving, so nothing springs to life at a stop.
 */
class MotionPolicy {
    private var drivingUntilMs = 0L

    fun level(nowMs: Long, speedKmh: Float?, allowed: Boolean): MotionLevel {
        if (speedKmh != null && speedKmh >= MOVING_KMH) drivingUntilMs = nowMs + STAYS_CALM_MS
        return when {
            !allowed -> MotionLevel.STILL
            nowMs < drivingUntilMs -> MotionLevel.CALM
            else -> MotionLevel.FULL
        }
    }

    companion object {
        const val MOVING_KMH = 3f
        /** Longer than a traffic light. */
        const val STAYS_CALM_MS = 180_000L

        /** The road's drawn pace while driving, whatever the car does. */
        const val CALM_ROAD_KMH = 7f
        /** Road markings closer than this are left out while driving: near ones sweep past fast. */
        const val CALM_NEAREST_M = 10.5f
        /** The same for the reflector posts, which stand further to the side and so move faster. */
        const val CALM_NEAREST_POST_M = 18f
        /** Nothing in the background may cross more of the screen's longer side than this in a second. */
        const val CALM_MAX_SHARE_PER_S = 0.05f

        /** Pace of the drawn road for a real (or replayed) speed. */
        fun roadKmh(level: MotionLevel, speedKmh: Float): Float = when (level) {
            MotionLevel.FULL -> speedKmh.coerceIn(0f, 140f)
            MotionLevel.CALM -> speedKmh.coerceIn(0f, CALM_ROAD_KMH)
            MotionLevel.STILL -> 0f
        }
    }
}
