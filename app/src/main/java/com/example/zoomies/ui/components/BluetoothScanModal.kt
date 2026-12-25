package com.example.zoomies.ui.components

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.bluetooth.DiscoveredBluetoothDevice
import com.example.zoomies.data.bluetooth.PairingFlow
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.alive.GlassIconButton
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.GlassSheet
import com.example.zoomies.ui.alive.LampDot
import com.example.zoomies.ui.alive.LocalMotion
import com.example.zoomies.ui.alive.MotionLevel
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.TextAction
import kotlinx.coroutines.delay

/**
 * Adapter setup sheet in glass.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothScanModal(
    repository: TelemetryRepository,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scanner = repository.bluetoothScanner
    val isScanning by scanner.isScanning.collectAsState()
    val discovered by scanner.discoveredDevices.collectAsState()
    val paired by scanner.pairedDevices.collectAsState()
    val bondingAddress by scanner.bondingAddress.collectAsState()
    val lastBondResult by scanner.lastBondResult.collectAsState()

    val connectionState by repository.connectionManager.connectionState.collectAsState()
    val failure by repository.connectionManager.failure.collectAsState()
    val nextRetryAt by repository.connectionManager.nextRetryAtMs.collectAsState()
    val savedAdapter by repository.savedAdapter.collectAsState()

    var bluetoothOn by remember { mutableStateOf(scanner.isBluetoothEnabled) }
    var permissionsOk by remember { mutableStateOf(hasScanPermissions(context)) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            bluetoothOn = scanner.isBluetoothEnabled
            permissionsOk = hasScanPermissions(context)
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionsOk = hasScanPermissions(context)
        if (permissionsOk) {
            repository.start()
            if (scanner.isBluetoothEnabled) scanner.startScan()
        }
    }
    val enableBtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        bluetoothOn = scanner.isBluetoothEnabled
        if (bluetoothOn && permissionsOk) scanner.startScan()
    }

    var connectRequested by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }
    var pendingConnect by remember { mutableStateOf<DiscoveredBluetoothDevice?>(null) }

    LaunchedEffect(bluetoothOn, permissionsOk) {
        if (bluetoothOn && permissionsOk) scanner.startScan()
    }
    DisposableEffect(Unit) { onDispose { scanner.stopScan() } }

    LaunchedEffect(lastBondResult) {
        val (addr, ok) = lastBondResult ?: return@LaunchedEffect
        val dev = pendingConnect
        if (ok && dev != null && dev.address.equals(addr, ignoreCase = true)) {
            repository.connectBluetooth(dev.address, dev.isBle)
            connectRequested = true
            pendingConnect = null
        }
    }

    val progress = PairingFlow.progress(connectionState, failure)
    LaunchedEffect(progress.done, connectRequested) {
        if (progress.done && connectRequested) {
            delay(1200L)
            onDismissRequest()
        }
    }

    val attemptVisible = connectRequested || connectionState != ConnectionState.DISCONNECTED || nextRetryAt != null
    val devices = PairingFlow.mergeDevices(paired, discovered, showAll)
    val hidden = PairingFlow.hiddenCount(paired, discovered)
    val look = connectionLook(connectionState, savedAdapter != null)
    val calm = LocalMotion.current != MotionLevel.FULL

    // One PRIMARY in the sheet, by state: blocking fix, retry, reconnect, a likely adapter, or search.
    val blocking = scanner.hasBluetoothHardware && (!permissionsOk || !bluetoothOn)
    val retryVisible = !blocking && attemptVisible && savedAdapter != null && !progress.done && (nextRetryAt != null || progress.failure != null)
    val primaryLikelyAddress = devices.firstOrNull { it.isLikelyObd && !it.address.equals(bondingAddress, ignoreCase = true) }?.address
    val useSearchPrimary = !blocking && permissionsOk && bluetoothOn && !attemptVisible &&
        savedAdapter == null && primaryLikelyAddress == null && !isScanning

    fun connectTo(device: DiscoveredBluetoothDevice) {
        if (!device.isBonded && !device.isBle) {
            pendingConnect = device
            if (!scanner.pair(device.address)) {
                pendingConnect = null
                repository.connectBluetooth(device.address, device.isBle)
                connectRequested = true
            }
        } else {
            repository.connectBluetooth(device.address, device.isBle)
            connectRequested = true
        }
    }

    GlassSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        tall = true
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxSize().horizontalSafeArea(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                LampDot(look.color, size = 12.dp)
                                Text(
                                    look.label,
                                    fontSize = 26.sp,
                                    lineHeight = 31.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SwitchbackInk
                                )
                            }
                            Text(look.detail, fontSize = 14.sp, lineHeight = 19.sp, color = SwitchbackMuted)
                            Text(
                                "Connect OBD adapter",
                                fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk
                            )
                            Text(
                                "Plug the adapter into the port under the dash, left of the steering column, and turn the ignition on.",
                                fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted
                            )
                        }
                        GlassIconButton(Icons.Default.Close, "Close", onDismissRequest, tint = SwitchbackMuted)
                    }
                }

                if (!scanner.hasBluetoothHardware) {
                    item {
                        GlassPanel(Modifier.fillMaxWidth()) {
                            NoticeRow(
                                title = "This phone has no Bluetooth",
                                body = "An OBD adapter can't be used on this device.",
                                action = null,
                                primary = false,
                                onAction = null
                            )
                        }
                    }
                } else {
                    if (!permissionsOk || !bluetoothOn) {
                        item {
                            GlassPanel(Modifier.fillMaxWidth(), spacing = 0.dp, padding = PaddingValues(vertical = 4.dp)) {
                                if (!permissionsOk) {
                                    NoticeRow(
                                        title = "Allow Bluetooth access",
                                        body = "Zoomies needs permission to find and connect to your adapter.",
                                        action = "Allow",
                                        primary = true,
                                        onAction = { permissionLauncher.launch(scanPermissions()) }
                                    )
                                }
                                if (!permissionsOk && !bluetoothOn) {
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
                                }
                                if (!bluetoothOn) {
                                    NoticeRow(
                                        title = "Bluetooth is off",
                                        body = "Turn it on to find your adapter.",
                                        action = "Turn on",
                                        primary = permissionsOk,
                                        onAction = {
                                            try {
                                                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                            } catch (_: Exception) {
                                                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                if (attemptVisible && savedAdapter != null) {
                    item {
                        GlassPanel(Modifier.fillMaxWidth()) {
                            ProgressContent(
                                adapterName = savedAdapter?.name ?: "OBD adapter",
                                progress = progress,
                                retryInSec = nextRetryAt?.let { ((it - now + 999) / 1000).coerceAtLeast(0) },
                                calm = calm,
                                onRetryNow = { repository.reconnect(); connectRequested = true },
                                onStop = { repository.disconnect(); connectRequested = false },
                                retryPrimary = retryVisible
                            )
                        }
                    }
                }

                savedAdapter?.let { saved ->
                    if (!attemptVisible) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionLabel("Your adapter")
                                GlassPanel(Modifier.fillMaxWidth()) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Icon(Icons.Default.Bluetooth, contentDescription = null, tint = SwitchbackMuted, modifier = Modifier.size(22.dp))
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(saved.name ?: "OBD adapter", fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
                                            Text(look.detail, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PillButton(
                                            "Reconnect",
                                            { repository.reconnect(); connectRequested = true },
                                            kind = if (blocking) PillKind.QUIET else PillKind.PRIMARY
                                        )
                                        PillButton("Forget", { repository.forgetAdapter(); connectRequested = false }, kind = PillKind.QUIET)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        SectionLabel(if (savedAdapter == null) "Choose your adapter" else "Use a different adapter")
                        if (isScanning) {
                            Text("Searching…", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted)
                        } else if (scanner.hasBluetoothHardware && permissionsOk && bluetoothOn) {
                            PillButton(
                                "Search again",
                                { scanner.startScan() },
                                kind = if (useSearchPrimary) PillKind.PRIMARY else PillKind.QUIET,
                                icon = Icons.Default.Refresh
                            )
                        }
                    }
                }

                if (isScanning && (devices.isEmpty() || !calm)) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (devices.isEmpty()) {
                                Text("Looking for adapters nearby…", fontSize = 14.sp, lineHeight = 19.sp, color = SwitchbackMuted)
                            }
                            // Moves only while parked; the words above say the same thing on the road.
                            if (!calm) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                                    color = SwitchbackRedBright,
                                    trackColor = Color.White.copy(alpha = 0.10f)
                                )
                            }
                        }
                    }
                }

                if (devices.isEmpty()) {
                    if (!isScanning) {
                        item {
                            Text(
                                "No adapters found. Check it's plugged in and its light is on, then search again.",
                                fontSize = 14.sp, lineHeight = 19.sp, color = SwitchbackMuted,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }
                    }
                } else {
                    item {
                        GlassPanel(Modifier.fillMaxWidth(), padding = PaddingValues(vertical = 4.dp), spacing = 0.dp) {
                            devices.forEachIndexed { index, device ->
                                if (index > 0) {
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
                                }
                                val isSaved = device.address.equals(savedAdapter?.address, ignoreCase = true)
                                DeviceRow(
                                    device = device,
                                    isSaved = isSaved,
                                    isPairing = device.address.equals(bondingAddress, ignoreCase = true),
                                    pairingFailed = lastBondResult?.let { (a, ok) -> !ok && a.equals(device.address, ignoreCase = true) } == true,
                                    isPrimary = device.address == primaryLikelyAddress && savedAdapter == null && !attemptVisible && !blocking,
                                    calm = calm,
                                    onClick = { connectTo(device) }
                                )
                            }
                        }
                    }
                }

                if (hidden > 0 || showAll) {
                    item {
                        TextAction(
                            text = if (showAll) "Show adapters only" else "Show all devices ($hidden hidden: headphones, phones, stereos)",
                            onClick = { showAll = !showAll }
                        )
                    }
                }

                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

private fun scanPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

private fun hasScanPermissions(context: android.content.Context): Boolean =
    scanPermissions().all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

@Composable
private fun NoticeRow(title: String, body: String, action: String?, primary: Boolean, onAction: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = SwitchbackAlert, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
            Text(body, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
        }
        if (action != null && onAction != null) {
            PillButton(action, onAction, kind = if (primary) PillKind.PRIMARY else PillKind.QUIET)
        }
    }
}

@Composable
private fun ProgressContent(
    adapterName: String,
    progress: PairingFlow.Progress,
    retryInSec: Long?,
    calm: Boolean,
    onRetryNow: () -> Unit,
    onStop: () -> Unit,
    retryPrimary: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Default.Bluetooth, contentDescription = null, tint = SwitchbackMuted, modifier = Modifier.size(22.dp))
            Text(adapterName, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
        }
        val current = progress.step.ordinal
        PairingFlow.Step.entries.forEach { step ->
            val i = step.ordinal
            val stuck = i == current && progress.failure != null
            val state = when {
                progress.done || i < current -> StepState.DONE
                stuck -> StepState.PROBLEM
                i == current -> StepState.ACTIVE
                else -> StepState.PENDING
            }
            StepRow(step.label, state, calm)
        }
        progress.failure?.let { f ->
            Text(f.title, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, color = SwitchbackAlert)
            Text(f.hint, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
        }
        if (!progress.done && (retryInSec != null || progress.failure != null)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (retryInSec != null) {
                    Text("Retrying in ${retryInSec}s", fontSize = 13.sp, color = SwitchbackMuted, modifier = Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                PillButton("Retry now", onRetryNow, kind = if (retryPrimary) PillKind.PRIMARY else PillKind.QUIET)
                PillButton("Stop", onStop, kind = PillKind.QUIET)
            }
        }
    }
}

/** Something is under way: a small spinner while parked, a steady lamp on the road. */
@Composable
private fun Working(calm: Boolean) {
    if (calm) LampDot(SwitchbackRedBright, size = 10.dp)
    else CircularProgressIndicator(color = SwitchbackRedBright, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
}

private enum class StepState { DONE, ACTIVE, PROBLEM, PENDING }

@Composable
private fun StepRow(label: String, state: StepState, calm: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
            when (state) {
                StepState.DONE -> Icon(Icons.Default.CheckCircle, contentDescription = "Done", tint = SwitchbackOk, modifier = Modifier.size(20.dp))
                StepState.ACTIVE -> Working(calm)
                StepState.PROBLEM -> Icon(Icons.Default.ErrorOutline, contentDescription = "Problem", tint = SwitchbackAlert, modifier = Modifier.size(20.dp))
                StepState.PENDING -> Box(
                    Modifier.size(12.dp).clip(CircleShape).border(2.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                )
            }
        }
        Text(
            label,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = if (state == StepState.ACTIVE || state == StepState.PROBLEM) FontWeight.Bold else FontWeight.Normal,
            color = if (state == StepState.PENDING) SwitchbackMuted else SwitchbackInk
        )
    }
}

@Composable
private fun DeviceRow(
    device: DiscoveredBluetoothDevice,
    isSaved: Boolean,
    isPairing: Boolean,
    pairingFailed: Boolean,
    isPrimary: Boolean,
    calm: Boolean,
    onClick: () -> Unit
) {
    val needsPairing = !device.isBonded && !device.isBle
    val subtitle = when {
        isPairing -> "Pairing… if asked for a PIN, try 1234 or 0000"
        pairingFailed -> "Pairing didn't finish. Tap to try again (PIN 1234 or 0000)"
        isSaved -> "Your saved adapter"
        device.isLikelyObd && device.isBonded -> "OBD adapter · paired"
        device.isLikelyObd -> "Looks like an OBD adapter"
        device.isBonded -> "Paired"
        else -> "Nearby device"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isPairing) { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SignalStrengthBars(device.signalBars)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(device.name, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk, maxLines = 2)
            Text(subtitle, fontSize = 13.sp, lineHeight = 18.sp, color = if (pairingFailed) SwitchbackAlert else SwitchbackMuted)
        }
        if (isPairing) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Working(calm)
                Text("Pairing…", fontSize = 13.sp, color = SwitchbackMuted)
            }
        } else {
            PillButton(
                if (needsPairing) "Pair" else "Connect",
                onClick,
                kind = if (isPrimary) PillKind.PRIMARY else PillKind.QUIET
            )
        }
    }
}

@Composable
private fun SignalStrengthBars(bars: Int) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier.height(14.dp)
    ) {
        listOf(4.dp, 7.dp, 10.dp, 14.dp).forEachIndexed { index, height ->
            val color = when {
                bars == 0 -> Color.White.copy(alpha = 0.18f)
                index >= bars -> Color.White.copy(alpha = 0.18f)
                bars >= 3 -> SwitchbackOk
                else -> SwitchbackMuted
            }
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(height)
                    .clip(RoundedCornerShape(1.dp))
                    .background(color)
            )
        }
    }
}
