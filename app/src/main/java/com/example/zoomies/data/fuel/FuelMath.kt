package com.example.zoomies.data.fuel

import com.example.zoomies.data.model.TripSession
import java.util.Calendar
import kotlin.math.abs

/**
 * Derived fuel figures: trip cost, cost per 100 km, tank-to-tank accuracy and spend totals.
 *
 * Everything here is pure (no files, no Android) and unit-tested. The "zero-not-fake" rule is
 * applied throughout: a figure that cannot be computed is null, never 0. Prices are CAD.
 */
object FuelMath {

    /** What a trip's fuel cost, and whether only part of the distance had fuel data. */
    data class TripFuelCost(
        /** Litres burned times price per litre; null when either is unknown. */
        val costCad: Double?,
        /** [costCad] spread over the trip's distance; null when the distance is unknown too. */
        val costPer100KmCad: Double?,
        /** True when the app only measured fuel over part of the trip (cost is a lower bound). */
        val partialCoverage: Boolean
    ) {
        val known: Boolean get() = costCad != null
    }

    /**
     * Cost of one trip. Litres come from the trip's own OBD fuel integration, the price from the
     * fuel assigned to it. Missing either side yields null rather than a fabricated zero.
     */
    fun tripCost(trip: TripSession, fuel: TripFuel?): TripFuelCost {
        val litres = trip.fuelConsumedLiters.toDouble().takeIf { it > 0.0 && it.isFinite() }
        val price = fuel?.pricePerLitre?.takeIf { it > 0.0 && it.isFinite() }
        val cost = if (litres != null && price != null) litres * price else null
        val per100 = if (cost != null && trip.distanceKm > 0.05f) {
            cost / trip.distanceKm.toDouble() * 100.0
        } else {
            null
        }
        return TripFuelCost(costCad = cost, costPer100KmCad = per100, partialCoverage = trip.hasPartialFuelCoverage)
    }

    // -+
    // Tank-to-tank
    // -------------------------------------------------------------------------------------

    /**
     * One full-to-full check: the pump put [pumpLitres] in at fill-up B, and the app measured
     * [appLitres] across the trips that started between A and B.
     *
     * [percentError] is (app - pump) / pump * 100: negative means the app reads low (it thinks
     * less fuel was burned than the pump replaced).
     */
    data class TankToTankComparison(
        val fromFillUpId: String,
        val toFillUpId: String,
        val fromMs: Long,
        val toMs: Long,
        val pumpLitres: Double,
        val appLitres: Double,
        val tripCount: Int,
        /** Set when the comparison cannot be trusted; [percentError] is still shown for context. */
        val unreliable: Boolean,
        val unreliableReason: String?
    ) {
        val ratio: Double get() = appLitres / pumpLitres

        val percentError: Double get() = (appLitres - pumpLitres) / pumpLitres * 100.0

        /** Plain-language reading, e.g. "app reads 4.2 % low". */
        val appReadsText: String
            get() = when {
                abs(percentError) < 0.5 -> "app matches the pump"
                percentError < 0 -> "app reads ${oneDecimal(abs(percentError))} % low"
                else -> "app reads ${oneDecimal(percentError)} % high"
            }
    }

    /**
     * Compares each adjacent pair of full fill-ups. A pair is unreliable when no trip was
     * recorded in the window, when any trip has partial fuel coverage, or when the app recorded
     * no fuel at all despite trips existing (a sign the OBD fuel data never arrived).
     */
    fun tankToTank(fillUps: List<FuelFillUp>, trips: List<TripSession>): List<TankToTankComparison> {
        val sorted = fillUps.sortedBy { it.timestampMs }
        if (sorted.size < 2) return emptyList()
        val result = ArrayList<TankToTankComparison>(sorted.size - 1)
        for (index in 0 until sorted.lastIndex) {
            val from = sorted[index]
            val to = sorted[index + 1]
            if (!from.filledToFull || !to.filledToFull) continue
            val pump = to.litres?.takeIf { it > 0.0 && it.isFinite() } ?: continue

            val windowTrips = trips.filter { it.startTime >= from.timestampMs && it.startTime < to.timestampMs }
            val appLitres = windowTrips.sumOf { it.fuelConsumedLiters.toDouble() }
            val partialTrips = windowTrips.count { it.hasPartialFuelCoverage }
            val reason = when {
                windowTrips.isEmpty() -> "no trips recorded in this window"
                partialTrips > 0 -> "$partialTrips trip(s) have partial fuel coverage"
                appLitres <= 0.0 -> "the app recorded no fuel in this window"
                else -> null
            }
            result += TankToTankComparison(
                fromFillUpId = from.id,
                toFillUpId = to.id,
                fromMs = from.timestampMs,
                toMs = to.timestampMs,
                pumpLitres = pump,
                appLitres = appLitres,
                tripCount = windowTrips.size,
                unreliable = reason != null,
                unreliableReason = reason
            )
        }
        return result
    }

    // -------------------------------------------------------------------------------------
    // Totals and report
    // -------------------------------------------------------------------------------------

    /** Average price within one brand or grade group. */
    data class PriceGroup(val label: String, val averagePricePerLitre: Double, val fillUpCount: Int)

    data class FuelTotals(
        val fillUpCount: Int,
        val pricedFillUpCount: Int,
        /** Sum of litres on fill-ups that recorded them; null when none did. */
        val totalLitres: Double?,
        /** Sum of known pump totals; null when no fill-up has both price and litres. */
        val totalSpendCad: Double?,
        /** Spend on fill-ups since Monday 00:00 local; null when none this week. */
        val thisWeekSpendCad: Double?,
        /** Spend on fill-ups since the 1st of this month local; null when none this month. */
        val thisMonthSpendCad: Double?,
        /** Litre-weighted average price per litre; null when no price is known. */
        val averagePricePerLitre: Double?,
        /** Total known fuel spend over total distance of those trips; null when no cost is known. */
        val averageCostPer100KmCad: Double?
    )

    /** Everything the fuel log screen and the get_fuel_log tool show. */
    data class FuelReport(
        val fillUpsNewestFirst: List<FuelFillUp>,
        val comparisonsNewestFirst: List<TankToTankComparison>,
        val totals: FuelTotals,
        val priceByBrand: List<PriceGroup>,
        val priceByGrade: List<PriceGroup>
    )

    /**
     * Builds the whole derived report. [tripFuel] is the store's assignment map and [trips] the
     * trip summaries; both are used only for the cost-per-100 km and tank-to-tank figures.
     */
    fun report(
        fillUps: List<FuelFillUp>,
        tripFuel: Map<String, TripFuel>,
        trips: List<TripSession>,
        nowMs: Long = System.currentTimeMillis()
    ): FuelReport {
        val priced = fillUps.filter { it.pricePerLitre != null && it.pricePerLitre > 0.0 }

        val litresValues = fillUps.mapNotNull { it.litres?.takeIf { value -> value > 0.0 } }
        val totalLitres = if (litresValues.isEmpty()) null else litresValues.sum()

        val costs = priced.mapNotNull { it.totalCostCad }
        val totalSpend = if (costs.isEmpty()) null else costs.sum()

        val weekStart = startOfWeekMs(nowMs)
        val weekEnd = addDays(weekStart, 7)
        val monthStart = startOfMonthMs(nowMs)
        val monthEnd = addMonths(monthStart, 1)

        val averagePrice = weightedAveragePrice(priced)

        var knownCost = 0.0
        var knownDistance = 0.0
        trips.forEach { trip ->
            val tripCost = tripCost(trip, tripFuel[trip.id])
            val cost = tripCost.costCad
            if (cost != null) {
                knownCost += cost
                knownDistance += trip.distanceKm.toDouble()
            }
        }
        val averageCostPer100 = if (knownDistance > 0.05) knownCost / knownDistance * 100.0 else null

        return FuelReport(
            fillUpsNewestFirst = fillUps.sortedByDescending { it.timestampMs },
            comparisonsNewestFirst = tankToTank(fillUps, trips).sortedByDescending { it.toMs },
            totals = FuelTotals(
                fillUpCount = fillUps.size,
                pricedFillUpCount = priced.size,
                totalLitres = totalLitres,
                totalSpendCad = totalSpend,
                thisWeekSpendCad = spendInWindow(priced, weekStart, weekEnd),
                thisMonthSpendCad = spendInWindow(priced, monthStart, monthEnd),
                averagePricePerLitre = averagePrice,
                averageCostPer100KmCad = averageCostPer100
            ),
            priceByBrand = groupPrices(priced) { fill -> fill.brand?.takeIf { it.isNotBlank() } ?: "Unknown brand" },
            priceByGrade = groupPrices(priced) { fill -> fill.gradeLabel }
        )
    }

    private fun spendInWindow(priced: List<FuelFillUp>, startMs: Long, endMs: Long): Double? {
        val inWindow = priced.filter { it.timestampMs >= startMs && it.timestampMs < endMs }
        val costs = inWindow.mapNotNull { it.totalCostCad }
        return if (costs.isEmpty()) null else costs.sum()
    }

    private fun weightedAveragePrice(priced: List<FuelFillUp>): Double? {
        val withLitres = priced.filter { it.litres != null && it.litres > 0.0 }
        if (withLitres.isNotEmpty()) {
            val litres = withLitres.sumOf { it.litres!! }
            return withLitres.sumOf { it.pricePerLitre!! * it.litres!! } / litres
        }
        val prices = priced.map { it.pricePerLitre!! }
        return if (prices.isEmpty()) null else prices.average()
    }

    private fun groupPrices(
        priced: List<FuelFillUp>,
        label: (FuelFillUp) -> String
    ): List<PriceGroup> {
        val grouped = priced.groupBy(label)
        return grouped.map { (key, fills) ->
            PriceGroup(
                label = key,
                averagePricePerLitre = weightedAveragePrice(fills) ?: 0.0,
                fillUpCount = fills.size
            )
        }.filter { it.averagePricePerLitre > 0.0 }.sortedBy { it.label.lowercase() }
    }

    // -------------------------------------------------------------------------------------
    // Calendar helpers (device zone; a week starts Monday, as in Canada)
    // -------------------------------------------------------------------------------------

    private fun startOfWeekMs(nowMs: Long): Long {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = nowMs
        zeroTime(calendar)
        // Calendar.DAY_OF_WEEK: Sunday = 1 … Saturday = 7; map Monday to 0 … Sunday to 6.
        val daysSinceMonday = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7
        calendar.add(Calendar.DAY_OF_YEAR, -daysSinceMonday)
        return calendar.timeInMillis
    }

    private fun startOfMonthMs(nowMs: Long): Long {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = nowMs
        zeroTime(calendar)
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        return calendar.timeInMillis
    }

    private fun addDays(ms: Long, days: Int): Long {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = ms
        calendar.add(Calendar.DAY_OF_YEAR, days)
        return calendar.timeInMillis
    }

    private fun addMonths(ms: Long, months: Int): Long {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = ms
        calendar.add(Calendar.MONTH, months)
        return calendar.timeInMillis
    }

    private fun zeroTime(calendar: Calendar) {
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
    }

    private fun oneDecimal(value: Double): String = String.format(java.util.Locale.US, "%.1f", value)
}
