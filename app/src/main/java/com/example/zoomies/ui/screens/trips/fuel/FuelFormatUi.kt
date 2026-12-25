package com.example.zoomies.ui.screens.trips.fuel

import com.example.zoomies.data.fuel.FuelSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small display helpers for the fuel UI.
 *
 * "Zero-not-fake": an unknown value is shown as an em dash ("—"), never as 0 or a made-up
 * number, matching the rest of the app. Prices are CAD.
 */
internal object FuelFormat {

    const val UNKNOWN = "—"

    fun pricePerLitre(price: Double?): String =
        price?.let { "$${decimal(it, 2)}/L" } ?: UNKNOWN

    fun money(value: Double?): String =
        value?.let { "$${decimal(it, 2)}" } ?: UNKNOWN

    fun litres(value: Double?): String =
        value?.let { "${decimal(it, 2)} L" } ?: UNKNOWN

    fun per100Km(value: Double?): String =
        value?.let { "$${decimal(it, 2)}/100 km" } ?: UNKNOWN

    fun dateTime(ms: Long): String =
        SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(ms))

    fun dateMinute(ms: Long): String =
        SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date(ms))

    /**
     * Where a trip's fuel came from. For [FuelSource.AUTO] the caller passes the originating
     * fill-up's own timestamp (looked up by its fillUpId); a null timestamp means that fill-up
     * was deleted. Never pass the trip fuel's updatedAtMs here: that is when the assignment last
     * changed, which for a backdated fill-up is not the fill-up's time.
     */
    fun sourceLabel(source: FuelSource?, fillUpTimestampMs: Long?): String = when {
        source == FuelSource.MANUAL -> "set manually"
        source == FuelSource.AUTO && fillUpTimestampMs != null ->
            "auto · from fill-up ${dateTime(fillUpTimestampMs)}"
        source == FuelSource.AUTO -> "auto · from a deleted fill-up"
        else -> UNKNOWN
    }

    private fun decimal(value: Double, places: Int): String =
        String.format(Locale.US, "%.${places}f", value)
}
