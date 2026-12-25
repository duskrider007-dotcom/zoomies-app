package com.example.zoomies.data.motion

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Road slope from the phone's gyroscope and accelerometer, within about a second of the car
 * tilting. GPS needs 50 m of road and several seconds of smoothing for the same answer.
 *
 * The phone may sit at any angle, so it first learns the car's axes in its own: "up" is the
 * average pull of gravity, and "forward" is the direction that pushes back when the car's speed
 * changes. After that:
 *
 *  - the gyroscope's turn rate about the car's side-to-side axis moves the slope at once;
 *  - forward pull minus the car's own acceleration is gravity along the road, which keeps the
 *    gyroscope from drifting;
 *  - the slower GPS and engine estimate ([update]'s reference) sets where zero is.
 *
 * It has to earn its place on every drive: [slopePercent] stays null until its smoothed value has
 * agreed with the reference for a while, and goes back to null when the two part ways, the ride is
 * too rough to read, or the phone is moved. Not thread-safe; call from the polling cycle.
 */
class RoadPitch {

    /** Road slope in percent, or null while it cannot be trusted. */
    var slopePercent: Float? = null
        private set

    private class Moment(
        val atS: Double, val dt: Double, val accel: Vec, val yaw: Double, val speedMs: Double, var slope: Double?
    )

    private var lastMs = 0L
    private var clock = 0.0
    private val recent = ArrayDeque<Moment>()

    // Up, and the gyroscope's resting error
    private var up: Vec? = null
    private var upSeconds = 0.0
    private var upMoved = Vec.ZERO
    private var gyroRest = Vec.ZERO
    private var stillSeconds = 0.0

    // Forward: running covariance of horizontal pull with the car's acceleration
    private var weight = 0.0
    private var meanAccel = 0.0
    private var meanPull = Vec.ZERO
    private var varAccel = 0.0
    private var covPull = Vec.ZERO
    private var effort = 0.0

    // The slope itself
    private var slope: Double? = null
    private var slow = 0.0
    private var shown = 0.0
    private var rateError = 0.0
    private var zero = 0.0
    private var zeroSeconds = 0.0

    // Proof
    private var provenSeconds = 0.0
    private var missSquared = 0.0
    private var shakeSquared = 0.0

    fun reset() {
        lastMs = 0L
        up = null
        upSeconds = 0.0
        upMoved = Vec.ZERO
        gyroRest = Vec.ZERO
        stillSeconds = 0.0
        recent.clear()
        forgetForward()
    }

    /**
     * One polling cycle. [frame] covers the time since the previous call, [speedKmh] is the car's
     * own speed, and [referencePercent] is the best other slope estimate, or null without GPS.
     */
    fun update(nowMs: Long, frame: MotionFrame?, speedKmh: Float?, referencePercent: Float?): Float? {
        val gapMs = if (lastMs == 0L) 0L else nowMs - lastMs
        lastMs = nowMs
        // After a long break the phone may be sitting somewhere else.
        if (gapMs > FORGET_GAP_MS || gapMs < 0L) reset().also { lastMs = nowMs }
        if (frame == null || speedKmh == null || frame.durationMs <= 0L) {
            recent.clear()
            slope = null
            slopePercent = null
            return null
        }
        slopePercent = step(frame, speedKmh.toDouble(), referencePercent?.toDouble())?.toFloat()
        return slopePercent
    }

    private fun step(frame: MotionFrame, speedKmh: Double, reference: Double?): Double? {
        val dt = frame.durationMs / 1000.0
        val accel = Vec(frame.ax.toDouble(), frame.ay.toDouble(), frame.az.toDouble())
        val turn = Vec(frame.gx.toDouble(), frame.gy.toDouble(), frame.gz.toDouble())
        clock += dt

        var upNow = (up ?: accel).unit() ?: return null
        val yaw = turn dot upNow
        // No car pitches or rolls this fast: someone picked the phone up. Learn the axes again.
        if ((turn - upNow * yaw).length() > HANDLED_RAD_S) {
            up = null
            upSeconds = 0.0
            recent.clear()
            forgetForward()
            return null
        }
        upSeconds = min(UP_SECONDS, upSeconds + dt)
        val settled = up?.let { it + (accel - it) * (dt / upSeconds) } ?: accel
        up = settled
        val before = upNow
        upNow = settled.unit() ?: return null
        upMoved += upNow - before

        stillSeconds = if (speedKmh < 0.5) stillSeconds + dt else 0.0
        if (stillSeconds > 2.0) gyroRest += (turn - gyroRest) * smoothing(dt, 5.0)

        recent.addLast(Moment(clock, dt, accel, yaw, speedKmh / 3.6, slope))
        while (recent.size > MIN_MOMENTS && clock - recent.first().atS > WINDOW_S) recent.removeFirst()
        while (recent.isNotEmpty() && clock - recent.first().atS > MAX_WINDOW_S) recent.removeFirst()
        if (recent.size < MIN_MOMENTS) return null

        val carAccel = speedTrend()
        val seconds = recent.sumOf { it.dt }
        val pull = recent.fold(Vec.ZERO) { sum, m -> sum + m.accel * (m.dt / seconds) }.without(upNow)
        val meanYaw = abs(recent.sumOf { it.yaw * it.dt } / seconds)

        if (speedKmh > 3.0 && meanYaw < STRAIGHT_RAD_S) learnForward(carAccel, pull, dt)
        val forward = forwardAxis(upNow) ?: return null
        val right = forward cross upNow

        // Nose-up turn rate. In a bend a little of the yaw leaks into it, so that much is ignored.
        val raw = (turn - gyroRest) dot right
        val rate = sign(raw) * max(0.0, abs(raw) - YAW_LEAK * abs(yaw))
        // "Up" is still settling, most of all after the first pull away, and slope is measured
        // from it. Zero moves along, or it would stay wrong for minutes.
        if (zeroSeconds > 0.0) zero -= (upMoved dot forward) * 100.0
        upMoved = Vec.ZERO
        val along = ((pull dot forward) - carAccel) / GRAVITY * 100.0

        var s = slope?.let { it + (rate - rateError) * dt * 100.0 } ?: (reference ?: 0.0).also { shown = it; slow = it }
        val straight = meanYaw < BEND_RAD_S
        if (reference != null && speedKmh > REFERENCE_KMH && straight) {
            zeroSeconds = min(ZERO_SECONDS, zeroSeconds + dt)
            zero += (along - reference - zero) * dt / zeroSeconds
        }
        val zeroKnown = zeroSeconds >= ZERO_KNOWN_S
        if (zeroKnown && straight && speedKmh > 3.0) {
            // Pull and speed are averages over the window, so compare them with the slope's average.
            val past = recent.mapNotNull { it.slope }
            if (past.size >= 2) {
                val miss = along - zero - past.average()
                s += miss * smoothing(dt, PULL_TAU_S)
                rateError = (rateError - RATE_ERROR_GAIN * miss * dt / 100.0).coerceIn(-MAX_RATE_ERROR, MAX_RATE_ERROR)
            }
        }
        s = s.coerceIn(-25.0, 25.0)
        slope = s
        recent.last().slope = s
        slow += (s - slow) * smoothing(dt, SLOW_TAU_S)
        shown += (s - shown) * smoothing(dt, SHOWN_TAU_S)

        if (reference != null && speedKmh > REFERENCE_KMH && zeroKnown) prove(s, reference, dt)
        return shown.takeIf { isTrusted() }
    }

    /** Least-squares slope of recent speed, m/s². */
    private fun speedTrend(): Double {
        val meanT = recent.sumOf { it.atS } / recent.size
        val meanV = recent.sumOf { it.speedMs } / recent.size
        var top = 0.0
        var bottom = 0.0
        for (m in recent) {
            top += (m.atS - meanT) * (m.speedMs - meanV)
            bottom += (m.atS - meanT) * (m.atS - meanT)
        }
        return if (bottom <= 0.0) 0.0 else top / bottom
    }

    private fun learnForward(carAccel: Double, pull: Vec, dt: Double) {
        weight = weight * exp(-dt / FORWARD_MEMORY_S) + dt
        val k = dt / weight
        val da = carAccel - meanAccel
        val dp = pull - meanPull
        meanAccel += da * k
        meanPull += dp * k
        varAccel = (varAccel + k * da * da) * (1 - k)
        covPull = (covPull + dp * (k * da)) * (1 - k)
        effort += carAccel * carAccel * dt
    }

    /** Forward in the phone's axes, once speed changes have shown it clearly enough. */
    private fun forwardAxis(upNow: Vec): Vec? {
        if (effort < MIN_EFFORT || varAccel <= 0.0) return null
        // Pull should change one for one with acceleration; anything else is not the car's motion.
        if (covPull.length() / varAccel !in 0.6..1.5) return null
        return covPull.without(upNow).unit()
    }

    private fun prove(s: Double, reference: Double, dt: Double) {
        provenSeconds = min(PROOF_MEMORY_S, provenSeconds + dt)
        // The reference lags, so it is compared with a slowed copy of the slope.
        missSquared += ((slow - reference) * (slow - reference) - missSquared) * dt / provenSeconds
        shakeSquared += ((s - slow) * (s - slow) - shakeSquared) * dt / min(60.0, provenSeconds)
        // Plainly wrong for a minute: the phone crept, or the axes were never right.
        if (provenSeconds > 60.0 && missSquared > HOPELESS_MISS * HOPELESS_MISS) {
            up = null
            upSeconds = 0.0
            forgetForward()
        }
    }

    private fun isTrusted(): Boolean {
        val ease = if (slopePercent != null) 1.2 else 1.0
        return provenSeconds >= PROOF_S && sqrt(missSquared) < MAX_MISS * ease && sqrt(shakeSquared) < MAX_SHAKE * ease
    }

    private fun forgetForward() {
        weight = 0.0
        meanAccel = 0.0
        meanPull = Vec.ZERO
        varAccel = 0.0
        covPull = Vec.ZERO
        effort = 0.0
        slope = null
        rateError = 0.0
        zero = 0.0
        zeroSeconds = 0.0
        provenSeconds = 0.0
        missSquared = 0.0
        shakeSquared = 0.0
        slopePercent = null
    }

    private fun smoothing(dt: Double, tau: Double) = 1.0 - exp(-dt / tau)

    private data class Vec(val x: Double, val y: Double, val z: Double) {
        operator fun plus(o: Vec) = Vec(x + o.x, y + o.y, z + o.z)
        operator fun minus(o: Vec) = Vec(x - o.x, y - o.y, z - o.z)
        operator fun times(k: Double) = Vec(x * k, y * k, z * k)
        infix fun dot(o: Vec) = x * o.x + y * o.y + z * o.z
        infix fun cross(o: Vec) = Vec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
        fun length() = sqrt(this dot this)
        fun unit(): Vec? = length().let { if (it < 1e-9) null else this * (1.0 / it) }
        /** What is left at right angles to the unit vector [axis]. */
        fun without(axis: Vec) = this - axis * (this dot axis)

        companion object {
            val ZERO = Vec(0.0, 0.0, 0.0)
        }
    }

    // Tuned by laying simulated sensors (any mounting angle, body bounce, bends, gyro drift, late
    // speed readings) over the roads and speeds of this car's own trips. Recorded trips now keep
    // the real sensor averages ("imu"), so these can be checked against real drives.
    private companion object {
        const val GRAVITY = 9.80665
        const val FORGET_GAP_MS = 30_000L
        const val HANDLED_RAD_S = 0.35

        const val UP_SECONDS = 900.0
        const val FORWARD_MEMORY_S = 900.0
        /** m²/s³ of speeding up and slowing down: roughly one pull away from a light. */
        const val MIN_EFFORT = 8.0

        const val WINDOW_S = 2.6
        const val MAX_WINDOW_S = 5.0
        const val MIN_MOMENTS = 3
        const val STRAIGHT_RAD_S = 0.10
        const val BEND_RAD_S = 0.15
        const val YAW_LEAK = 0.03

        const val PULL_TAU_S = 5.0
        const val RATE_ERROR_GAIN = 0.1 / (PULL_TAU_S * PULL_TAU_S)
        const val MAX_RATE_ERROR = 0.01
        const val ZERO_SECONDS = 100.0
        const val ZERO_KNOWN_S = 10.0
        const val REFERENCE_KMH = 25.0

        const val SLOW_TAU_S = 4.0
        const val SHOWN_TAU_S = 1.5
        const val PROOF_S = 25.0
        const val PROOF_MEMORY_S = 180.0
        const val MAX_MISS = 1.9
        const val MAX_SHAKE = 0.9
        const val HOPELESS_MISS = 3.5
    }
}
