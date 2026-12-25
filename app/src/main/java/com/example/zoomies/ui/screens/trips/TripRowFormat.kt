package com.example.zoomies.ui.screens.trips

import java.util.Locale

/**
 * Line-2 text for a compact trip-history row: "{km} km · {duration} · ${cost} · fuel cut {dfco}".
 * Only known parts are joined; an unknown cost is omitted and the fuel-cut part is omitted
 * when its time is 0. Pure so it can be unit-tested on the JVM.
 */
internal object TripRowFormat {

    fun line2(distanceKm: Float, durationSeconds: Long, costCad: Double?, dfcoSeconds: Long): String {
        val parts = mutableListOf<String>()
        parts.add("%.1f km".format(Locale.US, distanceKm))
        parts.add(durationText(durationSeconds))
        costCad?.takeIf { it.isFinite() }?.let { parts.add("$" + "%.2f".format(Locale.US, it)) }
        if (dfcoSeconds > 0) parts.add("fuel cut " + dfcoText(dfcoSeconds))
        return parts.joinToString(" · ")
    }

    /** Same duration wording the trip list has always used ("52m", "1h 5m"). */
    internal fun durationText(durationSeconds: Long): String {
        val mins = (durationSeconds / 60).toInt()
        return if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
    }

    /** Same fuel-cut wording the trip list has always used ("45s", "6m 40s"). */
    internal fun dfcoText(dfcoSeconds: Long): String =
        if (dfcoSeconds >= 60) "${dfcoSeconds / 60}m ${dfcoSeconds % 60}s" else "${dfcoSeconds}s"
}
