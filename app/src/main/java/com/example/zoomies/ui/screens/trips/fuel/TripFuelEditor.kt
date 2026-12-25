package com.example.zoomies.ui.screens.trips.fuel

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.data.fuel.FuelSource
import com.example.zoomies.data.fuel.TripFuel
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.FieldShape
import com.example.zoomies.ui.alive.GlassChip
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.GlassSheet
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.glass
import com.example.zoomies.ui.alive.glassFieldColors
import com.example.zoomies.ui.components.SectionLabel
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TripFuelEditor(
    tripFuel: TripFuel?,
    fillUps: List<FuelFillUp>,
    onPickFillUp: (FuelFillUp) -> Unit,
    onSetManual: (grade: FuelGrade, octane: Int, brand: String?, pricePerLitre: Double?) -> Unit,
    onRevertToAuto: () -> Unit,
    onDismiss: () -> Unit
) {
    var grade by remember(tripFuel) { mutableStateOf(tripFuel?.grade ?: FuelGrade.REGULAR_87) }
    var octaneText by remember(tripFuel) {
        mutableStateOf(tripFuel?.takeIf { it.grade == FuelGrade.OTHER }?.octane?.toString().orEmpty())
    }
    var brandText by remember(tripFuel) { mutableStateOf(tripFuel?.brand.orEmpty()) }
    var priceText by remember(tripFuel) {
        mutableStateOf(tripFuel?.pricePerLitre?.let { String.format(Locale.US, "%.2f", it) }.orEmpty())
    }

    val octaneValue = octaneText.trim().toIntOrNull()
    val octaneError = grade == FuelGrade.OTHER && (octaneValue == null || octaneValue !in 80..110)
    val priceValue = priceText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val priceError = priceText.isNotBlank() && (priceValue == null || priceValue !in 0.50..4.00)
    val manualValid = !octaneError && !priceError
    val ordered = fillUps.sortedByDescending { it.timestampMs }

    GlassSheet(onDismissRequest = onDismiss, tall = true) {
        Box(modifier = Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().fillMaxSize().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text("Trip fuel", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk)
                    Text(
                        when {
                            tripFuel == null -> "No fuel assigned to this trip yet."
                            tripFuel.source == FuelSource.MANUAL -> "Manual choice for this trip."
                            else -> "Automatic: carried over from the fill-up in the tank at the start."
                        },
                        fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted
                    )
                }
                if (tripFuel != null) {
                    item { CurrentFuelCard(tripFuel) }
                }
                item { SectionLabel("Use a logged fill-up") }
                if (ordered.isEmpty()) {
                    item {
                        Text("No fill-ups logged yet. Add one from the Fuel log.", fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
                    }
                } else {
                    items(ordered, key = { it.id }) { fill ->
                        FillUpPickRow(fill = fill, selected = tripFuel?.fillUpId == fill.id) { onPickFillUp(fill) }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionLabel("Enter manually for this trip")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FuelGrade.entries.forEach { option ->
                                GlassChip(option.displayName(option.octane), selected = grade == option, onClick = { grade = option })
                            }
                        }
                        if (grade == FuelGrade.OTHER) {
                            OutlinedTextField(
                                value = octaneText,
                                onValueChange = { octaneText = it.filter { c -> c.isDigit() }.take(3) },
                                label = { Text("Octane (AKI)") }, singleLine = true, isError = octaneError,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.fillMaxWidth()
                            )
                            if (octaneError) Text("Enter an octane between 80 and 110.", fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackAlert)
                        }
                        OutlinedTextField(
                            value = brandText, onValueChange = { brandText = it.take(40) },
                            label = { Text("Brand (optional)") }, singleLine = true,
                            shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = priceText,
                            onValueChange = { input -> priceText = input.filter { it.isDigit() || it == '.' } },
                            label = { Text("Price $/L (optional)") }, singleLine = true, isError = priceError,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.fillMaxWidth()
                        )
                        if (priceError) Text("Price must be between $0.50 and $4.00 per litre.", fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackAlert)
                        PillButton(
                            text = "Use these values",
                            onClick = {
                                onSetManual(grade, grade.octane ?: octaneValue ?: 0, brandText.trim().ifEmpty { null }, priceValue)
                            },
                            kind = PillKind.PRIMARY, enabled = manualValid
                        )
                    }
                }
                item {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("Revert to automatic", onRevertToAuto, kind = PillKind.QUIET, enabled = tripFuel?.source == FuelSource.MANUAL)
                        PillButton("Close", onDismiss, kind = PillKind.QUIET)
                    }
                }
                item { Column(modifier = Modifier.padding(bottom = 16.dp)) {} }
            }
        }
    }
}

@Composable
private fun CurrentFuelCard(tripFuel: TripFuel) {
    GlassPanel(Modifier.fillMaxWidth(), selected = true) {
        Text(
            buildString {
                append(tripFuel.gradeLabel)
                tripFuel.brand?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
            },
            fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk
        )
        Text(
            "${FuelFormat.pricePerLitre(tripFuel.pricePerLitre)} · " +
                if (tripFuel.source == FuelSource.MANUAL) "manual" else "automatic",
            fontSize = 13.sp, color = SwitchbackMuted
        )
    }
}

@Composable
private fun FillUpPickRow(fill: FuelFillUp, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().glass(selected = selected).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(FuelFormat.dateMinute(fill.timestampMs), fontSize = 13.sp, color = SwitchbackMuted)
            Text(
                buildString {
                    append(fill.gradeLabel)
                    fill.brand?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                },
                fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk
            )
        }
        Text(FuelFormat.pricePerLitre(fill.pricePerLitre), fontSize = 13.sp, color = SwitchbackMuted)
    }
}
