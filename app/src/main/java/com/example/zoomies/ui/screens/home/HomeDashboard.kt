package com.example.zoomies.ui.screens.home

import com.example.zoomies.data.diagnostics.DiagnosticScanResult
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.hypermiling.EconomyFormat
import com.example.zoomies.data.hypermiling.WeeklyDistance
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.ui.components.StatCell
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/** Home dashboard sections, already formatted as display strings. */
data class HomeDashboard(
    val status: StatusSection,
    val live: List<StatCell>?,
    val lastTrip: LastTripSection?,
    val week: List<StatCell>,
    val fuel: FuelSection?,
    val engine: EngineSection
)

data class StatusSection(val recording: Boolean, val title: String, val subtitle: String)

data class LastTripSection(val tripId: String, val title: String, val cells: List<StatCell>) {
    val lPer100: String get() = cells[0].value
    /** Distance, time and cost on one line; a cost that is not known is left out. */
    val line: String get() = listOfNotNull(
        cells[1].value + " km", cells[2].value, cells[3].value.takeIf { it != "—" }
    ).joinToString(" · ")
}

data class FuelSection(val title: String, val subtitle: String, val sinceFill: String?)

data class EngineSection(
    val codes: String,
    val codesAlert: Boolean,
    val misfires: String?,
    val misfiresAlert: Boolean
)

/**
 * Pure rules for the home dashboard (no Compose/Android types), so every section is
 * unit-testable on the JVM. Unknown values are "—", never a fabricated 0.
 */
object HomeDashboardRules {

    const val MIN_TRIP_KM = 0.5f

    private val titleFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d · h:mm a", Locale.US)
    private val scannedFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
    private val dayFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d", Locale.US)

    /** Most recent trip (by startTime) with at least [MIN_TRIP_KM]; idle sessions don't count. */
    fun lastTrip(history: List<TripSession>): TripSession? =
        history.filter { it.distanceKm >= MIN_TRIP_KM }.maxByOrNull { it.startTime }

    fun build(
        live: Boolean,
        instantLPer100Km: Float = 0f,
        isDfcoActive: Boolean = false,
        fuelFlowKnown: Boolean = false,
        coolantC: Float? = null,
        currentTrip: TripSession? = null,
        history: List<TripSession> = emptyList(),
        tripCost: (TripSession) -> Double? = { null },
        autoTripRecording: Boolean = false,
        currentFill: FuelFillUp? = null,
        scan: DiagnosticScanResult = DiagnosticScanResult(),
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault()
    ): HomeDashboard {
        val recording = currentTrip != null
        val status = if (recording) {
            StatusSection(
                recording = true,
                title = "Recording",
                subtitle = "${formatKm(currentTrip.distanceKm)} km · ${formatDuration(currentTrip, nowMs)}"
            )
        } else {
            StatusSection(
                recording = false,
                title = "Not recording",
                subtitle = if (autoTripRecording) {
                    "Starts automatically when the engine runs"
                } else {
                    "Tap Start when you set off"
                }
            )
        }

        val liveCells = if (live || recording) {
            listOf(
                instantCell(instantLPer100Km, isDfcoActive, fuelFlowKnown),
                StatCell("Trip avg", tripAverageText(currentTrip)),
                coolantCell(coolantC)
            )
        } else null

        val last = lastTrip(history)
        val lastTripSection = last?.let { driveSection(it, tripCost, nowMs, zone) }

        return HomeDashboard(
            status = status,
            live = liveCells,
            lastTrip = lastTripSection,
            week = weekCells(history, tripCost, nowMs, zone),
            fuel = currentFill?.let { fuelSection(it, history, currentTrip, zone) },
            engine = engineSection(scan, last, zone)
        )
    }

    /** The newest drives long enough to count, newest first. */
    fun recentTrips(history: List<TripSession>, count: Int): List<TripSession> =
        history.filter { it.distanceKm >= MIN_TRIP_KM }.sortedByDescending { it.startTime }.take(count)

    fun driveSection(trip: TripSession, tripCost: (TripSession) -> Double?, nowMs: Long, zone: ZoneId) = LastTripSection(
        tripId = trip.id,
        title = formatDate(trip.startTime, zone, titleFormatter),
        cells = listOf(
            StatCell("L/100", tripAverageText(trip)),
            StatCell("km", formatKm(trip.distanceKm), unit = "km"),
            StatCell("Time", formatDuration(trip, nowMs)),
            StatCell("Cost", tripCost(trip)?.let { "$" + format2(it) } ?: "—")
        )
    )

    /** Short date for a small card, such as "Dec 22". */
    fun shortDate(trip: TripSession, zone: ZoneId): String = formatDate(trip.startTime, zone, dayFormatter)

    private fun instantCell(instantLPer100Km: Float, isDfcoActive: Boolean, fuelFlowKnown: Boolean): StatCell = when {
        isDfcoActive -> StatCell("Fuel cut", "0.0")
        !fuelFlowKnown || instantLPer100Km.isNaN() || instantLPer100Km <= 0f ->
            StatCell("L/100 now", "—")
        else -> StatCell("L/100 now", EconomyFormat.lPer100(instantLPer100Km))
    }

    private fun coolantCell(coolantC: Float?): StatCell {
        if (coolantC == null) return StatCell("Coolant", "—")
        val state = EngineHealthRules.coolantState(coolantC)
        return StatCell(
            label = "Coolant",
            value = coolantC.roundToInt().toString(),
            unit = "°",
            alert = state == EngineHealthRules.CoolantState.CAUTION ||
                state == EngineHealthRules.CoolantState.ALERT
        )
    }

    /** Trip average formatted exactly as the Trips list card does, or "—" when unknown. */
    private fun tripAverageText(trip: TripSession?): String {
        if (trip == null || trip.economyDistanceKm <= 0.05f) return "—"
        return EconomyFormat.lPer100(trip.averageLPer100Km, zeroText = "—")
    }

    private fun weekCells(
        history: List<TripSession>,
        tripCost: (TripSession) -> Double?,
        nowMs: Long,
        zone: ZoneId
    ): List<StatCell> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val counted = history.filter { trip ->
            val day = Instant.ofEpochMilli(trip.startTime).atZone(zone).toLocalDate()
            ChronoUnit.DAYS.between(day, today) in 0..6 && trip.distanceKm >= MIN_TRIP_KM
        }
        val totalEconomyKm = counted.sumOf { it.economyDistanceKm.toDouble() }
        val l100 = if (totalEconomyKm <= 0.05) "—" else {
            val avg = (counted.sumOf { it.fuelConsumedLiters.toDouble() } / totalEconomyKm * 100.0).toFloat()
            EconomyFormat.lPer100(avg, zeroText = "—")
        }
        val knownCosts = counted.mapNotNull { tripCost(it) }
        return listOf(
            StatCell("Distance", WeeklyDistance.totalKm(history, nowMs, zone = zone).toString(), unit = "km"),
            StatCell("Trips", counted.size.toString()),
            StatCell("L/100", l100),
            StatCell("Fuel $", knownCosts.sumOrNull()?.let { "$" + format2(it) } ?: "—")
        )
    }

    private fun fuelSection(
        fill: FuelFillUp,
        history: List<TripSession>,
        currentTrip: TripSession?,
        zone: ZoneId
    ): FuelSection {
        val titleParts = mutableListOf(fill.gradeLabel)
        fill.brand?.takeIf { it.isNotBlank() }?.let { titleParts.add(it) }
        fill.pricePerLitre?.let { titleParts.add("$" + format2(it) + "/L") }

        val subtitleParts = mutableListOf("filled " + formatDate(fill.timestampMs, zone, dayFormatter))
        fill.litres?.let { subtitleParts.add(format2(it) + " L") }
        fill.totalCostCad?.let { subtitleParts.add("$" + format2(it)) }

        val sinceTrips = (history + listOfNotNull(currentTrip).filter { current -> history.none { it.id == current.id } })
            .filter { it.startTime >= fill.timestampMs }
        val sinceFill = if (sinceTrips.isEmpty()) null else {
            val km = sinceTrips.sumOf { it.distanceKm.toDouble() }
            val litres = sinceTrips.sumOf { it.fuelConsumedLiters.toDouble() }
            "Since fill-up: ${format1(km)} km · ${format1(litres)} L used"
        }
        return FuelSection(
            title = titleParts.joinToString(" · "),
            subtitle = subtitleParts.joinToString(" · "),
            sinceFill = sinceFill
        )
    }

    private fun engineSection(scan: DiagnosticScanResult, last: TripSession?, zone: ZoneId): EngineSection {
        val (codes, codesAlert) = when {
            scan.lastScanTimestamp <= 0L -> "Codes: not scanned" to false
            else -> {
                val codeStrings = (scan.storedCodes + scan.pendingCodes + scan.permanentCodes)
                    .map { it.code }
                    .distinct()
                if (!scan.milStatus && codeStrings.isEmpty()) {
                    "No codes · scanned " + formatDate(scan.lastScanTimestamp, zone, scannedFormatter) to false
                } else {
                    val listed = codeStrings.take(3).joinToString(", ")
                    val more = if (codeStrings.size > 3) " +${codeStrings.size - 3} more" else ""
                    val main = if (codeStrings.isEmpty()) {
                        "no codes read"
                    } else {
                        "${codeStrings.size} code(s): $listed$more"
                    }
                    (if (scan.milStatus) "Check engine ON · $main" else main) to true
                }
            }
        }

        val (misfires, misfiresAlert) = misfireLine(last)
        return EngineSection(codes, codesAlert, misfires, misfiresAlert)
    }

    private fun misfireLine(last: TripSession?): Pair<String?, Boolean> {
        if (last == null || last.misfireSupported == false || last.misfireSnapshots.isEmpty()) {
            return null to false
        }
        val increases = last.misfireChanges()
            .mapNotNull { change -> change.changeDuringTrip?.takeIf { it > 0 }?.let { change.cylinder to it } }
            .sortedWith(compareByDescending<Pair<Int, Int>> { it.second }.thenBy { it.first })
        return if (increases.isEmpty()) {
            "Misfires last trip: none" to false
        } else {
            "Misfires last trip: " + increases.joinToString(", ") { (cylinder, delta) -> "cyl $cylinder +$delta" } to true
        }
    }

    private fun formatDate(ms: Long, zone: ZoneId, formatter: DateTimeFormatter): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(formatter)

    private fun formatDuration(trip: TripSession, nowMs: Long): String {
        val seconds = (((trip.endTime ?: nowMs) - trip.startTime) / 1000).coerceAtLeast(0L)
        val totalMinutes = seconds / 60
        return if (totalMinutes < 60) {
            "$totalMinutes min"
        } else {
            "${totalMinutes / 60} h " + (totalMinutes % 60).toString().padStart(2, '0') + " min"
        }
    }

    private fun formatKm(km: Float): String = format1(km.toDouble())

    private fun format1(value: Double): String = String.format(Locale.US, "%.1f", value)

    private fun format2(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun List<Double>.sumOrNull(): Double? = if (isEmpty()) null else sum()
}
