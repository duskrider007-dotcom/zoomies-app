package com.example.zoomies.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.model.TireSize
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.model.VehicleProfile
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.theme.SwitchbackPine
import com.example.zoomies.ui.alive.FieldShape
import com.example.zoomies.ui.alive.GlassDialog
import com.example.zoomies.ui.alive.GlassSlider
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.glassFieldColors
import kotlin.math.abs

private fun percentVsStock(size: TireSize, stock: TireSize): String {
    val pct = (size.circumferenceMm / stock.circumferenceMm - 1.0) * 100.0
    return when {
        abs(pct) < 0.05 -> "same as factory"
        pct > 0 -> "%.1f%% taller than factory".format(pct)
        else -> "%.1f%% shorter than factory".format(-pct)
    }
}

private fun latestApplicableSpeedCheck(history: List<TripSession>, profile: VehicleProfile): TripSession? =
    history.firstOrNull { it.speedCheckRatio != null }
        ?.takeIf { abs(it.tireCorrection - profile.totalSpeedCorrection) < 0.0005f }

/**
 * Tire sets and speed calibration.
 */
@Composable
fun TireSettingsSection(repository: TelemetryRepository, profile: VehicleProfile) {
    val history by repository.tripRecorder.tripHistory.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var editStock by remember { mutableStateOf(false) }
    var editRollout by remember { mutableStateOf(false) }

    SettingsSection("Tires & speed calibration") {
        SettingRow(
            icon = Icons.Default.DirectionsCar,
            title = "Factory size",
            subtitle = "The car's speed reading assumes this size",
            onClick = { editStock = true }
        ) {
            ValueControl(profile.stockTire.sizeText(), chevron = true)
        }

        SettingsDivider()

        Text(
            "Your tire sets",
            fontSize = 16.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = SwitchbackInk,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 2.dp)
        )
        profile.tireSets.forEachIndexed { index, set ->
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        repository.updateVehicleProfile(profile.copy(activeTireIndex = index, tireRolloutOverrideMm = null))
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = index == profile.activeTireIndex,
                    onClick = {
                        repository.updateVehicleProfile(profile.copy(activeTireIndex = index, tireRolloutOverrideMm = null))
                    },
                    colors = RadioButtonDefaults.colors(selectedColor = SwitchbackPine, unselectedColor = SwitchbackMuted)
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(set.displayName(), fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
                    Text(percentVsStock(set, profile.stockTire), fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
                }
                if (profile.tireSets.size > 1) {
                    Box(
                        Modifier.size(44.dp).clickable {
                            val remaining = profile.tireSets.filterIndexed { i, _ -> i != index }
                            val newActive = when {
                                index == profile.activeTireIndex -> 0
                                index < profile.activeTireIndex -> profile.activeTireIndex - 1
                                else -> profile.activeTireIndex
                            }
                            repository.updateVehicleProfile(
                                profile.copy(
                                    tireSets = remaining,
                                    activeTireIndex = newActive,
                                    tireRolloutOverrideMm = if (index == profile.activeTireIndex) null else profile.tireRolloutOverrideMm
                                )
                            )
                        },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = "Remove ${set.displayName()}",
                            tint = SwitchbackMuted,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
            PillButton("Add tire set", { showAdd = true }, kind = PillKind.QUIET, icon = Icons.Default.Add)
        }

        SettingsDivider()

        val corr = profile.tireSpeedCorrection
        SettingRow(
            icon = Icons.Default.Speed,
            title = "Speed correction",
            subtitle = if (abs(corr - 1f) < 0.0005f) "The fitted tires match the factory size; no correction needed."
            else "Without correction the car's speed and distance read %.1f%% %s.".format(abs(corr - 1f) * 100f, if (corr > 1f) "low" else "high")
        ) {
            ValueControl("×%.4f".format(profile.totalSpeedCorrection))
        }

        SettingsDivider()

        Column(
            Modifier.fillMaxWidth().clickable { editRollout = true }.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingTitleBlock(
                Icons.Default.Tune,
                "Measured rollout (optional)",
                profile.tireRolloutOverrideMm?.let { "%.0f mm (overrides the size)".format(it) }
                    ?: "Using size: %.0f mm".format(profile.activeTire.circumferenceMm)
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(
                    if (profile.tireRolloutOverrideMm == null) "Set" else "Change",
                    { editRollout = true },
                    kind = PillKind.QUIET
                )
                if (profile.tireRolloutOverrideMm != null) {
                    PillButton("Clear", { repository.updateVehicleProfile(profile.copy(tireRolloutOverrideMm = null)) }, kind = PillKind.QUIET)
                }
            }
        }

        latestApplicableSpeedCheck(history, profile)?.let { trip ->
            val ratio = trip.speedCheckRatio!!
            SettingsDivider()
            if (trip.speedCheckNeedsAttention) {
                val pct = (ratio - 1f) * 100f
                val suggestedMm = profile.fittedTireCircumferenceMm * ratio
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SwitchbackAlert, modifier = Modifier.size(22.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "GPS check (last trip): speed reads %.1f%% %s.".format(abs(pct), if (pct > 0) "low" else "high"),
                                fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackAlert
                            )
                            Text(
                                "Worn or different tires can do this. Suggested rollout: %.0f mm.".format(suggestedMm),
                                fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PillButton(
                            "Use suggested correction",
                            { repository.updateVehicleProfile(profile.copy(tireRolloutOverrideMm = suggestedMm.toFloat())) },
                            kind = PillKind.QUIET
                        )
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = SwitchbackOk, modifier = Modifier.size(22.dp))
                    Text(
                        "GPS check (last trip): within %.1f%% ✓".format(abs(ratio - 1f) * 100f),
                        fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackOk,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (showAdd) {
        TireSizeDialog(
            title = "Add tire set",
            initialSize = "",
            showName = true,
            onDismiss = { showAdd = false },
            onSave = { size ->
                showAdd = false
                repository.updateVehicleProfile(
                    profile.copy(tireSets = profile.tireSets + size, activeTireIndex = profile.tireSets.size, tireRolloutOverrideMm = null)
                )
            }
        )
    }
    if (editStock) {
        TireSizeDialog(
            title = "Factory tire size",
            initialSize = profile.stockTire.sizeText(),
            showName = false,
            onDismiss = { editStock = false },
            onSave = { size ->
                editStock = false
                repository.updateVehicleProfile(profile.copy(stockTire = size.copy(name = "")))
            }
        )
    }
    if (editRollout) {
        RolloutDialog(
            initialMm = profile.tireRolloutOverrideMm ?: profile.activeTire.circumferenceMm.toFloat(),
            onDismiss = { editRollout = false },
            onSave = { mm ->
                editRollout = false
                repository.updateVehicleProfile(profile.copy(tireRolloutOverrideMm = mm))
            }
        )
    }
}

@Composable
private fun TireSizeDialog(
    title: String,
    initialSize: String,
    showName: Boolean,
    onDismiss: () -> Unit,
    onSave: (TireSize) -> Unit
) {
    var sizeText by remember { mutableStateOf(initialSize) }
    var nameText by remember { mutableStateOf("") }
    val parsed = TireSize.parse(sizeText, nameText)
    GlassDialog(
        onDismissRequest = onDismiss,
        title = title,
        buttons = {
            PillButton("Cancel", onDismiss, kind = PillKind.QUIET)
            PillButton("Save", { parsed?.let(onSave) }, kind = PillKind.PRIMARY, enabled = parsed != null)
        }
    ) {
        Text("Enter the size printed on the tire sidewall, e.g. 215/60R16.", fontSize = 14.sp, lineHeight = 19.sp, color = SwitchbackMuted)
        OutlinedTextField(
            value = sizeText,
            onValueChange = { sizeText = it },
            label = { Text("Size") },
            singleLine = true,
            isError = sizeText.isNotBlank() && parsed == null,
            modifier = Modifier.fillMaxWidth(),
            shape = FieldShape,
            colors = glassFieldColors()
        )
        if (showName) {
            OutlinedTextField(
                value = nameText,
                onValueChange = { nameText = it.take(20) },
                label = { Text("Name (optional, e.g. Winter)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = FieldShape,
                colors = glassFieldColors()
            )
        }
        if (parsed != null) {
            Text("Circumference %.0f mm".format(parsed.circumferenceMm), fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
        } else if (sizeText.isNotBlank()) {
            Text("Use width/aspect R rim, e.g. 215/60R16", fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackAlert)
        }
    }
}

@Composable
private fun RolloutDialog(initialMm: Float, onDismiss: () -> Unit, onSave: (Float) -> Unit) {
    var text by remember { mutableStateOf("%.0f".format(initialMm)) }
    val mm = text.toFloatOrNull()?.takeIf { it in 1000f..3500f }
    GlassDialog(
        onDismissRequest = onDismiss,
        title = "Measured rollout",
        buttons = {
            PillButton("Cancel", onDismiss, kind = PillKind.QUIET)
            PillButton("Save", { mm?.let(onSave) }, kind = PillKind.PRIMARY, enabled = mm != null)
        }
    ) {
        Text(
            "Mark the tire and the ground, roll the car forward one full turn, and measure the distance in millimetres.",
            fontSize = 14.sp, lineHeight = 19.sp, color = SwitchbackMuted
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' } },
            label = { Text("Rollout (mm)") },
            singleLine = true,
            isError = mm == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
            shape = FieldShape,
            colors = glassFieldColors()
        )
    }
}

@Composable
private fun ThresholdSlider(
    label: String,
    help: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    format: (Float) -> String,
    onCommit: (Float) -> Unit
) {
    var local by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Default.Tune, contentDescription = null, tint = SwitchbackMuted, modifier = Modifier.size(22.dp).padding(top = 1.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        label, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk,
                        modifier = Modifier.weight(1f)
                    )
                    Text(format(local), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted)
                }
                if (help.isNotEmpty()) {
                    Text(help, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
                }
            }
        }
        GlassSlider(
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onCommit(local) },
            valueRange = range,
            steps = steps,
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp)
        )
    }
}

private fun fillText(v: Float) = "%.0f%% fill".format(v * 100f)
private fun rpmText(v: Float) = "%.0f RPM".format(v)
private fun degText(v: Float) = "%.1f°".format(v)
private fun secText(v: Float) = "%.1f s".format(v)

/**
 * Editable thresholds for lugging, heavy load and knock leeway.
 */
@Composable
fun DetectionThresholdsSection(repository: TelemetryRepository, profile: VehicleProfile) {
    fun save(p: VehicleProfile) = repository.updateVehicleProfile(p)

    SettingsSection("Knock leeway") {
        ThresholdSlider("Ignore retard up to", "Smaller timing pulls are never shown.",
            profile.knockIgnoreDeg, 0f..0.5f, 9, ::degText) { save(profile.copy(knockIgnoreDeg = it)) }
        SettingsDivider()
        ThresholdSlider("Hard pull starts at", "Above this fill the engine is working hard and gets more leeway.",
            profile.knockHardPullFill, 0.6f..1.0f, 7, ::fillText) { save(profile.copy(knockHardPullFill = it)) }
        SettingsDivider()
        ThresholdSlider("Hard pull: always OK up to", "Retard this small during a hard pull is normal knock control.",
            profile.knockHardPullMaxDeg, 0.5f..3.0f, 9, ::degText) { save(profile.copy(knockHardPullMaxDeg = it)) }
        SettingsDivider()
        ThresholdSlider("Hard pull: larger retard OK for", "More retard is flagged only if it lasts this long.",
            profile.knockHardPullMaxMs / 1000f, 1f..10f, 17, ::secText) { save(profile.copy(knockHardPullMaxMs = (it * 1000).toLong())) }
        SettingsDivider()
        ThresholdSlider("Light load: flag after", "Retard while cruising is flagged once it lasts this long.",
            profile.knockLightLoadHoldMs / 1000f, 0.5f..5f, 8, ::secText) { save(profile.copy(knockLightLoadHoldMs = (it * 1000).toLong())) }
    }

    SettingsSection("Lugging & load") {
        ThresholdSlider("Lugging: fill at or above", "Nearly full cylinders at very low RPM.",
            profile.luggingFill, 0.7f..1.0f, 5, ::fillText) { save(profile.copy(luggingFill = it)) }
        SettingsDivider()
        ThresholdSlider("Lugging: below", "",
            profile.luggingRpm, 1000f..1800f, 7, ::rpmText) { save(profile.copy(luggingRpm = it)) }
        SettingsDivider()
        ThresholdSlider("About to lug: fill at or above", "",
            profile.aboutToLugFill, 0.6f..0.95f, 6, ::fillText) { save(profile.copy(aboutToLugFill = it)) }
        SettingsDivider()
        ThresholdSlider("About to lug: below", "",
            profile.aboutToLugRpm, 1100f..2000f, 8, ::rpmText) { save(profile.copy(aboutToLugRpm = it)) }
        SettingsDivider()
        ThresholdSlider("Heavy load rating at", "Shown as \"High Load / Fuel Enrichment\".",
            profile.heavyLoadFill, 0.7f..1.0f, 5, ::fillText) { save(profile.copy(heavyLoadFill = it)) }
        SettingsDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingTitleBlock(Icons.Default.Refresh, "Reset thresholds", null)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PillButton("Reset thresholds to defaults", {
                val d = VehicleProfile()
                save(
                    profile.copy(
                        knockIgnoreDeg = d.knockIgnoreDeg, knockHardPullFill = d.knockHardPullFill,
                        knockHardPullMaxDeg = d.knockHardPullMaxDeg, knockHardPullMaxMs = d.knockHardPullMaxMs,
                        knockLightLoadHoldMs = d.knockLightLoadHoldMs, luggingFill = d.luggingFill,
                        luggingRpm = d.luggingRpm, aboutToLugFill = d.aboutToLugFill,
                        aboutToLugRpm = d.aboutToLugRpm, heavyLoadFill = d.heavyLoadFill
                    )
                )
            }, kind = PillKind.QUIET)
            }
        }
    }
}
