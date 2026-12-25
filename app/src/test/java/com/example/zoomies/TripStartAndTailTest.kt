package com.example.zoomies

import com.example.zoomies.data.hypermiling.TripStartRules
import com.example.zoomies.data.hypermiling.TripTail
import com.example.zoomies.data.model.TripPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Engine-data trip start and parked-tail trimming/coverage rules. */
class TripStartAndTailTest {

    @Test
    fun autoStartNeedsFreshRunningEngineDataAndAutoRecordingOn() {
        // Fresh RPM above the running threshold: start, moving or not.
        assertTrue(TripStartRules.shouldAutoStart(autoTripRecording = true, hasFreshRpm = true, rpm = 300f))
        assertTrue(TripStartRules.shouldAutoStart(autoTripRecording = true, hasFreshRpm = true, rpm = 850f))
        // Key-on/engine-off (RPM 0) and cranking must not start.
        assertFalse(TripStartRules.shouldAutoStart(autoTripRecording = true, hasFreshRpm = true, rpm = 0f))
        assertFalse(TripStartRules.shouldAutoStart(autoTripRecording = true, hasFreshRpm = true, rpm = 299f))
        // No fresh RPM reply is not engine data.
        assertFalse(TripStartRules.shouldAutoStart(autoTripRecording = true, hasFreshRpm = false, rpm = 900f))
        // Manual-only setting never auto-starts.
        assertFalse(TripStartRules.shouldAutoStart(autoTripRecording = false, hasFreshRpm = true, rpm = 900f))
        assertFalse(TripStartRules.isEngineRunning(null))
    }

    private fun point(t: Long, stale: Boolean, speed: Float) = TripPoint(
        timestamp = t,
        speedKmh = speed,
        isDfcoActive = false,
        obdStale = stale
    )

    @Test
    fun parkedTailAfterTheTripEndIsTrimmedButMovingGapsStay() {
        val p0 = point(1_000, stale = false, speed = 50f)
        val p1 = point(2_000, stale = false, speed = 40f)
        val parked1 = point(3_000, stale = true, speed = 0f)
        val parked2 = point(4_000, stale = true, speed = 0f)
        // The trip ended at p1; the two parked rows are the engine-off wait.
        assertEquals(listOf(p0, p1), TripTail.trimParkedTail(listOf(p0, p1, parked1, parked2), endTimeMs = 2_000))

        // A GPS-only row while still moving is inside the trip and must stay.
        val movingGap = point(3_000, stale = true, speed = 35f)
        assertEquals(
            listOf(p0, p1, movingGap),
            TripTail.trimParkedTail(listOf(p0, p1, movingGap), endTimeMs = 3_000)
        )
    }

    @Test
    fun coverageExcludesParkedStaleRows() {
        val fresh = (0 until 4).map { point(it * 1_000L, stale = false, speed = 40f) }
        val movingGap = (4 until 6).map { point(it * 1_000L, stale = true, speed = 30f) }
        val parked = (6 until 10).map { point(it * 1_000L, stale = true, speed = 0f) }
        val (numerator, denominator) = TripTail.coverageRows(fresh + movingGap + parked)
        assertEquals(4, numerator)
        assertEquals("fresh + moving-stale only", 6, denominator)
        assertEquals(4 * 100.0 / 6, TripTail.coveragePercent(fresh + movingGap + parked)!!, 1e-6)
        assertNull(TripTail.coveragePercent(emptyList()))
    }
}
