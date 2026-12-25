package com.example.zoomies.ui.screens.settings

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BrightnessHigh
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.zoomies.data.SavedAdapter
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.bluetooth.DeviceKind
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.GlassDialog
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.riseIn

/**
 * Battery options: screen-on while driving, the car-Bluetooth trigger, and the
 * "record drives while Zoomies is closed" companion pairing + background-location setup.
 */
@Composable
fun BatterySettingsSection(repository: TelemetryRepository) {
    val context = LocalContext.current
    val keepScreenOn by repository.keepScreenOnWhileDriving.collectAsState()
    val car by repository.carBluetooth.collectAsState()
    val startOnCarConnect by repository.startRecordingOnCarConnection.collectAsState()
    val weatherEnabled by repository.weatherLookupEnabled.collectAsState()
    val adapter by repository.savedAdapter.collectAsState()
    val paired by repository.bluetoothScanner.pairedDevices.collectAsState()
    var picking by remember { mutableStateOf(false) }

    var associationError by remember { mutableStateOf<String?>(null) }
    var associated by remember { mutableStateOf(repository.isCompanionAssociated()) }
    var offerDismissed by remember { mutableStateOf(repository.isCompanionOfferDismissed()) }

    LaunchedEffect(adapter) {
        associated = repository.isCompanionAssociated()
        offerDismissed = repository.isCompanionOfferDismissed()
        associationError = null
    }

    val associateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val saved = adapter
        if (saved == null) {
            associationError = "Choose your OBD adapter first."
            return@rememberLauncherForActivityResult
        }
        if (result.resultCode == Activity.RESULT_OK) {
            val record = repository.companionPairing.associationFromActivityResult(saved, result.data)
            if (record != null) repository.saveCompanionAssociation(record)
            associated = repository.isCompanionAssociated()
            if (!associated) {
                associationError = "Pairing was not completed. Turn on Location and make sure the adapter is plugged in."
            } else {
                associationError = null
            }
        } else {
            associationError = "Pairing was cancelled."
        }
    }

    fun startPairing() {
        val saved = adapter
        if (saved == null) {
            associationError = "Choose your OBD adapter first."
            return
        }
        associationError = null
        repository.companionPairing.startAssociation(
            adapter = saved,
            onIntentSender = { sender ->
                associateLauncher.launch(IntentSenderRequest.Builder(sender).build())
            },
            onAssociated = { record ->
                repository.saveCompanionAssociation(record)
                associated = true
                associationError = null
            },
            onFailure = { message ->
                associationError = message
                associated = repository.isCompanionAssociated()
            }
        )
    }

    fun hasFine(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackground(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    var fineGranted by remember { mutableStateOf(hasFine()) }
    var backgroundGranted by remember { mutableStateOf(hasBackground()) }

    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        backgroundGranted = hasBackground()
    }
    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        fineGranted = hasFine()
        if (fineGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackground()) {
            runCatching { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        }
    }

    fun requestBackgroundLocation() {
        if (!fineGranted) {
            fineLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !backgroundGranted) {
            backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    SettingsSection("Battery", Modifier.riseIn(3)) {
        if (adapter != null && !associated && !offerDismissed) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Record drives while Zoomies is closed",
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackInk
                )
                Text(
                    "Pair your adapter with Android so a drive can start even when Android has frozen " +
                        "Zoomies in the background. Each check takes a few seconds.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = SwitchbackMuted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Pair adapter", { startPairing() }, kind = PillKind.QUIET)
                    PillButton("Not now", {
                        repository.dismissCompanionOffer()
                        offerDismissed = true
                    }, kind = PillKind.QUIET)
                }
            }
            SettingsDivider()
        }

        Text(
            "GPS, the screen and Bluetooth checks run only while you drive. When the car is off " +
                "for 10 min Zoomies disconnects. With \"Record drives while closed\" paired, Android " +
                "wakes Zoomies every 5 min for the first 2 h, then every 15 min up to 24 h, then " +
                "every 30 min; each check takes a few seconds.",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = SwitchbackMuted,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )

        SettingsDivider()

        SwitchSettingRow(
            icon = Icons.Default.BrightnessHigh,
            title = "Keep screen on while driving",
            subtitle = "Only while live data is flowing",
            checked = keepScreenOn,
            onCheckedChange = { repository.setKeepScreenOnWhileDriving(it) }
        )

        SettingsDivider()

        SettingRow(
            icon = Icons.Default.Bluetooth,
            title = "Start with my car's Bluetooth",
            subtitle = "When your phone connects to the car's hands-free, Zoomies reconnects to the adapter straight away.",
            onClick = {
                repository.bluetoothScanner.refreshPairedDevices()
                picking = true
            }
        ) {
            ValueControl(car?.name ?: if (car != null) "Car" else "Off", chevron = true)
        }

        SettingsDivider()

        SwitchSettingRow(
            icon = Icons.Default.DirectionsCar,
            title = "Record when Android Auto connects",
            subtitle = "Wakes when Android Auto connects and starts recording as soon as your OBD " +
                "adapter connects — with your current tire, knock and polling settings. If " +
                "the adapter is not found or the engine never starts, no 0 km trip is saved.",
            checked = startOnCarConnect,
            onCheckedChange = { repository.setStartRecordingOnCarConnection(it) }
        )

        SettingsDivider()

        SwitchSettingRow(
            icon = Icons.Default.Cloud,
            title = "Attach weather to trips",
            subtitle = "One lookup per drive at the trip's coordinates: temperature, rain, wind and " +
                "pressure stay with the trip, so cold-air and wet-road fuel costs can be told " +
                "apart later. Off keeps the coordinates on the phone; a failed lookup simply " +
                "leaves the trip without weather.",
            checked = weatherEnabled,
            onCheckedChange = { repository.setWeatherLookupEnabled(it) }
        )

        SettingsDivider()

        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingTitleBlock(
                Icons.Default.History,
                "Record drives while Zoomies is closed",
                when {
                    associated -> "Paired with ${adapter?.name ?: "your adapter"}. Android can wake Zoomies for a short check."
                    adapter == null -> "Set up your OBD adapter first."
                    !repository.companionPairing.isSupported() -> "This phone does not support Android companion-device pairing."
                    else -> "Not paired. Pair the adapter with Android so a drive can start while Zoomies is closed."
                }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!associated) {
                    PillButton(
                        "Pair adapter with Android",
                        { startPairing() },
                        kind = PillKind.QUIET,
                        enabled = adapter != null && repository.companionPairing.isSupported()
                    )
                } else {
                    PillButton("Remove pairing", {
                        repository.clearCompanionAssociation()
                        associated = false
                    }, kind = PillKind.QUIET)
                }
            }
            associationError?.let {
                Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackAlert)
            }
        }

        SettingsDivider()

        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val stateText = when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ->
                    "Not needed on this Android version."
                backgroundGranted ->
                    "Allowed all the time. Closed-app trips keep their route map."
                fineGranted ->
                    "While using the app only. Closed-app trips record, but without a route map."
                else ->
                    "Location not granted. Closed-app trips record, but without a route map."
            }
            SettingTitleBlock(
                Icons.Default.LocationOn,
                "Route maps for drives started while closed",
                "$stateText Android only lets a closed-app service use location with \"Allow all the " +
                    "time\"; Zoomies uses GPS only while a trip is recording."
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !backgroundGranted) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PillButton("Allow location all the time", { requestBackgroundLocation() }, kind = PillKind.QUIET)
                }
            }
        }
    }

    if (picking) {
        val choices = paired.filter {
            !it.address.equals(adapter?.address, ignoreCase = true) && it.kind != DeviceKind.LIKELY_OBD
        }
        GlassDialog(
            onDismissRequest = { picking = false },
            title = "Your car's Bluetooth",
            buttons = {
                PillButton("Cancel", { picking = false }, kind = PillKind.QUIET)
                PillButton("Turn off", {
                    repository.setCarBluetooth(null)
                    picking = false
                }, kind = PillKind.QUIET)
            }
        ) {
            if (choices.isEmpty()) {
                Text("No paired devices found. Pair your phone with the car's hands-free first.", fontSize = 14.sp, lineHeight = 19.sp, color = SwitchbackMuted)
            }
            choices.forEach { d ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            repository.setCarBluetooth(SavedAdapter(d.address, false, d.name))
                            picking = false
                        }
                        .padding(horizontal = 6.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.material3.Icon(
                            Icons.Default.Bluetooth,
                            contentDescription = null,
                            tint = SwitchbackMuted,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(d.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
                    }
                }
            }
        }
    }
}
