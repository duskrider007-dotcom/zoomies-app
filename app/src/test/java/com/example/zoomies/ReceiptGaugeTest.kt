package com.example.zoomies

import com.example.zoomies.data.fuel.receipts.ReceiptGauge
import com.example.zoomies.data.model.TripPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Fuel-gauge evidence around a pump time, including the in-trip pay-at-pump stop. */
class ReceiptGaugeTest {

    private fun point(
        timestamp: Long,
        level: Float?,
        speed: Float = 0f,
        stale: Boolean = false
    ) = TripPoint(
        timestamp = timestamp,
        speedKmh = speed,
        isDfcoActive = false,
        fuelLevelPercent = level,
        obdStale = stale
    )

    @Test
    fun inTripStopUsesTheParkedClustersAroundTheEngineOffGap() {
        val points = buildList {
            for (t in listOf(0L, 5_000L, 10_000L, 15_000L, 20_000L)) add(point(t, 20f))
            // Stale rows during the engine-off gap carry no reading.
            for (t in listOf(30_000L, 45_000L, 55_000L)) add(point(t, 99f, stale = true))
            for (t in listOf(80_000L, 85_000L, 90_000L, 95_000L, 100_000L)) add(point(t, 75f))
        }

        val window = ReceiptGauge.around(points, atMs = 30_000L)
        val before = window.before!!
        val after = window.after!!

        assertEquals(20f, before.levelPercent, 0f)
        assertEquals(20_000L, before.atMs)
        assertEquals(75f, after.levelPercent, 0f)
        assertEquals(80_000L, after.atMs)
        assertEquals(30.25, window.riseLitres()!!, 1e-9)
    }

    @Test
    fun fillBetweenTwoConcatenatedTripsUsesTheTripBoundary() {
        val points = buildList {
            for (t in listOf(0L, 10_000L, 20_000L)) add(point(t, 20f))
            for (t in listOf(600_000L, 610_000L, 620_000L)) add(point(t, 72f))
        }

        val window = ReceiptGauge.around(points, atMs = 300_000L)

        assertEquals(20f, window.before!!.levelPercent, 0f)
        assertEquals(72f, window.after!!.levelPercent, 0f)
        assertEquals((72 - 20) / 100.0 * 55.0, window.riseLitres()!!, 1e-9)
    }

    @Test
    fun idlingAfterThePumpStillPicksTheClustersAroundTheGap() {
        // Engine still running for a while after the pump, then off, then the next trip.
        val points = buildList {
            for (t in listOf(0L, 10_000L, 20_000L)) add(point(t, 22f))
            for (t in listOf(600_000L, 610_000L, 620_000L)) add(point(t, 74f))
        }

        val window = ReceiptGauge.around(points, atMs = 0L)

        assertEquals(22f, window.before!!.levelPercent, 0f)
        assertEquals(74f, window.after!!.levelPercent, 0f)
    }

    @Test
    fun movingAndStaleRowsAreIgnored() {
        val points = buildList {
            add(point(0L, 20f))
            add(point(10_000L, 95f, speed = 50f))   // moving: ignored
            add(point(20_000L, 20f))
            add(point(30_000L, 99f, stale = true))   // stale: ignored
            add(point(40_000L, 99f, stale = true))
            add(point(80_000L, 75f))
            add(point(90_000L, 75f))
        }

        val window = ReceiptGauge.around(points, atMs = 30_000L)

        assertEquals(20f, window.before!!.levelPercent, 0f)
        assertEquals(75f, window.after!!.levelPercent, 0f)
    }

    @Test
    fun nothingAfterThePumpLeavesAfterNull() {
        val points = buildList {
            for (t in listOf(0L, 10_000L, 20_000L)) add(point(t, 20f))
        }

        val window = ReceiptGauge.around(points, atMs = 1_000_000L)

        assertEquals(20f, window.before!!.levelPercent, 0f)
        assertNull(window.after)
        assertNull(window.riseLitres())
    }

    @Test
    fun parkedClustersStraddlingThePumpTimeAreUsedWithoutAGap() {
        val points = buildList {
            for (t in listOf(0L, 10_000L, 20_000L)) add(point(t, 30f))
            for (t in listOf(30_000L, 40_000L, 50_000L)) add(point(t, 66f))
        }

        val window = ReceiptGauge.around(points, atMs = 25_000L)

        assertEquals(30f, window.before!!.levelPercent, 0f)
        assertEquals(66f, window.after!!.levelPercent, 0f)
    }

    @Test
    fun emptyPointsGiveAnEmptyWindow() {
        val window = ReceiptGauge.around(emptyList(), atMs = 0L)
        assertNull(window.before)
        assertNull(window.after)
    }
}
