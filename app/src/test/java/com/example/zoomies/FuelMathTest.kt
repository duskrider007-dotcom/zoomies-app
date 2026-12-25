package com.example.zoomies

import com.example.zoomies.data.fuel.FuelAssignment
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.data.fuel.FuelMath
import com.example.zoomies.data.fuel.FuelSource
import com.example.zoomies.data.fuel.FuelTripStart
import com.example.zoomies.data.fuel.TripFuel
import com.example.zoomies.data.model.TripSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * Derived fuel figures. "Zero-not-fake": every unknown case asserts null, not 0.
 * Calendar-based week/month boundaries are pinned by running in UTC.
 */
class FuelMathTest {

    private lateinit var originalZone: TimeZone

    @Before
    fun useUtc() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreZone() {
        TimeZone.setDefault(originalZone)
    }

    private fun utc(year: Int, month0: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month0, day, hour, 0, 0)
        }.timeInMillis

    private fun fill(
        id: String,
        at: Long,
        price: Double? = 1.80,
        litres: Double? = 40.0,
        brand: String = "Shell",
        grade: FuelGrade = FuelGrade.REGULAR_87,
        full: Boolean = true
    ) = FuelFillUp(
        id = id,
        timestampMs = at,
        grade = grade,
        octane = grade.octane ?: 87,
        brand = brand,
        pricePerLitre = price,
        litres = litres,
        filledToFull = full
    )

    private fun trip(
        id: String,
        start: Long = 0,
        distanceKm: Float = 100f,
        litres: Float = 7.5f,
        fuelKnownDistanceKm: Float? = null
    ) = TripSession(
        id = id,
        startTime = start,
        endTime = start + 600_000L,
        distanceKm = distanceKm,
        fuelConsumedLiters = litres,
        fuelKnownDistanceKm = fuelKnownDistanceKm
    )

    private fun fuel(price: Double?, grade: FuelGrade = FuelGrade.PREMIUM_91) = TripFuel(
        tripId = "t",
        grade = grade,
        octane = grade.octane ?: 91,
        brand = "Shell",
        pricePerLitre = price,
        source = FuelSource.AUTO,
        updatedAtMs = 0
    )

    // -------------------------------------------------------------------------------------
    // Trip cost
    // -------------------------------------------------------------------------------------

    @Test
    fun tripCostIsLitresTimesPriceAndPer100KmUsesTheTripDistance() {
        val cost = FuelMath.tripCost(trip("t", distanceKm = 100f, litres = 7.5f), fuel(2.0))
        assertEquals(15.0, cost.costCad!!, 0.0001)
        assertEquals(15.0, cost.costPer100KmCad!!, 0.0001)
    }

    @Test
    fun missingPriceOrLitresYieldsNullRatherThanZero() {
        assertNull(FuelMath.tripCost(trip("t"), fuel(null)).costCad)
        assertNull(FuelMath.tripCost(trip("t"), null).costCad)
        assertNull("a trip with no measured fuel has no cost", FuelMath.tripCost(trip("t", litres = 0f), fuel(2.0)).costCad)
    }

    @Test
    fun partialFuelCoverageIsFlaggedAndDoesNotFakeAFullTripCost() {
        val partialTrip = trip("t", distanceKm = 100f, litres = 3f, fuelKnownDistanceKm = 50f)
        val cost = FuelMath.tripCost(partialTrip, fuel(2.0))
        assertTrue(cost.partialCoverage)
        assertEquals(6.0, cost.costCad!!, 0.0001)
        // Cost per 100 km is over the trip's real distance, which is a lower bound here.
        assertEquals(6.0, cost.costPer100KmCad!!, 0.0001)
    }

    // -------------------------------------------------------------------------------------
    // Tank-to-tank
    // -------------------------------------------------------------------------------------

    @Test
    fun tankToTankComparesPumpLitresWithTheAppMeasurement() {
        val fills = listOf(fill("a", 0), fill("b", 1_000, litres = 35.0))
        val trips = listOf(trip("t", start = 500, litres = 30f, distanceKm = 300f))

        val check = FuelMath.tankToTank(fills, trips).single()
        assertEquals(35.0, check.pumpLitres, 0.0001)
        assertEquals(30.0, check.appLitres, 0.0001)
        assertEquals(30.0 / 35.0, check.ratio, 0.0001)
        assertEquals((30.0 - 35.0) / 35.0 * 100.0, check.percentError, 0.0001)
        assertTrue(check.appReadsText.contains("low"))
        assertEquals(1, check.tripCount)
        assertTrue(!check.unreliable)
    }

    @Test
    fun tankToTankSkipsPartialFillsAndNeedsTwoFullFills() {
        val onlyOne = listOf(fill("a", 0), fill("b", 1_000, full = false))
        assertTrue(FuelMath.tankToTank(onlyOne, emptyList()).isEmpty())
        assertTrue(FuelMath.tankToTank(listOf(fill("a", 0)), emptyList()).isEmpty())
    }

    @Test
    fun tankToTankIsFlaggedUnreliableWithNoTripsOrPartialCoverage() {
        val fills = listOf(fill("a", 0), fill("b", 1_000, litres = 35.0))

        val noTrips = FuelMath.tankToTank(fills, emptyList()).single()
        assertTrue(noTrips.unreliable)
        assertNotNull(noTrips.unreliableReason)

        val partial = FuelMath.tankToTank(
            fills,
            listOf(trip("t", start = 500, litres = 20f, distanceKm = 100f, fuelKnownDistanceKm = 50f))
        ).single()
        assertTrue(partial.unreliable)
        assertTrue(partial.unreliableReason!!.contains("partial"))
    }

    // -------------------------------------------------------------------------------------
    // Totals and report
    // -------------------------------------------------------------------------------------

    @Test
    fun weeklyMonthlyAndAllTimeTotalsUseTheDeviceCalendar() {
        val now = utc(2026, Calendar.OCTOBER, 22) // Thursday
        val fills = listOf(
            fill("sep", utc(2026, Calendar.SEPTEMBER, 15), price = 1.50, litres = 40.0),
            fill("oct-early", utc(2026, Calendar.OCTOBER, 5), price = 1.60, litres = 50.0),
            fill("this-week", utc(2026, Calendar.OCTOBER, 20), price = 1.80, litres = 30.0)
        )
        val report = FuelMath.report(fills, emptyMap(), emptyList(), now)
        val totals = report.totals

        assertEquals(194.0, totals.totalSpendCad!!, 0.0001)
        assertEquals(120.0, totals.totalLitres!!, 0.0001)
        assertEquals(54.0, totals.thisWeekSpendCad!!, 0.0001)
        assertEquals(134.0, totals.thisMonthSpendCad!!, 0.0001)
        assertEquals(194.0 / 120.0, totals.averagePricePerLitre!!, 0.0001)
        assertEquals(3, totals.fillUpCount)
        assertEquals(3, totals.pricedFillUpCount)
    }

    @Test
    fun totalsAreNullWhenNothingIsKnown() {
        val report = FuelMath.report(
            listOf(fill("a", 100, price = null, litres = null)),
            emptyMap(),
            emptyList(),
            utc(2026, Calendar.OCTOBER, 22)
        )
        assertNull(report.totals.totalSpendCad)
        assertNull(report.totals.totalLitres)
        assertNull(report.totals.averagePricePerLitre)
        assertNull(report.totals.thisWeekSpendCad)
        assertEquals(0, report.totals.pricedFillUpCount)
    }

    @Test
    fun averagePriceIsGroupedByBrandAndGradeAndAverageCostUsesAssignedFuel() {
        val now = utc(2026, Calendar.OCTOBER, 22)
        val fills = listOf(
            fill("a", utc(2026, Calendar.SEPTEMBER, 15), price = 1.50, litres = 40.0, brand = "Shell"),
            fill("b", utc(2026, Calendar.OCTOBER, 5), price = 1.60, litres = 50.0, brand = "Esso"),
            fill("c", utc(2026, Calendar.OCTOBER, 20), price = 1.80, litres = 30.0, brand = "Shell")
        )
        val trackedTrip = trip("t", start = 500, distanceKm = 200f, litres = 12f)
        val tripFuel = mapOf("t" to fuel(1.8))
        val report = FuelMath.report(fills, tripFuel, listOf(trackedTrip), now)

        val shell = report.priceByBrand.single { it.label == "Shell" }
        assertEquals((1.50 * 40 + 1.80 * 30) / 70.0, shell.averagePricePerLitre, 0.0001)
        assertEquals(2, shell.fillUpCount)

        val grades = report.priceByGrade
        assertEquals(1, grades.size)
        assertEquals(1.6166666667, grades.single().averagePricePerLitre, 0.001)

        // 12 L at $1.80 over 200 km = $21.60 -> $10.80 per 100 km.
        assertEquals(10.80, report.totals.averageCostPer100KmCad!!, 0.0001)
    }

    @Test
    fun reportListsTheNewestFillUpFirstAndComparisonsNewestFirst() {
        val fills = listOf(fill("a", 0), fill("b", 1_000, litres = 35.0), fill("c", 2_000, litres = 35.0))
        val trips = listOf(trip("t1", start = 500), trip("t2", start = 1_500))
        val report = FuelMath.report(fills, emptyMap(), trips, 3_000)

        assertEquals(listOf("c", "b", "a"), report.fillUpsNewestFirst.map { it.id })
        assertEquals(2, report.comparisonsNewestFirst.size)
        assertEquals("c", report.comparisonsNewestFirst.first().toFillUpId)
    }

}
