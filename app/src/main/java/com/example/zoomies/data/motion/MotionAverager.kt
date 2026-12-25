package com.example.zoomies.data.motion

/**
 * Averages phone motion sensor readings between polling cycles.
 *
 * The sensor thread calls [onAccelerometer] and [onGyroscope] while the polling
 * thread calls [take], so every field is guarded by one lock. Sums are kept in
 * Double so a long window does not lose precision to Float rounding.
 */
class MotionAverager {

    private val lock = Any()

    private var previousTakeMs: Long? = null

    private var accelSumX = 0.0
    private var accelSumY = 0.0
    private var accelSumZ = 0.0
    private var accelCount = 0L

    private var gyroSumX = 0.0
    private var gyroSumY = 0.0
    private var gyroSumZ = 0.0
    private var gyroCount = 0L

    fun onAccelerometer(x: Float, y: Float, z: Float) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        synchronized(lock) {
            accelSumX += x.toDouble()
            accelSumY += y.toDouble()
            accelSumZ += z.toDouble()
            accelCount++
        }
    }

    fun onGyroscope(x: Float, y: Float, z: Float) {
        if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return
        synchronized(lock) {
            gyroSumX += x.toDouble()
            gyroSumY += y.toDouble()
            gyroSumZ += z.toDouble()
            gyroCount++
        }
    }

    /**
     * Averages since the previous call, or null when either sensor sent nothing
     * or nothing is known about the span.
     *
     * The sums are always cleared and [nowMs] always remembered, even on a null
     * result, so one bad window cannot poison the next one.
     */
    fun take(nowMs: Long): MotionFrame? {
        synchronized(lock) {
            val previous = previousTakeMs
            previousTakeMs = nowMs
            val durationMs = if (previous == null) 0L else nowMs - previous

            val frame = if (
                previous != null &&
                accelCount > 0L &&
                gyroCount > 0L &&
                durationMs in 1..MAX_DURATION_MS
            ) {
                MotionFrame(
                    durationMs = durationMs,
                    ax = (accelSumX / accelCount).toFloat(),
                    ay = (accelSumY / accelCount).toFloat(),
                    az = (accelSumZ / accelCount).toFloat(),
                    gx = (gyroSumX / gyroCount).toFloat(),
                    gy = (gyroSumY / gyroCount).toFloat(),
                    gz = (gyroSumZ / gyroCount).toFloat()
                )
            } else {
                null
            }

            accelSumX = 0.0; accelSumY = 0.0; accelSumZ = 0.0; accelCount = 0L
            gyroSumX = 0.0; gyroSumY = 0.0; gyroSumZ = 0.0; gyroCount = 0L
            return frame
        }
    }

    fun reset() {
        synchronized(lock) {
            previousTakeMs = null
            accelSumX = 0.0; accelSumY = 0.0; accelSumZ = 0.0; accelCount = 0L
            gyroSumX = 0.0; gyroSumY = 0.0; gyroSumZ = 0.0; gyroCount = 0L
        }
    }

    private companion object {
        const val MAX_DURATION_MS = 3_000L
    }
}
