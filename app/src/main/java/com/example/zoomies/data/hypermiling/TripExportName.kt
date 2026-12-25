package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.TripSession
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Human-readable export names: Zoomies_Trip_<duration>_<date>_<Nth trip that day>.csv,
 * e.g. Zoomies_Trip_24Min_Sep21_2nd.csv or Zoomies_Trip_1h05Min_Sep21_1st.csv.
 */
object TripExportName {

    private val DATE = DateTimeFormatter.ofPattern("MMMd", Locale.US)

    fun forTrip(trip: TripSession, allTrips: List<TripSession>, zone: ZoneId = ZoneId.systemDefault()): String {
        val day = localDate(trip.startTime, zone)
        val sameDay = (allTrips + trip).distinctBy { it.id }
            .filter { localDate(it.startTime, zone) == day }
            .sortedBy { it.startTime }
        val index = sameDay.indexOfFirst { it.id == trip.id } + 1
        return "Zoomies_Trip_${duration(trip.durationSeconds)}_${DATE.format(day)}_${ordinal(index)}.csv"
    }

    fun duration(seconds: Long): String {
        val minutes = maxOf(1L, (seconds + 30) / 60)
        return if (minutes < 60) "${minutes}Min" else "${minutes / 60}h%02dMin".format(minutes % 60)
    }

    fun ordinal(n: Int): String {
        val suffix = if (n % 100 in 11..13) "th" else when (n % 10) {
            1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th"
        }
        return "$n$suffix"
    }

    private fun localDate(epochMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
}
