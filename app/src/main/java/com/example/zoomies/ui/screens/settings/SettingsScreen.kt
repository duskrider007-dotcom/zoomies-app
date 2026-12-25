package com.example.zoomies.ui.screens.settings

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.DrivingMotion
import com.example.zoomies.ui.alive.GlassDialog
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.GlassSlider
import com.example.zoomies.ui.alive.GlassSwitch
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.SectionLabel
import com.example.zoomies.ui.components.SwitchbackHeader
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact

private val RowLine = Color.White.copy(alpha = 0.07f)

@Composable
internal fun SettingsDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(RowLine))
}

@Composable
internal fun SettingsSection(label: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(label, Modifier.padding(start = 2.dp))
        GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 6.dp), spacing = 0.dp, content = content)
    }
}

@Composable
internal fun SettingTitleBlock(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    valueText: String? = null
) {
    Row(modifier, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = SwitchbackMuted, modifier = Modifier.size(22.dp).padding(top = 1.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    title,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackInk,
                    modifier = Modifier.weight(1f)
                )
                if (valueText != null) {
                    Text(valueText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted, maxLines = 1)
                }
            }
            if (subtitle != null) {
                Text(subtitle, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
            }
        }
    }
}

@Composable
internal fun SettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    control: @Composable () -> Unit
) {
    val rowModifier = Modifier.fillMaxWidth().then(modifier)
        .padding(horizontal = 14.dp, vertical = 10.dp)
    val clickableModifier = if (onClick != null) rowModifier.clickable(onClick = onClick) else rowModifier
    Row(clickableModifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingTitleBlock(icon, title, subtitle, Modifier.weight(1f))
        control()
    }
}

@Composable
internal fun SwitchSettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().then(modifier)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SettingTitleBlock(icon, title, subtitle, Modifier.weight(1f))
        // The row owns the toggle; the switch only shows it, so one tap is one toggle.
        GlassSwitch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun ChevronControl() {
    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = SwitchbackMuted, modifier = Modifier.size(22.dp))
}

@Composable
internal fun ValueControl(text: String, chevron: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk, maxLines = 1)
        if (chevron) ChevronControl()
    }
}

/**
 * Screen 1j: Settings (Adapter, Polling, Alerts, Vehicle)
 */
@SuppressLint("MissingPermission")
@Composable
fun SettingsScreen(
    repository: TelemetryRepository,
    onBack: () -> Unit = {},
    onOpenScanner: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val profile by repository.vehicleProfile.collectAsState()
    val coachModel by repository.coachModel.collectAsState()
    val connectionState by repository.connectionManager.connectionState.collectAsState()
    val adapterInfo by repository.connectionManager.adapterInfo.collectAsState()
    val savedAdapter by repository.savedAdapter.collectAsState()
    val look = com.example.zoomies.ui.components.connectionLook(connectionState, savedAdapter != null)

    val backgroundLogging by repository.backgroundLoggingEnabled.collectAsState()
    val movingBackground by remember { DrivingMotion.movingEnabled(context) }.collectAsState()
    var fastInterleaving by rememberSaveable { mutableStateOf(true) }
    var pollingSpeedSlider by rememberSaveable { mutableStateOf(1f) }
    var showResetConfirm by rememberSaveable { mutableStateOf(false) }
    val compact = isLandscapeCompact()
    val bottomSpace = LocalNavSpace.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .horizontalSafeArea()
    ) {
        SwitchbackHeader(
            title = "Settings",
            onBack = onBack,
            compact = compact
        )

        Column(
            modifier = Modifier
                .padding(horizontal = 14.dp)
                .then(if (compact) Modifier.widthIn(max = 720.dp) else Modifier)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = bottomSpace + 12.dp)
                .align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Section 1: Adapter
            SettingsSection("Adapter", Modifier.riseIn(0)) {
                SettingRow(
                    icon = Icons.Default.Bluetooth,
                    title = "Bluetooth scanner",
                    subtitle = "Classic + BLE readers with live signal",
                    onClick = onOpenScanner
                ) { ChevronControl() }

                SettingsDivider()

                val isConnected = look.isLive
                SettingRow(
                    icon = Icons.Default.Link,
                    title = savedAdapter?.name ?: if (savedAdapter != null) "OBD adapter" else "No adapter set up",
                    subtitle = when {
                        isConnected -> "${look.detail} · ${adapterInfo.protocol}"
                        savedAdapter == null -> "Zoomies only connects to the reader you pick"
                        else -> look.detail
                    }
                ) {
                    when {
                        isConnected -> ValueControl("Live")
                        savedAdapter == null -> PillButton("Set up", onOpenScanner, kind = PillKind.QUIET)
                        else -> PillButton("Reconnect", { repository.reconnect() }, kind = PillKind.QUIET)
                    }
                }

                SettingsDivider()

                SettingRow(
                    icon = Icons.Default.Refresh,
                    title = "Reset Bluetooth link",
                    subtitle = "Clears the connection without rebooting your phone",
                    onClick = { showResetConfirm = true }
                ) {
                    PillButton("Reset", { showResetConfirm = true }, kind = PillKind.QUIET)
                }
            }

            // Section 2: Data Polling
            SettingsSection("Data", Modifier.riseIn(1)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = SwitchbackMuted, modifier = Modifier.size(22.dp).padding(top = 1.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "Polling interval", fontSize = 16.sp, lineHeight = 20.sp,
                                    fontWeight = FontWeight.SemiBold, color = SwitchbackInk, modifier = Modifier.weight(1f)
                                )
                                Text(
                                    if (pollingSpeedSlider > 0.6f) "Fastest" else if (pollingSpeedSlider > 0.3f) "Balanced" else "Safe",
                                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted
                                )
                            }
                            Text(
                                "How often live data is asked for",
                                fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted
                            )
                        }
                    }
                    GlassSlider(
                        value = pollingSpeedSlider,
                        onValueChange = { pollingSpeedSlider = it },
                        modifier = Modifier.fillMaxWidth().padding(start = 34.dp)
                    )
                }

                SettingsDivider()

                SwitchSettingRow(
                    icon = Icons.Default.Tune,
                    title = "Fast PID interleaving",
                    subtitle = "Speed, RPM and MAF every cycle; temps every 8th",
                    checked = fastInterleaving,
                    onCheckedChange = { fastInterleaving = it }
                )

                SettingsDivider()

                SwitchSettingRow(
                    icon = Icons.Default.Speed,
                    title = "Trip recording",
                    subtitle = if (profile.autoTripRecording) "Auto-starts when the engine starts · 5m engine-off" else "Start and finish manually on Trips screen",
                    checked = profile.autoTripRecording,
                    onCheckedChange = { isAuto -> repository.updateVehicleProfile(profile.copy(autoTripRecording = isAuto)) }
                )

                SettingsDivider()

                SwitchSettingRow(
                    icon = Icons.Default.Refresh,
                    title = "Background logging",
                    subtitle = "Keeps logging with the screen off while driving. Stops by itself when the car is off.",
                    checked = backgroundLogging,
                    onCheckedChange = { enable -> repository.setBackgroundLoggingEnabled(enable) }
                )

                SettingsDivider()

                SettingRow(
                    icon = Icons.Default.Speed,
                    title = "Speed limits",
                    subtitle = "BC map stored in the app, © OpenStreetMap contributors. It can be wrong or out of date: the signs always win."
                ) {}
            }

            // Section 3: Audio alerts
            SettingsSection("Audio alerts", Modifier.riseIn(2)) {
                SwitchSettingRow(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    title = "Dual-tone lugging alert",
                    subtitle = "A tone when the engine lugs, and the alarm when Android Auto turns red",
                    checked = profile.luggingAudioAlertsEnabled,
                    onCheckedChange = { enabled -> repository.updateVehicleProfile(profile.copy(luggingAudioAlertsEnabled = enabled)) }
                )
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp), horizontalArrangement = Arrangement.End) {
                    PillButton(
                        "Test sound",
                        { repository.luggingSoundManager.playLuggingWarningTestSound() },
                        kind = PillKind.QUIET,
                        icon = Icons.AutoMirrored.Filled.VolumeUp
                    )
                }

                SettingsDivider()

                SwitchSettingRow(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    title = "Shift tick on Android Auto",
                    subtitle = "Rising for a gear up, falling for a gear down",
                    checked = profile.coachShiftSoundsEnabled,
                    onCheckedChange = { enabled -> repository.updateVehicleProfile(profile.copy(coachShiftSoundsEnabled = enabled)) }
                )
                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp), horizontalArrangement = Arrangement.End) {
                    PillButton(
                        "Test sound",
                        { repository.coachSoundPlayer.playTestTick(profile.luggingAudioVolume * 0.5f) },
                        kind = PillKind.QUIET,
                        icon = Icons.AutoMirrored.Filled.VolumeUp
                    )
                }

                SettingsDivider()

                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, tint = SwitchbackMuted, modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "Coach limits",
                            fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk
                        )
                        Text(
                            "Coach limits learned from ${coachModel.tripCount} trips, ${"%.0f".format(coachModel.distanceKm)} km",
                            fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted
                        )
                    }
                }
            }

            // Section 4: Vehicle profile
            SettingsSection("Vehicle profile", Modifier.riseIn(3)) {
                SettingRow(icon = Icons.Default.DirectionsCar, title = "Car model", subtitle = null) {
                    ValueControl(profile.name)
                }

                SettingsDivider()

                SettingRow(icon = Icons.Default.Build, title = "Engine & transmission", subtitle = null) {
                    ValueControl("2.0L SkyActiv · 6MT")
                }

                SettingsDivider()

                SettingRow(icon = Icons.Default.Speed, title = "Target consumption", subtitle = null) {
                    ValueControl("%.1f L/100 km".format(profile.targetLPer100Km))
                }
            }

            BatterySettingsSection(repository)
            ShellReceiptSettingsSection(repository)
            TireSettingsSection(repository, profile)
            DetectionThresholdsSection(repository, profile)

            SettingsSection("Look and feel", Modifier.riseIn(4)) {
                SwitchSettingRow(
                    icon = Icons.Default.Wallpaper,
                    title = "Moving background",
                    subtitle = "The road rolls, tilts and replays drives while parked. It is always calm while you drive.",
                    checked = movingBackground,
                    onCheckedChange = { DrivingMotion.setMovingEnabled(context, it) }
                )
            }
        }
    }

    if (showResetConfirm) {
        GlassDialog(
            onDismissRequest = { showResetConfirm = false },
            title = "Reset Bluetooth Connection?",
            buttons = {
                PillButton("Cancel", { showResetConfirm = false }, kind = PillKind.QUIET)
                PillButton(
                    "Reset Link",
                    {
                        showResetConfirm = false
                        repository.connectionManager.disconnect()
                        repository.reconnect()
                    },
                    kind = PillKind.PRIMARY
                )
            }
        ) {
            Text(
                "This cleanly shuts down the active socket and resets the hardware transport layer.",
                fontSize = 15.sp,
                lineHeight = 21.sp,
                color = SwitchbackMuted
            )
        }
    }
}
