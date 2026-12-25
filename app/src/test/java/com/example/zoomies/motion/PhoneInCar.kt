package com.example.zoomies.motion

import com.example.zoomies.data.motion.MotionFrame
import java.util.Random
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A phone fixed at a random angle in a car, feeling what the car does: gravity along the road,
 * speeding up and slowing down, bends, body squat and bounce, and an imperfect gyroscope.
 */
class PhoneInCar(seed: Long, private val bounceDeg: Double = 0.2, gyroRestDeg: Double = 0.1) {
    private val random = Random(seed)
    private var axes = randomAxes()
    private val rest = DoubleArray(3) { Math.toRadians(gyroRestDeg) * random.nextGaussian() }
    private var pitch: Double? = null

    /** Turns the phone in its holder; the next frame carries the motion. */
    fun pickUp() {
        axes = randomAxes()
        handled = true
    }
    private var handled = false

    fun frame(dtMs: Long, accelMs2: Double, slopePercent: Double, yawRadS: Double, speedMs: Double): MotionFrame {
        val dt = dtMs / 1000.0
        val now = atan(slopePercent / 100) + Math.toRadians(2.5) * accelMs2 / G + Math.toRadians(bounceDeg) * random.nextGaussian()
        val rate = pitch?.let { (now - it) / dt } ?: 0.0
        pitch = now
        // Car axes: x forward, y left, z up, so nose up is a negative turn about y.
        val pull = doubleArrayOf(
            accelMs2 + G * sin(now) + 0.12 * random.nextGaussian(),
            speedMs * yawRadS + 0.15 * random.nextGaussian(),
            G * cos(now) + 0.15 * random.nextGaussian()
        )
        val turn = doubleArrayOf(0.004 * random.nextGaussian(), -rate + 0.0012 * random.nextGaussian(), yawRadS)
        if (handled) { turn[0] += 1.0; turn[1] += 0.8; handled = false }
        val a = toPhone(pull)
        val g = toPhone(turn)
        return MotionFrame(
            dtMs, a[0].toFloat(), a[1].toFloat(), a[2].toFloat(),
            (g[0] + rest[0]).toFloat(), (g[1] + rest[1]).toFloat(), (g[2] + rest[2]).toFloat()
        )
    }

    private fun toPhone(v: DoubleArray) = DoubleArray(3) { r -> (0..2).sumOf { axes[r][it] * v[it] } }

    /** A uniformly random rotation, from a random unit quaternion. */
    private fun randomAxes(): Array<DoubleArray> {
        val q = DoubleArray(4) { random.nextGaussian() }
        val n = sqrt(q.sumOf { it * it })
        val (w, x, y, z) = q.map { it / n }
        return arrayOf(
            doubleArrayOf(1 - 2 * (y * y + z * z), 2 * (x * y - w * z), 2 * (x * z + w * y)),
            doubleArrayOf(2 * (x * y + w * z), 1 - 2 * (x * x + z * z), 2 * (y * z - w * x)),
            doubleArrayOf(2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y))
        )
    }

    private companion object {
        const val G = 9.80665
    }
}

/** One moment of a made-up drive: town first (lights, bends, small rises), then an open road with hills. */
class DriveMoment(val atMs: Long, val speedKmh: Double, val accelMs2: Double, val slope: Double, val yaw: Double)

const val HILL_START_S = 400.0
const val HILL_PERCENT = 3.5

fun sampleDrive(stepMs: Long = 650L, seconds: Double = 520.0): List<DriveMoment> {
    val out = ArrayList<DriveMoment>()
    var speed = 0.0
    var t = 0.0
    val dt = stepMs / 1000.0
    while (t < seconds) {
        val town = t < 240
        val target = when {
            !town -> 80.0
            t % 60 < 8 -> 0.0
            else -> 50.0 + 8 * sin(t / 9)
        }
        val a = ((target - speed) / 3.6 / 3.0).coerceIn(-2.0, 1.4)
        speed = (speed + a * dt * 3.6).coerceAtLeast(0.0)
        val slope = when {
            t >= HILL_START_S -> HILL_PERCENT * ((t - HILL_START_S) / 2.5).coerceAtMost(1.0)
            town -> 1.5 * sin(2 * PI * t / 47)
            t < 380 -> 2.0 * sin(2 * PI * t / 70)
            else -> 2.0 * sin(2 * PI * 380 / 70) * (1 - (t - 380) / 8).coerceAtLeast(0.0)
        }
        val yaw = if (town && t % 45 > 38 && speed > 5) 0.25 else 0.0
        out += DriveMoment(1_000_000L + (t * 1000).toLong(), speed, a, slope, yaw)
        t += dt
    }
    return out
}
