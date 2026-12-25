package com.example.zoomies

import com.example.zoomies.data.fuel.FuelSource
import com.example.zoomies.ui.screens.trips.fuel.FuelFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * The trip-detail fuel source label. AUTO must read the originating fill-up's own timestamp, not
 * the assignment's updatedAtMs (which is later when a fill-up was logged after the fact).
 */
class FuelFormatTest {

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

    @Test
    fun autoLabelUsesTheFillUpsOwnTimestamp() {
        val fillUpAt = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2026, Calendar.OCTOBER, 22, 8, 10, 0)
        }.timeInMillis

        assertEquals(
            "auto · from fill-up Oct 22, 8:10 AM",
            FuelFormat.sourceLabel(FuelSource.AUTO, fillUpAt)
        )
    }

    @Test
    fun autoLabelSaysWhenTheFillUpWasDeleted() {
        assertEquals(
            "auto · from a deleted fill-up",
            FuelFormat.sourceLabel(FuelSource.AUTO, null)
        )
    }

    @Test
    fun manualLabelIgnoresAnyFillUpTime() {
        assertEquals("set manually", FuelFormat.sourceLabel(FuelSource.MANUAL, 123_456L))
        assertEquals("set manually", FuelFormat.sourceLabel(FuelSource.MANUAL, null))
    }
}
