package com.example.zoomies

import com.example.zoomies.ui.screens.trips.fuel.formatFillUpDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

/** Filling the sheet from a receipt must not round 1.779 to 1.78. */
class FillUpDecimalFormatTest {

    @Test
    fun keepsThreeDecimalsFromAReceipt() {
        assertEquals("1.779", formatFillUpDecimal(1.779))
        assertEquals("4.385", formatFillUpDecimal(4.385))
    }

    @Test
    fun keepsTwoDecimals() {
        assertEquals("30.15", formatFillUpDecimal(30.15))
    }

    @Test
    fun padsToAtLeastTwoDecimals() {
        assertEquals("1.60", formatFillUpDecimal(1.6))
        assertEquals("2.00", formatFillUpDecimal(2.0))
    }
}
