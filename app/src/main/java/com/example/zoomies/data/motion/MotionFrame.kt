package com.example.zoomies.data.motion

/**
 * The phone's motion sensors averaged over one stretch of time, in the phone's own axes.
 *
 * Averages are all that is needed: mean turn rate times [durationMs] is the exact angle turned,
 * and averaging removes most of the road and engine vibration.
 */
data class MotionFrame(
    val durationMs: Long,
    /** Accelerometer, m/s², gravity included. */
    val ax: Float,
    val ay: Float,
    val az: Float,
    /** Gyroscope, rad/s. */
    val gx: Float,
    val gy: Float,
    val gz: Float
) {
    /** This frame followed by [next], as one longer frame. */
    operator fun plus(next: MotionFrame): MotionFrame {
        val total = durationMs + next.durationMs
        if (total <= 0L) return next
        val a = durationMs.toFloat() / total
        val b = next.durationMs.toFloat() / total
        return MotionFrame(
            total,
            ax * a + next.ax * b, ay * a + next.ay * b, az * a + next.az * b,
            gx * a + next.gx * b, gy * a + next.gy * b, gz * a + next.gz * b
        )
    }
}
