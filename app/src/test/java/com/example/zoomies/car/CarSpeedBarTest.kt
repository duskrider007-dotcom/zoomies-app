package com.example.zoomies.car

import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.SpeedZone
import com.example.zoomies.data.roads.RoadLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarSpeedBarTest {

    private fun bar(limit: Int) = SpeedBar(limit, posted = true, bestLowKmh = null, bestHighKmh = null)

    @Test
    fun theLimitIsTheMiddleAndTheBarReachesTwentyEitherSide() {
        val highway = bar(100)
        assertEquals(80, highway.lowKmh)
        assertEquals(120, highway.highKmh)
        assertEquals(0.5f, highway.fraction(100f), 0.0001f)
        assertEquals(0.25f, highway.fraction(90f), 0.0001f)
        // Never below standstill.
        assertEquals(0, bar(10).lowKmh)
        assertEquals(40, bar(10).highKmh)
    }

    @Test
    fun speedsOffTheBarStopAtItsEnds() {
        val highway = bar(100)
        assertEquals(0f, highway.fraction(55f), 0f)
        assertEquals(1f, highway.fraction(131f), 0f)
        assertEquals(listOf(-1, 0, 0, 0, 1), listOf(79f, 80f, 100f, 120f, 121f).map(highway::side))
    }

    @Test
    fun comesFromTheRoadAndTheCoach() {
        val coach = CoachState(road = RoadLimit(60, posted = false), best = SpeedZone(51.4f, 60f), timestampMs = 1_000L)
        assertEquals(SpeedBar(60, posted = false, bestLowKmh = 51, bestHighKmh = 60), speedBar(coach, 1_000L))
        assertNull(speedBar(coach, 1_000L + COACH_FRESH_MS + 1))
        assertNull(speedBar(coach.copy(road = null), 1_000L))
        assertNull(speedBar(coach.copy(best = null), 1_000L)!!.bestLowKmh)
    }

    @Test
    fun labelsGiveWayInOrderOfImportance() {
        // The second wants the first one's spot, the third is clear, the fourth is pushed in from the edge.
        assertEquals(
            listOf(100f, null, 50f, 190f),
            placeLabels(listOf(100f, 105f, 50f, 200f), listOf(20f, 20f, 20f, 20f), 0f, 200f, 6f)
        )
        // Exactly the gap apart is far enough.
        assertEquals(listOf(100f, 126f), placeLabels(listOf(100f, 126f), listOf(20f, 20f), 0f, 200f, 6f))
        assertEquals(listOf<Float?>(null), placeLabels(listOf(10f), listOf(50f), 0f, 40f, 6f))
    }
}
