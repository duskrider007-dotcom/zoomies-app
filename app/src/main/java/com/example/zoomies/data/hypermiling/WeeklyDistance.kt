package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.TripSession
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Distance per local calendar day for the "Last 7 days" card.
 *
 * The card used to show a made-up "412 km" and hand-drawn bar heights from the design mock. On a
 * data screen that is simply wrong: a fresh install has driven 0 km, and every bar must be the
 * distance actually recorded that day.
 */
object WeeklyDistance {

    /**
     * Distance in km for each of the last [days] days, oldest first, today last. Trips are
     * bucketed by the local date they started on, so a trip that runs past midnight counts on
     * the day it began (the way a driver talks about "yesterday's drive").
     */
    fun dailyKm(
        history: List<TripSession>,
        nowMs: Long,
        days: Int = 7,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<Float> {
        require(days > 0) { "days must be positive" }
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val totals = FloatArray(days)
        history.forEach { trip ->
            val day = Instant.ofEpochMilli(trip.startTime).atZone(zone).toLocalDate()
            val index = days - 1 - ChronoUnit.DAYS.between(day, today)
            if (index in totals.indices) totals[index.toInt()] += trip.distanceKm.coerceAtLeast(0f)
        }
        return totals.asList()
    }

    /** Total km over the window, rounded the way the card shows it. */
    fun totalKm(
        history: List<TripSession>,
        nowMs: Long,
        days: Int = 7,
        zone: ZoneId = ZoneId.systemDefault()
    ): Int = dailyKm(history, nowMs, days, zone).sum().toInt()

    /** One-letter day labels (Mon..Sun) for the same window, oldest first. */
    fun dayLabels(nowMs: Long, days: Int = 7, zone: ZoneId = ZoneId.systemDefault()): List<String> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return (days - 1 downTo 0).map { back ->
            today.minusDays(back.toLong()).dayOfWeek.name.take(1)
        }
    }
}
