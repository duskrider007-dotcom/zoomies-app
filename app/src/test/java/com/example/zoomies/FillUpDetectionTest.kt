package com.example.zoomies

import com.example.zoomies.data.diagnostics.Mode06Schedule
import com.example.zoomies.data.fuel.FillUpDetection
import com.example.zoomies.data.fuel.FillUpSuggestion
import com.example.zoomies.data.model.TripPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FillUpDetectionTest {

    private fun point(t: Long, level: Float?, speed: Float = 0f, stale: Boolean = false) = TripPoint(
        timestamp = t,
        speedKmh = speed,
        isDfcoActive = false,
        obdStale = stale,
        fuelLevelPercent = level
    )

    @Test
    fun parkedMedianIgnoresMovingAndStaleReadings() {
        val points = listOf(
            point(0, 20f, speed = 40f),   // moving: ignored
            point(1_000, 40f),
            point(2_000, 42f),
            point(3_000, null),
            point(4_000, 41f),
            point(5_000, 90f, stale = true) // stale: ignored
        )
        assertEquals(41f, FillUpDetection.levelAtTripStart(points)!!, 0.001f)
    }

    @Test
    fun windowsOnlyUseReadingsNearTheStartOrEnd() {
        val points = listOf(
            point(0, 40f),
            point(19_000, 42f),
            point(60_000, 44f),   // outside the 20 s start window
            point(100_000, 50f),
            point(110_000, 52f),  // inside the 30 s end window
            point(121_000, 54f),  // outside it
            point(130_000, 70f)
        )
        assertEquals(40f, FillUpDetection.levelAtTripStart(points)!!, 0.001f)
        assertEquals(52f, FillUpDetection.levelAtTripEnd(points)!!, 0.001f)
    }

    @Test
    fun aBigEnoughRiseBecomesASuggestionWithEstimatedLitres() {
        val suggestion = FillUpDetection.detect(
            previousEndLevel = 30f,
            previousTripEndMs = 1_000L,
            startLevel = 70f,
            thisTripStartMs = 10_000L
        )
        assertNotNull(suggestion)
        assertEquals(55.0 * 0.40, suggestion!!.estimatedLitres, 0.001)
        assertEquals(40f, suggestion.levelAfterPercent - suggestion.levelBeforePercent, 0.001f)
        val fill = FillUpDetection.toFuelFillUp(suggestion)
        assertEquals(22.0, fill.litres!!, 0.001)
        assertEquals(5_500L, fill.timestampMs)
    }

    @Test
    fun noiseAndMissingReadingsDoNotSuggestAFillUp() {
        assertNull(FillUpDetection.detect(30f, 1_000L, 30f + FillUpDetection.MIN_RISE_PERCENT_POINTS - 1f, 10_000L))
        assertNull(FillUpDetection.detect(null, 1_000L, 80f, 10_000L))
        assertNull(FillUpDetection.detect(30f, 1_000L, null, 10_000L))
    }

    @Test
    fun suggestionKeepsTheTripGapForTheConfirmSheet() {
        val suggestion = FillUpSuggestion(
            id = "s", estimatedLitres = 24.0, levelBeforePercent = 25f, levelAfterPercent = 69f,
            previousTripEndMs = 1_000L, thisTripStartMs = 5_000L
        )
        assertEquals(3_000L, suggestion.suggestedTimestampMs)
    }
}

class Mode06ScheduleTest {

    // Pinned to today's local noon so `now - 60_000L` in the tests below can never cross
    // midnight (which made this class fail during the first minute of a day).
    private val now: Long = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 12)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val tripStart = now - 5 * 60 * 1000L

    @Test
    fun runsOncePerCalendarDayWhenWarmAndStopped() {
        assertTrue(Mode06Schedule.shouldRun(now, 0L, coolantC = 80f, speedKmh = 0f, tripStartMs = tripStart))
        // Already ran today → no.
        assertFalse(Mode06Schedule.shouldRun(now, now - 60_000L, coolantC = 80f, speedKmh = 0f, tripStartMs = tripStart))
        // Cold engine → no.
        assertFalse(Mode06Schedule.shouldRun(now, 0L, coolantC = 69.9f, speedKmh = 0f, tripStartMs = tripStart))
        // Unknown coolant → no.
        assertFalse(Mode06Schedule.shouldRun(now, 0L, coolantC = null, speedKmh = 0f, tripStartMs = tripStart))
    }

    @Test
    fun movingIsFineOnlyByTheTwentyMinuteLimit() {
        assertFalse(
            Mode06Schedule.shouldRun(
                now, 0L, coolantC = 80f, speedKmh = 40f,
                tripStartMs = now - 10 * 60 * 1000L
            )
        )
        assertTrue(
            Mode06Schedule.shouldRun(
                now, 0L, coolantC = 80f, speedKmh = 40f,
                tripStartMs = now - Mode06Schedule.FORCE_BY_TRIP_MS - 1
            )
        )
    }

    @Test
    fun aReadFromYesterdayDoesNotBlockToday() {
        val yesterday = now - 26 * 60 * 60 * 1000L
        assertTrue(Mode06Schedule.shouldRun(now, yesterday, coolantC = 80f, speedKmh = 0f, tripStartMs = tripStart))
    }
}
