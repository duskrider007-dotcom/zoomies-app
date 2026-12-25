package com.example.zoomies.data.diagnostics

import java.util.Calendar

/**
 * When to take the once-per-calendar-day full Mode 06 read. Pure, so the rules are unit-tested
 * without an adapter.
 *
 * The read waits until the engine is warm (coolant ≥ 70 °C), prefers a stop or idle so the
 * adapter's exclusive session does not interrupt a pull, but runs anyway by 20 minutes into the
 * trip rather than being missed on a drive that never stops.
 */
object Mode06Schedule {

    const val MIN_COOLANT_C = 70f
    const val STOPPED_MAX_KMH = 3f
    const val FORCE_BY_TRIP_MS = 20 * 60 * 1000L

    fun sameLocalDay(aMs: Long, bMs: Long): Boolean {
        if (aMs <= 0L || bMs <= 0L) return false
        val a = Calendar.getInstance().apply { timeInMillis = aMs }
        val b = Calendar.getInstance().apply { timeInMillis = bMs }
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    }

    /**
     * @param lastDailyReadMs timestamp of the last full daily read (0 when none is known).
     * @param coolantC latest fresh coolant temperature, null when unknown.
     * @param speedKmh latest fresh speed, null when unknown (treated as not stopped).
     */
    fun shouldRun(
        nowMs: Long,
        lastDailyReadMs: Long,
        coolantC: Float?,
        speedKmh: Float?,
        tripStartMs: Long,
        alreadyRanThisTrip: Boolean = false
    ): Boolean {
        if (alreadyRanThisTrip) return false
        if (lastDailyReadMs > 0L && sameLocalDay(nowMs, lastDailyReadMs)) return false
        if (coolantC == null || coolantC < MIN_COOLANT_C) return false
        val stopped = speedKmh != null && speedKmh < STOPPED_MAX_KMH
        val elapsed = nowMs - tripStartMs
        return stopped || elapsed >= FORCE_BY_TRIP_MS
    }
}
