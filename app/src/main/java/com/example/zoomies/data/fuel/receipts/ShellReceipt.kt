package com.example.zoomies.data.fuel.receipts

/** One receipt as the script returns it (fuel slice only). */
data class RawShellReceipt(val id: String, val emailMs: Long, val text: String?, val times: List<String>)

/** The whole response of the Shell receipts web app. */
data class ShellFeed(val receipts: List<RawShellReceipt>, val truncated: Boolean)

/** A parsed Shell pump receipt. Prices CAD. */
data class ShellReceipt(
    val messageId: String,
    val emailMs: Long,
    /** UTC epoch of the pump's own timestamp, resolved against the email time (see parser). */
    val pumpTimeMs: Long,
    /** The pump's grade word(s) as printed: "Bronze", "REGULAR FS", "VP93". */
    val gradeText: String,
    val litres: Double,
    val pricePerLitre: Double?,
    val totalFuel: Double?,
    /** "100 HWY 5 V0E 1A1 Little Fort BC" — address without "Shell Canada" and phone; null if absent. */
    val station: String?
)

sealed interface ShellParseResult {
    data class Parsed(val receipt: ShellReceipt) : ShellParseResult

    /** Cancelled pump authorisation: 0 L / $0.00. */
    data object NotFuel : ShellParseResult

    /** The fuel slice could not be read; [why] is for logs, never shown as a price. */
    data class Unreadable(val why: String) : ShellParseResult
}
