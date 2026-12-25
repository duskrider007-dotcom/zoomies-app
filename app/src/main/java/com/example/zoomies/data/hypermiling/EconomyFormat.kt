package com.example.zoomies.data.hypermiling

import java.util.Locale

/**
 * One place for turning L/100 km values into text, so the idle "infinite" case is shown
 * the same way everywhere (home, dashboard, notification, trip detail, CSV).
 */
object EconomyFormat {

    const val INFINITY_SYMBOL = "∞"

    /** Charts clip at this value so an idle ∞ shows as a full-height bar instead of breaking the scale. */
    const val CHART_CAP_L100 = 30f

    /** "5.4", "∞", or [zeroText] for 0 / no data. */
    fun lPer100(value: Float, zeroText: String = "0.0"): String = when {
        value.isInfinite() -> INFINITY_SYMBOL
        value.isNaN() || value <= 0f -> zeroText
        else -> String.format(Locale.getDefault(), "%.1f", value)
    }

    /** US MPG from L/100 km: ∞ L/100 km is 0 MPG. */
    fun mpg(lPer100: Float): String = when {
        lPer100.isInfinite() -> "0.0"
        lPer100.isNaN() || lPer100 <= 0f -> "0.0"
        else -> String.format(Locale.getDefault(), "%.1f", 235.214583f / lPer100)
    }

    fun forChart(value: Float): Float = when {
        value.isNaN() -> 0f
        value.isInfinite() || value > CHART_CAP_L100 -> CHART_CAP_L100
        else -> value
    }

    /** CSV / JSON form: "inf" for infinity, otherwise plain Locale.US number. */
    fun csv(value: Float): String = when {
        value.isInfinite() -> "inf"
        value.isNaN() -> ""
        else -> value.toString()
    }

    fun parseCsv(text: String?): Float? = when {
        text == null -> null
        text.equals("inf", ignoreCase = true) || text == "Infinity" || text == INFINITY_SYMBOL -> Float.POSITIVE_INFINITY
        else -> text.toFloatOrNull()
    }
}
