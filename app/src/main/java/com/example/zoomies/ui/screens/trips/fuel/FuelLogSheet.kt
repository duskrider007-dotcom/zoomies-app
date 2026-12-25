package com.example.zoomies.ui.screens.trips.fuel

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelMath
import com.example.zoomies.data.fuel.FuelMath.FuelTotals
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackWarning
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.GlassSheet
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.components.SectionLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FuelLogSheet(
    fillUps: List<FuelFillUp>,
    comparisons: List<FuelMath.TankToTankComparison>,
    totals: FuelTotals,
    onEdit: (FuelFillUp) -> Unit,
    onDelete: (FuelFillUp) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit = {}
) {
    val ordered = fillUps.sortedByDescending { it.timestampMs }
    GlassSheet(onDismissRequest = onDismiss, tall = true) {
        Box(modifier = Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().fillMaxSize().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("Fuel log", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk)
                            Text("Prices in CAD. Newest first.", fontSize = 13.sp, color = SwitchbackMuted)
                        }
                        PillButton("Add", onAdd, kind = PillKind.PRIMARY)
                    }
                }
                item { TotalsBlock(totals) }
                if (ordered.isEmpty()) {
                    item {
                        GlassPanel(Modifier.fillMaxWidth()) {
                            Text("No fill-ups logged yet.", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
                            Text("Log one to tag trips with the fuel used.", fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
                            PillButton("Add", onAdd, kind = PillKind.QUIET)
                        }
                    }
                } else {
                    items(ordered, key = { it.id }) { fill ->
                        FillUpRow(
                            fill = fill,
                            comparison = comparisons.firstOrNull { it.toFillUpId == fill.id },
                            onEdit = { onEdit(fill) },
                            onDelete = { onDelete(fill) }
                        )
                    }
                }
                item { Column(modifier = Modifier.padding(bottom = 16.dp)) {} }
            }
        }
    }
}

@Composable
private fun TotalsBlock(totals: FuelTotals) {
    GlassPanel(Modifier.fillMaxWidth()) {
        SectionLabel("Spend")
        TotalRow("All time", FuelFormat.money(totals.totalSpendCad), "${FuelFormat.litres(totals.totalLitres)} · ${totals.pricedFillUpCount} priced")
        DividerLine()
        TotalRow("This week", FuelFormat.money(totals.thisWeekSpendCad), "since Monday")
        DividerLine()
        TotalRow("This month", FuelFormat.money(totals.thisMonthSpendCad), "since the 1st")
        DividerLine()
        TotalRow("Average", FuelFormat.pricePerLitre(totals.averagePricePerLitre), FuelFormat.per100Km(totals.averageCostPer100KmCad))
    }
}

@Composable
private fun DividerLine() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
}

@Composable
private fun TotalRow(label: String, value: String, detail: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = SwitchbackMuted)
        Column(horizontalAlignment = Alignment.End) {
            Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
            Text(detail, fontSize = 12.sp, color = SwitchbackMuted)
        }
    }
}

@Composable
private fun FillUpRow(
    fill: FuelFillUp,
    comparison: FuelMath.TankToTankComparison?,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(FuelFormat.dateTime(fill.timestampMs), fontSize = 13.sp, color = SwitchbackMuted)
                Text(
                    buildString {
                        append(fill.gradeLabel)
                        fill.brand?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                    },
                    fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk
                )
            }
            Text(FuelFormat.money(fill.totalCostCad), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk)
        }
        Text(
            buildString {
                append(FuelFormat.pricePerLitre(fill.pricePerLitre))
                append(" · ").append(FuelFormat.litres(fill.litres))
                append(if (fill.filledToFull) " · full" else " · partial")
            },
            fontSize = 13.sp, color = SwitchbackMuted
        )
        if (comparison != null) {
            Text(
                buildString {
                    append("Tank-to-tank: pump ").append(FuelFormat.litres(comparison.pumpLitres))
                    append(", app ").append(FuelFormat.litres(comparison.appLitres))
                    append(" · ").append(comparison.appReadsText)
                    if (comparison.unreliable) append(" · unreliable (${comparison.unreliableReason})")
                },
                fontSize = 13.sp, lineHeight = 17.sp,
                color = if (comparison.unreliable) SwitchbackWarning else SwitchbackMuted
            )
        }
        if (!fill.note.isNullOrBlank()) {
            Text(fill.note, fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PillButton("Edit", onEdit, kind = PillKind.QUIET)
            PillButton("Delete", onDelete, kind = PillKind.WARNING)
        }
    }
}
