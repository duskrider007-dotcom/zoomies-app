package com.example.zoomies.data.fuel.receipts

import com.example.zoomies.data.fuel.FuelGrade

/** A grade word on a Shell pump resolved to one of the app's octane grades. */
data class ResolvedGrade(val grade: FuelGrade, val octane: Int)

/**
 * Maps the grade words printed on Shell Canada pump receipts to an octane grade.
 *
 * Shell prints several generations of names ("Bronze", "REGULAR FS", "VP93", "V-Power 91").
 * The pump's own octane number wins when there is one; otherwise the brand words are matched
 * most-specific first. Unknown text returns null rather than guessing, so the caller can ask.
 */
object ShellGrades {

    private val OCTANE_RE = Regex("""(?<!\d)(8[5-9]|9\d|100)(?!\d)""")

    /** Returns the octane grade for [text], or null when the words mean nothing to us. */
    fun resolve(text: String): ResolvedGrade? {
        val normalized = normalize(text)
        if (normalized.isEmpty()) return null

        OCTANE_RE.find(normalized)?.let { match ->
            val octane = match.value.toInt()
            return ResolvedGrade(FuelGrade.fromOctane(octane), octane)
        }
        if (normalized.contains("VPOWER") || normalized.startsWith("VP") ||
            normalized.contains("PREMIUM") || normalized.contains("SUPREME")
        ) {
            return ResolvedGrade(FuelGrade.PREMIUM_91, 91)
        }
        if (normalized.contains("SILVER") || normalized.contains("MIDGRADE") ||
            normalized.contains("PLUS") || normalized.startsWith("MID")
        ) {
            return ResolvedGrade(FuelGrade.MIDGRADE_89, 89)
        }
        if (normalized.contains("REGULAR") || normalized.contains("BRONZE") ||
            normalized.contains("UNLEADED") || normalized == "UNL"
        ) {
            return ResolvedGrade(FuelGrade.REGULAR_87, 87)
        }
        return null
    }

    /** True when [text] names diesel, which Zoomies does not log as a gasoline fill-up. */
    fun isDiesel(text: String): Boolean = normalize(text).contains("DIESEL")

    /** Uppercase, and drop the punctuation Shell sprinkles inside grade words ("V-Power", "VP 93"). */
    private fun normalize(text: String): String =
        text.uppercase().replace(Regex("""[\s\-\.+]"""), "")
}
