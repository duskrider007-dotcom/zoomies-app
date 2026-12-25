package com.example.zoomies

import com.example.zoomies.data.hypermiling.WeeklyDistance
import com.example.zoomies.data.model.TripSession
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The "Last 7 days" card must show what was actually driven. Before this it showed the design
 * mock's "412 km" and hand-drawn bars, which is the worst kind of bug on a data screen: it looks
 * plausible until the day it happens to be true.
 */
class WeeklyDistanceTest {

    private val zone = ZoneOffset.UTC
    private val now = Instant.parse("2026-11-03T12:00:00Z").toEpochMilli()
    private val today = LocalDate.of(2026, 11, 3)

    private fun trip(startMs: Long, km: Float) =
        TripSession(id = "t$startMs", startTime = startMs, distanceKm = km)

    private fun atNoon(daysAgo: Long): Long =
        today.minusDays(daysAgo).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun noTripsMeansNoDistance() {
        assertEquals(List(7) { 0f }, WeeklyDistance.dailyKm(emptyList(), now, zone = zone))
        assertEquals(0, WeeklyDistance.totalKm(emptyList(), now, zone = zone))
    }

    @Test
    fun bucketsTripsByTheirLocalStartDay() {
        val history = listOf(
            trip(atNoon(0), 4f),
            trip(atNoon(0) + 3_600_000L, 6f), // second trip the same day
            trip(atNoon(1), 12.5f),
            trip(atNoon(6), 2f)
        )
        val perDay = WeeklyDistance.dailyKm(history, now, zone = zone)

        assertEquals(7, perDay.size)
        assertEquals("oldest first, six days ago", 2f, perDay[0], 0.001f)
        assertEquals("yesterday", 12.5f, perDay[5], 0.001f)
        assertEquals("today, both trips", 10f, perDay[6], 0.001f)
        assertEquals(24.5f, WeeklyDistance.totalKm(history, now, zone = zone).toFloat(), 0.5f)
    }

    @Test
    fun tripsOutsideTheWindowAreIgnored() {
        val history = listOf(
            trip(atNoon(7), 100f),  // eight days ago: outside
            trip(atNoon(30), 50f),  // last month
            trip(atNoon(2), 3f)
        )
        val perDay = WeeklyDistance.dailyKm(history, now, zone = zone)
        assertEquals(3f, perDay.sum(), 0.001f)
        assertEquals(3, WeeklyDistance.totalKm(history, now, zone = zone))
    }

    @Test
    fun dayLabelsEndOnToday() {
        val labels = WeeklyDistance.dayLabels(now, zone = zone)
        assertEquals(7, labels.size)
        assertEquals(today.dayOfWeek.name.take(1), labels.last())
        assertEquals(today.minusDays(6).dayOfWeek.name.take(1), labels.first())
    }

    @Test
    fun aTripJustAfterMidnightCountsOnItsOwnDay() {
        val midnight = today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + 60_000L
        val perDay = WeeklyDistance.dailyKm(listOf(trip(midnight, 8f)), now, zone = zone)
        assertEquals(8f, perDay[6], 0.001f)
        assertEquals(0f, perDay[5], 0.001f)
    }
}
