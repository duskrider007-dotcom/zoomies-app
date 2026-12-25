package com.example.zoomies

import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.data.fuel.receipts.GaugeReading
import com.example.zoomies.data.fuel.receipts.GaugeWindow
import com.example.zoomies.data.fuel.receipts.ReceiptDecision
import com.example.zoomies.data.fuel.receipts.ReceiptOutcome
import com.example.zoomies.data.fuel.receipts.ReviewReason
import com.example.zoomies.data.fuel.receipts.ShellReceipt
import com.example.zoomies.data.fuel.receipts.ShellReceiptMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One test per decision rule in [ShellReceiptMatcher]. */
class ShellReceiptMatcherTest {

    private val pumpTime = 1_700_000_000_000L
    private val now = pumpTime + 1_000L

    private fun receipt(
        id: String = "msg-1",
        grade: String = "Bronze",
        litres: Double = 30.15,
        station: String? = "100 HWY 5",
        at: Long = pumpTime
    ) = ShellReceipt(
        messageId = id,
        emailMs = at + 400_000L,
        pumpTimeMs = at,
        gradeText = grade,
        litres = litres,
        pricePerLitre = 1.779,
        totalFuel = 53.64,
        station = station
    )

    private fun gauge(beforeLevel: Float?, afterLevel: Float?, at: Long = pumpTime) = GaugeWindow(
        before = beforeLevel?.let { GaugeReading(it, at - 60_000L) },
        after = afterLevel?.let { GaugeReading(it, at + 60_000L) }
    )

    private fun spentFillUp(
        id: String = "user-1",
        at: Long = pumpTime,
        brand: String? = null,
        note: String? = null,
        filledToFull: Boolean = true
    ) = FuelFillUp(
        id = id,
        timestampMs = at,
        grade = FuelGrade.REGULAR_87,
        octane = 87,
        brand = brand,
        note = note,
        filledToFull = filledToFull
    )

    private fun decide(
        receipt: ShellReceipt = receipt(),
        gauge: GaugeWindow = GaugeWindow(null, null),
        moreGaugeDataExpected: Boolean = false,
        existing: List<FuelFillUp> = emptyList(),
        nowMs: Long = now
    ) = ShellReceiptMatcher.decide(receipt, gauge, moreGaugeDataExpected, existing, nowMs)

    // ---------------------------------------------------------------------------------------
    // AutoSave
    // ---------------------------------------------------------------------------------------

    @Test
    fun matchingRiseAutoSavesAtFullTank() {
        val decision = decide(gauge = gauge(45f, 95f))

        val saved = (decision as ReceiptDecision.AutoSave).fillUp
        assertEquals("shell-msg-1", saved.id)
        assertEquals("Shell", saved.brand)
        assertEquals(30.15, saved.litres!!, 1e-9)
        assertEquals(1.779, saved.pricePerLitre!!, 1e-9)
        assertEquals(FuelGrade.REGULAR_87, saved.grade)
        assertEquals(pumpTime, saved.timestampMs)
        assertTrue(saved.filledToFull)
        assertTrue(saved.note!!.contains("100 HWY 5"))
    }

    @Test
    fun matchingRiseBelowFullIsNotMarkedFull() {
        val decision = decide(gauge = gauge(20f, 70f))

        val saved = (decision as ReceiptDecision.AutoSave).fillUp
        assertFalse(saved.filledToFull)
    }

    @Test
    fun smallTopUpWithAMatchingRiseIsAutoSaved() {
        val decision = decide(receipt(litres = 4.385, grade = "VP93"), gauge(20f, 24.5f))

        assertTrue(decision is ReceiptDecision.AutoSave)
    }

    // ---------------------------------------------------------------------------------------
    // Skips that come before any gauge reasoning
    // ---------------------------------------------------------------------------------------

    @Test
    fun dieselIsSkipped() {
        assertEquals(ReceiptDecision.Skip(ReceiptOutcome.DIESEL), decide(receipt(grade = "Diesel")))
    }

    @Test
    fun moreThanTheTankIsTooBig() {
        assertEquals(ReceiptDecision.Skip(ReceiptOutcome.TOO_BIG), decide(receipt(litres = 78.487)))
    }

    @Test
    fun alreadyImportedReceiptIsSkipped() {
        val existing = listOf(
            spentFillUp(id = ShellReceiptMatcher.fillUpId("msg-1"), brand = "Shell", note = "Shell receipt")
        )
        assertEquals(ReceiptDecision.Skip(ReceiptOutcome.ALREADY_LOGGED), decide(existing = existing))
    }

    @Test
    fun mergeLeftByAnInterruptedSyncIsNotImportedAgain() {
        // Exactly what a Merge wrote last run: the user's original (non-shell) id, but the
        // receipt's note, pump time and litres. A cancelled sync never recorded the receipt as
        // handled, so rule 3 must still recognise it instead of AutoSaving a duplicate.
        val merged = spentFillUp(
            id = "user-1",
            at = pumpTime,
            brand = "Shell",
            note = "Shell receipt · 100 HWY 5"
        ).copy(litres = 30.15, pricePerLitre = 1.779)

        val decision = decide(gauge = gauge(45f, 95f), existing = listOf(merged))

        assertEquals(ReceiptDecision.Skip(ReceiptOutcome.ALREADY_LOGGED), decision)
    }

    // ---------------------------------------------------------------------------------------
    // Merge into a hand-logged fill-up
    // ---------------------------------------------------------------------------------------

    @Test
    fun mergesIntoAHandLoggedFillUpNearby() {
        val existing = listOf(spentFillUp(at = pumpTime + 40 * 60_000L))

        val merged = (decide(existing = existing) as ReceiptDecision.Merge).fillUp
        assertEquals("user-1", merged.id)
        assertEquals("Shell", merged.brand)
        assertEquals(30.15, merged.litres!!, 1e-9)
        assertEquals("Shell receipt · 100 HWY 5", merged.note)
    }

    @Test
    fun mergesIntoAFillUpInsideTheGaugeGapEvenHoursAway() {
        val existing = listOf(spentFillUp(at = pumpTime + 5 * 3_600_000L))
        val window = GaugeWindow(
            before = GaugeReading(50f, pumpTime - 3_600_000L),
            after = GaugeReading(80f, pumpTime + 7 * 3_600_000L)
        )

        assertTrue(decide(gauge = window, existing = existing) is ReceiptDecision.Merge)
    }

    @Test
    fun keepsTheExistingNoteWhenMerging() {
        val existing = listOf(spentFillUp(note = "manual"))

        val merged = (decide(existing = existing) as ReceiptDecision.Merge).fillUp
        assertEquals("manual · Shell receipt · 100 HWY 5", merged.note)
    }

    @Test
    fun doesNotMergeIntoAnotherBrand() {
        val existing = listOf(spentFillUp(at = pumpTime + 40 * 60_000L, brand = "Petro-Canada"))

        val decision = decide(existing = existing)
        assertEquals(ReviewReason.NO_GAUGE_DATA, (decision as ReceiptDecision.Review).pending.reason)
    }

    @Test
    fun doesNotMergeIntoAnotherReceiptsFillUp() {
        val existing = listOf(
            spentFillUp(
                id = ShellReceiptMatcher.fillUpId("other"),
                at = pumpTime + 40 * 60_000L,
                brand = "Shell",
                note = "Shell receipt"
            )
        )

        val decision = decide(existing = existing)
        assertTrue(decision is ReceiptDecision.Review)
    }

    // ---------------------------------------------------------------------------------------
    // Gauge-based reviews
    // ---------------------------------------------------------------------------------------

    @Test
    fun unknownGradeGoesToReview() {
        val pending = (decide(receipt(grade = "XYZ"), gauge(20f, 70f)) as ReceiptDecision.Review).pending

        assertEquals(ReviewReason.UNKNOWN_GRADE, pending.reason)
        assertEquals(27.5, pending.gaugeRiseLitres!!, 1e-9)
        assertFalse(pending.filledToFull)
    }

    @Test
    fun tinyRiseDidNotRise() {
        val pending = (decide(gauge = gauge(20f, 22f)) as ReceiptDecision.Review).pending

        assertEquals(ReviewReason.GAUGE_DID_NOT_RISE, pending.reason)
        assertEquals(1.1, pending.gaugeRiseLitres!!, 1e-6)
    }

    @Test
    fun partialRiseIsAMismatch() {
        val pending = (decide(gauge = gauge(20f, 38.18f)) as ReceiptDecision.Review).pending

        assertEquals(ReviewReason.GAUGE_MISMATCH, pending.reason)
    }

    @Test
    fun missingAfterReadingWaitsForTheRecorder() {
        val decision = decide(gauge = GaugeWindow(GaugeReading(50f, pumpTime - 60_000L), null), moreGaugeDataExpected = true)
        assertEquals(ReceiptDecision.Wait, decision)
    }

    @Test
    fun missingAfterReadingGivesUpAfterAWeek() {
        val decision = decide(
            gauge = GaugeWindow(GaugeReading(50f, pumpTime - 60_000L), null),
            moreGaugeDataExpected = true,
            nowMs = pumpTime + 8 * 24 * 3_600_000L
        )

        val pending = (decision as ReceiptDecision.Review).pending
        assertEquals(ReviewReason.NO_GAUGE_DATA, pending.reason)
        assertTrue(pending.filledToFull)
    }

    @Test
    fun noGaugeDataWhenNothingMoreIsExpected() {
        val pending = (decide(moreGaugeDataExpected = false) as ReceiptDecision.Review).pending
        assertEquals(ReviewReason.NO_GAUGE_DATA, pending.reason)
    }

    // ---------------------------------------------------------------------------------------
    // toFillUp
    // ---------------------------------------------------------------------------------------

    @Test
    fun toFillUpUsesTheReceiptValuesAndStation() {
        val fillUp = ShellReceiptMatcher.toFillUp(receipt(grade = "VP93"), filledToFull = true)

        assertEquals("shell-msg-1", fillUp.id)
        assertEquals(FuelGrade.PREMIUM_93, fillUp.grade)
        assertEquals(93, fillUp.octane)
        assertEquals("Shell receipt · 100 HWY 5", fillUp.note)
    }

    @Test
    fun toFillUpNotesAnUnrecognisedGradeAndUsesThePlaceholder() {
        val fillUp = ShellReceiptMatcher.toFillUp(receipt(grade = "XYZ", station = null), filledToFull = false)

        assertEquals(FuelGrade.REGULAR_87, fillUp.grade)
        assertEquals(87, fillUp.octane)
        assertEquals("Shell receipt · grade \"XYZ\"", fillUp.note)
    }

    @Test
    fun pendingCarriesTheReceiptForTheReviewSheet() {
        val decision = decide(receipt(grade = "XYZ"))
        val pending = (decision as ReceiptDecision.Review).pending
        assertEquals("msg-1", pending.receipt.messageId)
    }
}
