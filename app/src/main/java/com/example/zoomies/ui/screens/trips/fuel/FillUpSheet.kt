package com.example.zoomies.ui.screens.trips.fuel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.fuel.FuelBrands
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.FieldShape
import com.example.zoomies.ui.alive.GlassChip
import com.example.zoomies.ui.alive.GlassSheet
import com.example.zoomies.ui.alive.GlassSwitch
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.glassFieldColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FillUpSheet(
    initial: FuelFillUp?,
    onSave: (FuelFillUp) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
    isPrefillNew: Boolean = false
) {
    var grade by remember(initial) { mutableStateOf(initial?.grade ?: FuelGrade.REGULAR_87) }
    var octaneText by remember(initial) {
        mutableStateOf(initial?.takeIf { it.grade == FuelGrade.OTHER }?.octane?.toString().orEmpty())
    }
    var brand by remember(initial) {
        mutableStateOf(
            when (val saved = initial?.brand) {
                null -> ""
                in FuelBrands.ALL -> saved
                else -> FuelBrands.OTHER
            }
        )
    }
    var brandOther by remember(initial) {
        mutableStateOf(initial?.brand?.takeIf { it !in FuelBrands.ALL }.orEmpty())
    }
    var priceText by remember(initial) { mutableStateOf(initial?.pricePerLitre?.let { formatFillUpDecimal(it) }.orEmpty()) }
    var litresText by remember(initial) { mutableStateOf(initial?.litres?.let { formatFillUpDecimal(it) }.orEmpty()) }
    var filledToFull by remember(initial) { mutableStateOf(initial?.filledToFull ?: true) }
    var noteText by remember(initial) { mutableStateOf(initial?.note.orEmpty()) }

    val now = remember(initial) { initial?.timestampMs ?: System.currentTimeMillis() }
    var dateText by remember(initial) { mutableStateOf(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))) }
    var timeText by remember(initial) { mutableStateOf(SimpleDateFormat("HH:mm", Locale.US).format(Date(now))) }

    val octaneValue = octaneText.trim().toIntOrNull()
    val octaneError = grade == FuelGrade.OTHER && (octaneValue == null || octaneValue !in 80..110)
    val priceValue = priceText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val priceError = priceText.isNotBlank() && (priceValue == null || priceValue !in 0.50..4.00)
    val litresValue = litresText.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val litresError = litresText.isNotBlank() && (litresValue == null || litresValue !in 1.0..60.0)
    val timestampMs = parseLocalDateTime(dateText, timeText)
    val dateError = timestampMs == null
    val canSave = !octaneError && !priceError && !litresError && !dateError

    val resolvedBrand = when {
        brand == FuelBrands.OTHER -> brandOther.trim().ifEmpty { null }
        brand.isBlank() -> null
        else -> brand
    }

    GlassSheet(onDismissRequest = onDismiss, tall = true) {
        Box(modifier = Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    if (initial == null || isPrefillNew) "Log a fill-up" else "Edit fill-up",
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk
                )
                Text("Fuel carries over to every later trip until you fill up again.", fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)

                FieldLabel("Grade")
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
                    if (octaneError) ValidationText("Enter an octane between 80 and 110.")
                }

                FieldLabel("Brand")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FuelBrands.ALL.forEach { option ->
                        GlassChip(option, selected = brand == option, onClick = { brand = if (brand == option) "" else option })
                    }
                }
                if (brand == FuelBrands.OTHER) {
                    OutlinedTextField(
                        value = brandOther, onValueChange = { brandOther = it.take(40) },
                        label = { Text("Station name") }, singleLine = true,
                        shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { input -> priceText = input.filter { it.isDigit() || it == '.' } },
                        label = { Text("Price $/L") }, singleLine = true, isError = priceError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = litresText,
                        onValueChange = { input -> litresText = input.filter { it.isDigit() || it == '.' } },
                        label = { Text("Litres") }, singleLine = true, isError = litresError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.weight(1f)
                    )
                }
                if (priceError) ValidationText("Price must be between $0.50 and $4.00 per litre.")
                if (litresError) ValidationText("Litres must be between 1 and 60 (the tank is 55 L).")

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = dateText, onValueChange = { dateText = it.take(10) },
                        label = { Text("Date") }, singleLine = true, isError = dateError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = timeText, onValueChange = { timeText = it.take(5) },
                        label = { Text("Time") }, singleLine = true, isError = dateError,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                        shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.weight(1f)
                    )
                }
                if (dateError) ValidationText("Use yyyy-MM-dd and HH:mm, e.g. 2026-10-22 and 08:10.")

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Filled to full", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
                        Text("Tank-to-tank checks need full fills; a partial fill is still recorded.", fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
                    }
                    GlassSwitch(checked = filledToFull, onCheckedChange = { filledToFull = it })
                }

                OutlinedTextField(
                    value = noteText, onValueChange = { noteText = it.take(200) },
                    label = { Text("Note (optional)") }, singleLine = false,
                    shape = FieldShape, colors = glassFieldColors(), modifier = Modifier.fillMaxWidth()
                )

                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = "Save",
                        onClick = {
                            val timestamp = timestampMs ?: return@PillButton
                            onSave(
                                FuelFillUp(
                                    id = initial?.id ?: UUID.randomUUID().toString(),
                                    timestampMs = timestamp, grade = grade,
                                    octane = grade.octane ?: octaneValue ?: 0,
                                    brand = resolvedBrand, pricePerLitre = priceValue,
                                    litres = litresValue, filledToFull = filledToFull,
                                    note = noteText.trim().ifEmpty { null }
                                )
                            )
                        },
                        kind = PillKind.PRIMARY, enabled = canSave
                    )
                    PillButton("Cancel", onDismiss, kind = PillKind.QUIET)
                    Spacer(Modifier.weight(1f))
                    if (onDelete != null) {
                        PillButton("Delete", onDelete, kind = PillKind.WARNING)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted)
}

@Composable
private fun ValidationText(text: String) {
    Text(text, fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackAlert)
}

internal fun formatFillUpDecimal(value: Double): String {
    val text = String.format(Locale.US, "%.3f", value).trimEnd('0')
    if (text.endsWith('.')) return text + "00"
    return if (text.substringAfter('.').length < 2) text + "0" else text
}

internal fun parseLocalDateTime(dateText: String, timeText: String): Long? {
    val date = runCatching {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(dateText.trim())
    }.getOrNull() ?: return null
    val time = runCatching {
        SimpleDateFormat("HH:mm", Locale.US).apply { isLenient = false }.parse(timeText.trim())
    }.getOrNull() ?: return null
    val timeCalendar = Calendar.getInstance().apply { this.time = time }
    return Calendar.getInstance().apply {
        this.time = date
        set(Calendar.HOUR_OF_DAY, timeCalendar.get(Calendar.HOUR_OF_DAY))
        set(Calendar.MINUTE, timeCalendar.get(Calendar.MINUTE))
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
