package com.example.zoomies.data.fuel.receipts

import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import kotlin.math.abs

/** What happened to one receipt in a sync. Persisted by [ShellReceiptStore]. */
enum class ReceiptOutcome {
    AUTO_SAVED,
    MERGED,
    ADDED,
    SKIPPED_BY_USER,
    NOT_FUEL,
    TOO_BIG,
    DIESEL,
    ALREADY_LOGGED,
    UNREADABLE
}

/** Why a parsed receipt is waiting for the owner's decision. */
enum class ReviewReason { NO_GAUGE_DATA, GAUGE_DID_NOT_RISE, GAUGE_MISMATCH, UNKNOWN_GRADE }

/** A receipt in the review list, with whatever the gauge showed. */
data class PendingShellReceipt(
    val receipt: ShellReceipt,
    val reason: ReviewReason,
    /** What the gauge showed, for the review text; null when unknown. */
    val gaugeRiseLitres: Double?,
    val filledToFull: Boolean
)

sealed interface ReceiptDecision {
    data class AutoSave(val fillUp: FuelFillUp) : ReceiptDecision

    /** Receipt values written into an existing, hand-logged fill-up (keeps its id). */
    data class Merge(val fillUp: FuelFillUp) : ReceiptDecision

    data class Review(val pending: PendingShellReceipt) : ReceiptDecision

    data class Skip(val outcome: ReceiptOutcome) : ReceiptDecision

    /** Gauge readings after the fill aren't recorded yet; try again on a later sync. */
    data object Wait : ReceiptDecision
}

/**
 * Decides what a parsed receipt should become, given the fuel gauge around its pump time and the
 * fill-ups already in the log. Pure: the sync only performs the decision.
 *
 * Order matters. A receipt that duplicates one already imported is skipped before anything else;
 * a receipt can fill in a hand-logged fill-up (merge) even when its grade is not recognised; and a
 * missing "after" gauge reading is waited on for up to a week, because the trip recorder may not
 * have finished the trip that contains the fill.
 */
object ShellReceiptMatcher {

    const val MAX_LITRES = 60.0                 // same limit as FillUpSheet; tank is 55 L
    const val MERGE_WINDOW_MS = 90 * 60_000L
    const val WAIT_MAX_MS = 7 * 24 * 3_600_000L
    const val FULL_LEVEL_PERCENT = 90f
    const val ID_PREFIX = "shell-"

    /** How far the gauge may be from the receipt's litres and still count as the same fill. */
    private const val MATCH_SLACK_LITRES = 8.0

    fun fillUpId(messageId: String): String = ID_PREFIX + messageId

    fun decide(
        receipt: ShellReceipt,
        gauge: GaugeWindow,
        moreGaugeDataExpected: Boolean,
        existing: List<FuelFillUp>,
        nowMs: Long
    ): ReceiptDecision {
        // 1. Diesel is never a gasoline fill-up for this car.
        if (ShellGrades.isDiesel(receipt.gradeText)) return ReceiptDecision.Skip(ReceiptOutcome.DIESEL)

        // 2. More than the tank can hold: a data error, or a receipt for another vehicle.
        if (receipt.litres > MAX_LITRES) return ReceiptDecision.Skip(ReceiptOutcome.TOO_BIG)

        // 3. Already imported by an earlier sync. That is either the receipt's own fill-up, or a
        // hand-logged fill-up an earlier run merged into. A merge keeps the original id and gains
        // the receipt's note/time/litres, so without this second check a sync interrupted between
        // the import and ShellReceiptStore.applySync would import a duplicate shell-<id> fill-up.
        if (existing.any {
                it.id == fillUpId(receipt.messageId) ||
                    (it.note?.contains("Shell receipt") == true &&
                        it.timestampMs == receipt.pumpTimeMs &&
                        it.litres == receipt.litres)
            }
        ) {
            return ReceiptDecision.Skip(ReceiptOutcome.ALREADY_LOGGED)
        }

        // 4. Complete a hand-logged fill-up at the same stop instead of adding a duplicate.
        val mergeCandidate = mergeCandidate(receipt, gauge, existing)
        if (mergeCandidate != null) {
            val generated = toFillUp(receipt, mergeCandidate.filledToFull)
            return ReceiptDecision.Merge(
                generated.copy(
                    id = mergeCandidate.id,
                    note = mergeCandidate.note?.let { "$it · " }.orEmpty() + generated.note.orEmpty()
                )
            )
        }

        val filledToFull = gauge.after?.let { it.levelPercent >= FULL_LEVEL_PERCENT } ?: true

        // 5. Without a known grade the fill-up still gets logged, but the owner must pick the grade.
        if (ShellGrades.resolve(receipt.gradeText) == null) {
            return ReceiptDecision.Review(
                PendingShellReceipt(receipt, ReviewReason.UNKNOWN_GRADE, gauge.riseLitres(), filledToFull)
            )
        }

        // 6. With both gauge sides, the rise has to be roughly the litres on the receipt.
        val rise = gauge.riseLitres()
        if (rise != null) {
            val litres = receipt.litres
            val lowerMatch = maxOf(0.5 * litres, litres - MATCH_SLACK_LITRES)
            if (rise >= lowerMatch && rise <= litres + MATCH_SLACK_LITRES) {
                return ReceiptDecision.AutoSave(toFillUp(receipt, filledToFull))
            }
            val reason = if (rise < maxOf(2.0, 0.25 * litres)) {
                ReviewReason.GAUGE_DID_NOT_RISE
            } else {
                ReviewReason.GAUGE_MISMATCH
            }
            return ReceiptDecision.Review(PendingShellReceipt(receipt, reason, rise, filledToFull))
        }

        // 7. The "after" reading may still be on its way while the recorder finishes the trip.
        if (gauge.after == null && moreGaugeDataExpected && nowMs - receipt.pumpTimeMs < WAIT_MAX_MS) {
            return ReceiptDecision.Wait
        }

        // 8. No usable gauge evidence (or too old to keep waiting).
        return ReceiptDecision.Review(
            PendingShellReceipt(receipt, ReviewReason.NO_GAUGE_DATA, rise, filledToFull)
        )
    }

    /** The fill-up a receipt becomes. Unknown grade → REGULAR_87 placeholder (only ever used via Edit). */
    fun toFillUp(receipt: ShellReceipt, filledToFull: Boolean): FuelFillUp {
        val resolved = ShellGrades.resolve(receipt.gradeText)
        val note = buildString {
            append("Shell receipt")
            receipt.station?.let { append(" · ").append(it) }
            if (resolved == null) append(" · grade \"").append(receipt.gradeText).append('"')
        }
        return FuelFillUp(
            id = fillUpId(receipt.messageId),
            timestampMs = receipt.pumpTimeMs,
            grade = resolved?.grade ?: FuelGrade.REGULAR_87,
            octane = resolved?.octane ?: 87,
            brand = "Shell",
            pricePerLitre = receipt.pricePerLitre,
            litres = receipt.litres,
            filledToFull = filledToFull,
            note = note
        )
    }

    /**
     * A hand-logged fill-up that is plausibly the same stop: same brand or no brand, not another
     * receipt's fill-up, and either close in time (90 min) or inside the gauge gap that brackets
     * the pump (which can be hours wide when the recorder kept the trip open).
     */
    private fun mergeCandidate(
        receipt: ShellReceipt,
        gauge: GaugeWindow,
        existing: List<FuelFillUp>
    ): FuelFillUp? {
        val gapStart = gauge.before?.atMs
        val gapEnd = gauge.after?.atMs
        return existing.filter { fill ->
            !fill.id.startsWith(ID_PREFIX) &&
                fill.note?.contains("Shell receipt") != true &&
                (fill.brand == null || fill.brand.equals("Shell", ignoreCase = true)) &&
                (
                    abs(fill.timestampMs - receipt.pumpTimeMs) <= MERGE_WINDOW_MS ||
                        (gapStart != null && gapEnd != null && fill.timestampMs in gapStart..gapEnd)
                    )
        }.minByOrNull { abs(it.timestampMs - receipt.pumpTimeMs) }
    }
}
