package com.example.zoomies.ui.screens.trips.fuel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.fuel.TripFuel
import com.example.zoomies.theme.SwitchbackBg2
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackLightText

/**
 * One-line fuel badge for a trip card, e.g. "⛽ 91 · Shell · $2.14".
 *
 * [cost] is the trip's computed fuel cost in CAD; pass null when the price or the trip's litres
 * are unknown, and the badge shows the em dash instead of a fake zero. A trip with no assigned
 * fuel reads "⛽ not logged" in the muted colour.
 */
@Composable
fun TripFuelChip(
    tripFuel: TripFuel?,
    cost: Double?,
    modifier: Modifier = Modifier
) {
    val logged = tripFuel != null
    val text = if (tripFuel == null) {
        "⛽ not logged"
    } else {
        buildString {
            append("⛽ ").append(tripFuel.octane)
            append(" · ").append(tripFuel.brand?.takeIf { it.isNotBlank() } ?: FuelFormat.UNKNOWN)
            append(" · ").append(FuelFormat.money(cost))
        }
    }
    Text(
        text = text,
        modifier = modifier
            .background(SwitchbackBg2, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        fontSize = 12.sp,
        fontWeight = if (logged) FontWeight.SemiBold else FontWeight.Normal,
        color = if (logged) SwitchbackInk else SwitchbackLightText,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}
