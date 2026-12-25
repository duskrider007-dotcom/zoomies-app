package com.example.zoomies

import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.data.fuel.receipts.ShellGrades
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mapping of Shell's many pump grade words onto the app's octane grades. */
class ShellGradesTest {

    private fun assertOctane(text: String, octane: Int, grade: FuelGrade) {
        val resolved = ShellGrades.resolve(text)
        assertEquals("resolve(\"$text\")", octane, resolved?.octane)
        assertEquals("resolve(\"$text\")", grade, resolved?.grade)
    }

    @Test
    fun regularNamesAreEightySeven() {
        assertOctane("Bronze", 87, FuelGrade.REGULAR_87)
        assertOctane("REGULAR", 87, FuelGrade.REGULAR_87)
        assertOctane("REGULAR FS", 87, FuelGrade.REGULAR_87)
        assertOctane("Unleaded", 87, FuelGrade.REGULAR_87)
    }

    @Test
    fun silverIsEightyNine() {
        assertOctane("Silver", 89, FuelGrade.MIDGRADE_89)
    }

    @Test
    fun vPowerIsNinetyOne() {
        assertOctane("V-Power", 91, FuelGrade.PREMIUM_91)
        assertOctane("VPOWER", 91, FuelGrade.PREMIUM_91)
        assertOctane("V-Power 91", 91, FuelGrade.PREMIUM_91)
    }

    @Test
    fun printedNinetyThreeWins() {
        assertOctane("VPOWER93", 93, FuelGrade.PREMIUM_93)
        assertOctane("VP93", 93, FuelGrade.PREMIUM_93)
        assertOctane("93", 93, FuelGrade.PREMIUM_93)
    }

    @Test
    fun otherPrintedOctanesUseTheirGrade() {
        assertOctane("94", 94, FuelGrade.PREMIUM_94)
    }

    @Test
    fun dieselResolvesToNothingButIsDiesel() {
        assertNull(ShellGrades.resolve("Diesel"))
        assertTrue(ShellGrades.isDiesel("DIESEL"))
        assertTrue(ShellGrades.isDiesel("V-Power Diesel"))
        assertFalse(ShellGrades.isDiesel("Bronze"))
    }

    @Test
    fun unknownWordsResolveToNull() {
        assertNull(ShellGrades.resolve("FS"))
        assertNull(ShellGrades.resolve("XYZ"))
        assertNull(ShellGrades.resolve(""))
    }
}
