package com.example.zoomies.motion

import com.example.zoomies.data.motion.MotionAverager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MotionAveragerTest {

    private fun feed(averager: MotionAverager, accel: FloatArray, gyro: FloatArray, times: Int = 1) {
        repeat(times) {
            averager.onAccelerometer(accel[0], accel[1], accel[2])
            averager.onGyroscope(gyro[0], gyro[1], gyro[2])
        }
    }

    @Test
    fun averagesAreCorrect() {
        val averager = MotionAverager()
        assertNull(averager.take(1_000L))

        averager.onAccelerometer(1f, 2f, 9f)
        averager.onAccelerometer(3f, 4f, 11f)
        averager.onGyroscope(0.1f, 0.2f, 0.3f)
        averager.onGyroscope(0.3f, 0.4f, 0.5f)

        val frame = averager.take(1_650L)!!
        assertEquals(650L, frame.durationMs)
        assertEquals(2f, frame.ax, 0.0001f)
        assertEquals(3f, frame.ay, 0.0001f)
        assertEquals(10f, frame.az, 0.0001f)
        assertEquals(0.2f, frame.gx, 0.0001f)
        assertEquals(0.3f, frame.gy, 0.0001f)
        assertEquals(0.4f, frame.gz, 0.0001f)
    }

    @Test
    fun firstTakeIsNullAndDoesNotKeepItsSamples() {
        val averager = MotionAverager()
        feed(averager, floatArrayOf(100f, 100f, 100f), floatArrayOf(9f, 9f, 9f))

        assertNull(averager.take(1_000L))

        feed(averager, floatArrayOf(1f, 2f, 3f), floatArrayOf(0.1f, 0.2f, 0.3f))
        val frame = averager.take(1_500L)!!
        assertEquals(1f, frame.ax, 0.0001f)
        assertEquals(0.1f, frame.gx, 0.0001f)
    }

    @Test
    fun missingSensorGivesNullAndNextWindowIsClean() {
        val averager = MotionAverager()
        averager.take(0L)

        // Accelerometer only: a frame needs both sensors.
        averager.onAccelerometer(9f, 9f, 9f)
        assertNull(averager.take(500L))

        // Gyroscope only in the next window.
        averager.onGyroscope(9f, 9f, 9f)
        assertNull(averager.take(1_000L))

        feed(averager, floatArrayOf(1f, 2f, 3f), floatArrayOf(0.1f, 0.2f, 0.3f))
        val frame = averager.take(1_500L)!!
        assertEquals(500L, frame.durationMs)
        assertEquals(1f, frame.ax, 0.0001f)
        assertEquals(0.1f, frame.gx, 0.0001f)
    }

    @Test
    fun gapOverThreeSecondsGivesNull() {
        val averager = MotionAverager()
        averager.take(0L)
        feed(averager, floatArrayOf(1f, 1f, 1f), floatArrayOf(1f, 1f, 1f))

        assertNull(averager.take(3_001L))

        // The window after the gap is measured from the gap's end, and is clean.
        feed(averager, floatArrayOf(2f, 2f, 2f), floatArrayOf(2f, 2f, 2f))
        val frame = averager.take(3_501L)!!
        assertEquals(500L, frame.durationMs)
        assertEquals(2f, frame.ax, 0.0001f)
    }

    @Test
    fun nonFiniteValuesAreIgnored() {
        val averager = MotionAverager()
        averager.take(0L)

        averager.onAccelerometer(Float.NaN, 100f, 100f)
        averager.onGyroscope(0.1f, Float.POSITIVE_INFINITY, 0.3f)
        averager.onAccelerometer(1f, 2f, 3f)
        averager.onGyroscope(0.1f, 0.2f, 0.3f)

        val frame = averager.take(500L)!!
        assertEquals(1f, frame.ax, 0.0001f)
        assertEquals(2f, frame.ay, 0.0001f)
        assertEquals(0.2f, frame.gy, 0.0001f)
    }

    @Test
    fun concurrentWritesFromAnotherThreadDoNotCrash() {
        val averager = MotionAverager()
        averager.take(0L)
        val writer = Thread {
            repeat(5_000) {
                averager.onAccelerometer(1f, 2f, 3f)
                averager.onGyroscope(0.1f, 0.2f, 0.3f)
            }
        }
        writer.start()
        var now = 0L
        while (writer.isAlive) {
            now += 100L
            averager.take(now)
        }
        writer.join()
        feed(averager, floatArrayOf(1f, 2f, 3f), floatArrayOf(0.1f, 0.2f, 0.3f))
        val frame = averager.take(now + 100L)!!
        assertEquals(1f, frame.ax, 0.0001f)
    }

    @Test
    fun resetForgetsTheSpanAndTheSamples() {
        val averager = MotionAverager()
        averager.take(0L)
        feed(averager, floatArrayOf(9f, 9f, 9f), floatArrayOf(9f, 9f, 9f))

        averager.reset()
        assertNull(averager.take(500L))

        feed(averager, floatArrayOf(1f, 1f, 1f), floatArrayOf(1f, 1f, 1f))
        val frame = averager.take(1_000L)!!
        assertEquals(1f, frame.ax, 0.0001f)
    }
}
