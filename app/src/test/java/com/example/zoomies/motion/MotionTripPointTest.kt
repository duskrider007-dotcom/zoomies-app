package com.example.zoomies.motion

import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.motion.MotionFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MotionTripPointTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val motion = MotionFrame(
        durationMs = 1_000L,
        ax = 1.23456f, ay = -2.34567f, az = 9.81234f,
        gx = 0.123456f, gy = -0.0123456f, gz = 0.000001f
    )

    @Test
    fun motionAndSlopeSurviveJsonRoundTripWithinRounding() {
        val point = TripPoint(
            timestamp = 1_000L,
            speedKmh = 50f,
            isDfcoActive = false,
            motionSlopePercent = 2.345f,
            motion = motion
        )
        val json = TripSession(id = "motion", points = listOf(point)).toJsonString()

        assertTrue(json.contains("\"mslp\""))
        assertTrue(json.contains("\"imu\""))

        val parsed = TripSession.fromJsonString(json)!!
        val roundTripped = parsed.points.single()
        assertEquals(2.345f, roundTripped.motionSlopePercent!!, 0.0001f)
        val frame = roundTripped.motion!!
        assertEquals(1_000L, frame.durationMs)
        // Accelerations are stored to 3 decimals, turn rates to 5.
        assertEquals(1.235f, frame.ax, 0.0001f)
        assertEquals(-2.346f, frame.ay, 0.0001f)
        assertEquals(9.812f, frame.az, 0.0001f)
        assertEquals(0.12346f, frame.gx, 0.00001f)
        assertEquals(-0.01235f, frame.gy, 0.00001f)
        assertEquals(0f, frame.gz, 0.00001f)
    }

    @Test
    fun pointsWithoutMotionWriteNeitherKeyAndReadBackNull() {
        val point = TripPoint(timestamp = 1_000L, speedKmh = 50f, isDfcoActive = false)
        val json = TripSession(id = "plain", points = listOf(point)).toJsonString()

        assertFalse(json.contains("\"mslp\""))
        assertFalse(json.contains("\"imu\""))

        val parsed = TripSession.fromJsonString(json)!!
        assertNull(parsed.points.single().motionSlopePercent)
        assertNull(parsed.points.single().motion)
    }

    @Test
    fun malformedImuLoadsAsNullWithoutLosingThePoint() {
        val json = """
            {"id":"bad-imu","title":"Bad IMU","startTime":1000,"endTime":4000,
             "points":[
               {"t":1000,"spd":50,"dfco":false,"mslp":1.5,"imu":[1000,1.0]},
               {"t":2000,"spd":55,"dfco":false,"imu":"nope"},
               {"t":3000,"spd":60,"dfco":false,"imu":[1000,"x",0,0,0,0,0]}
             ]}
        """.trimIndent()

        val parsed = TripSession.fromJsonString(json)
        assertNotNull(parsed)
        assertEquals(3, parsed!!.points.size)
        assertEquals(1.5f, parsed.points[0].motionSlopePercent!!, 0.0001f)
        parsed.points.forEach { assertNull(it.motion) }
        assertEquals(55f, parsed.points[1].speedKmh, 0.0001f)
    }

    @Test
    fun recorderJoinsFramesUntilAPointIsWrittenAndAGapClearsThem() {
        val recorder = TripRecorder(tmp.newFolder("trips"), tmp.newFolder("exports"))
        recorder.startTrip()
        val base = 1_000_000L

        fun sample(t: Long, frame: MotionFrame?, slope: Float? = null) = TelemetrySample(
            timestampMs = base + t,
            obdSpeedKmh = 50f,
            fuelFlowLph = 3.6f,
            rpm = 2_000f,
            motion = frame,
            motionSlopePercent = slope
        )

        fun frame(ax: Float) = MotionFrame(650L, ax, 0f, 9.8f, 0f, 0f, 0f)

        recorder.recordSample(sample(0L, frame(1f), slope = 1f))       // first point: frame(1)
        recorder.recordSample(sample(650L, frame(3f), slope = 2f))     // not due: pending
        recorder.recordSample(sample(1_300L, frame(5f), slope = 3f))   // point: frames 3 and 5 joined
        recorder.recordSample(sample(1_950L, null))                    // gap clears pending
        recorder.recordSample(sample(2_600L, frame(7f), slope = 5f))   // point: frame(7) alone

        val trip = recorder.finishTrip()!!
        assertEquals(3, trip.points.size)

        assertEquals(1_300L, trip.points[1].motion!!.durationMs)
        assertEquals(4f, trip.points[1].motion!!.ax, 0.0001f)
        assertEquals(3f, trip.points[1].motionSlopePercent!!, 0.0001f)

        assertEquals(650L, trip.points[2].motion!!.durationMs)
        assertEquals(7f, trip.points[2].motion!!.ax, 0.0001f)
        assertEquals(5f, trip.points[2].motionSlopePercent!!, 0.0001f)
    }
}
