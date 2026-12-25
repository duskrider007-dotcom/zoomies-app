package com.example.zoomies.data.model

import kotlin.math.PI

/**
 * A metric tire size such as 215/60R16.
 *
 * Circumference is computed from all three dimensions (sidewall height = width × aspect),
 * so a set that differs from stock in width, aspect ratio or rim size is handled the same way.
 */
data class TireSize(
    val widthMm: Int,
    val aspectPercent: Int,
    val rimInches: Int,
    /** Optional label, e.g. "Summer" or "Winter". */
    val name: String = ""
) {
    val diameterMm: Double get() = rimInches * 25.4 + 2.0 * widthMm * aspectPercent / 100.0
    val circumferenceMm: Double get() = PI * diameterMm

    fun sizeText(): String = "$widthMm/${aspectPercent}R$rimInches"
    fun displayName(): String = if (name.isBlank()) sizeText() else "$name · ${sizeText()}"

    /** Compact storage form: "215/60R16|Winter". */
    fun encode(): String = sizeText() + "|" + name.replace("|", " ").replace(";", " ")

    companion object {
        /** Factory size for the 2012 Mazda 3 GS-SKY; the ECU's speed reading assumes it. */
        val MAZDA3_STOCK = TireSize(205, 55, 16)

        private val SIZE_REGEX = Regex("""^\s*(\d{3})\s*/\s*(\d{2})\s*[A-Za-z]{0,2}\s*(\d{2})\s*$""")

        /** Parses "215/60R16", "215/60 R16" or "215/60/16". Returns null if not a plausible size. */
        fun parse(text: String, name: String = ""): TireSize? {
            val normalized = text.replace(Regex("""(\d{2})\s*/\s*(\d{2})\s*$"""), "$1R$2")
            val m = SIZE_REGEX.find(normalized) ?: return null
            val (w, a, r) = m.destructured
            return of(w.toInt(), a.toInt(), r.toInt(), name)
        }

        fun of(widthMm: Int, aspectPercent: Int, rimInches: Int, name: String = ""): TireSize? {
            if (widthMm !in 125..355 || aspectPercent !in 20..90 || rimInches !in 12..24) return null
            return TireSize(widthMm, aspectPercent, rimInches, name.trim())
        }

        fun decode(s: String): TireSize? {
            val parts = s.split("|", limit = 2)
            return parse(parts[0], parts.getOrElse(1) { "" })
        }
    }
}
