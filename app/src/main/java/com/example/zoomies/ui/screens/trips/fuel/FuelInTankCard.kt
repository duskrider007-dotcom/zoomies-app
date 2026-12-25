package com.example.zoomies.ui.screens.trips.fuel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.TextAction
import com.example.zoomies.ui.components.SectionLabel

/**
 * "Fuel in tank" summary panel for the trips screen.
 *
 * Shows the latest fill-up carried into new trips, or an empty state inviting the user to log
 * one. Deliberately compact so it can sit above the trip list in both portrait and landscape.
 */
@Composable
fun FuelInTankCard(
    currentFill: FuelFillUp?,
    onLogFillUp: () -> Unit,
    onOpenLog: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassPanel(modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 8.dp), spacing = 6.dp) {
        SectionLabel("Fuel in tank")

        if (currentFill == null) {
            Text(
                "Log your fill-ups to tag trips with the fuel used.",
                fontSize = 15.sp, lineHeight = 20.sp, color = SwitchbackInk
            )
        } else {
            Text(
                buildString {
                    append(currentFill.gradeLabel)
                    currentFill.brand?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                    append(" · ").append(FuelFormat.pricePerLitre(currentFill.pricePerLitre))
                    append(" · filled ").append(FuelFormat.dateTime(currentFill.timestampMs))
                },
                fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk
            )
            if (currentFill.litres != null || currentFill.totalCostCad != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(FuelFormat.litres(currentFill.litres), fontSize = 13.sp, color = SwitchbackMuted)
                    Text("·", fontSize = 13.sp, color = SwitchbackMuted)
                    Text(FuelFormat.money(currentFill.totalCostCad), fontSize = 13.sp, color = SwitchbackMuted)
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton("Log fill-up", onLogFillUp, kind = PillKind.QUIET)
            TextAction("Fuel log", onOpenLog)
        }
    }
}
