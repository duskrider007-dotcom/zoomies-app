package com.example.zoomies.ui.screens.diagnostics

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.mode22.ExplorerPhase
import com.example.zoomies.data.mode22.ExplorerResult
import com.example.zoomies.data.mode22.Mode22Preconditions
import com.example.zoomies.data.mode22.Mode22Preset
import com.example.zoomies.data.mode22.Mode22Protocol
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.theme.SwitchbackAccent
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.theme.SwitchbackPine
import com.example.zoomies.ui.alive.FieldShape
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.LampDot
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.TextAction
import com.example.zoomies.ui.alive.glass
import com.example.zoomies.ui.alive.glassFieldColors
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.SectionLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** The guided watch-log session, from the task brief. Durations are seconds. */
private data class SessionStep(val label: String, val seconds: Int)

private val SESSION_STEPS = listOf(
    SessionStep("Warm idle", 60),
    SessionStep("Hold 1500 rpm", 20),
    SessionStep("Hold 2500 rpm", 20),
    SessionStep("Hold 3500 rpm", 10),
    SessionStep("Back to idle", 30),
    SessionStep("A/C on", 20),
    SessionStep("A/C off", 20)
)

/**
 * Diagnostics tab: Mode 22 DID explorer.
 *
 * Read-only by construction: the only vehicle service it sends is 0x22
 * ReadDataByIdentifier. Scans run in chunks so normal live data still updates between them.
 */
@Composable
internal fun Mode22ExplorerTabContent(
    repository: TelemetryRepository,
    compact: Boolean
) {
    val explorer = repository.mode22Explorer
    val state by explorer.state.collectAsState()
    val positives by explorer.positives.collectAsState()
    val readings by repository.sensorReadings.collectAsState()
    val connectionState by repository.connectionManager.connectionState.collectAsState()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(Unit) { explorer.loadLatestScan() }

    val rpm = readings[ObdPid.ENGINE_RPM]
    val speed = readings[ObdPid.VEHICLE_SPEED]
    val preconditions = Mode22Preconditions.evaluate(
        adapterConnected = connectionState == ConnectionState.CONNECTED,
        rpmValue = rpm?.rawValue,
        rpmTimestampMs = rpm?.timestamp,
        speedValue = speed?.rawValue,
        speedTimestampMs = speed?.timestamp,
        nowMs = System.currentTimeMillis()
    )

    var preset by rememberSaveable { mutableStateOf(Mode22Preset.QUICK) }
    var search by rememberSaveable { mutableStateOf("") }

    // A loaded/resumable scan owns its preset; keep the selection in step with it.
    LaunchedEffect(state.preset, state.canResume) {
        if (state.canResume) preset = state.preset
    }

    val filtered = positives.filter { result ->
        search.isBlank() ||
            result.didHex.contains(search.trim(), ignoreCase = true) ||
            result.knownLabel?.contains(search.trim(), ignoreCase = true) == true
    }

    val busyScanning = state.phase == ExplorerPhase.SCANNING
    val busyWatching = state.isWatching
    val canStart = preconditions.ready && !busyScanning && !busyWatching
    val progress = if (state.totalDids > 0) {
        state.completedDids.toFloat() / state.totalDids
    } else 0f

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = LocalNavSpace.current + 16.dp)
    ) {
        item { ExplorerIntroCard(compact) }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(1)) {
                SectionLabel("Preconditions")
                Spacer(Modifier.height(2.dp))
                StatusLine(
                    text = if (preconditions.adapterConnected) "Adapter connected" else "Adapter not connected",
                    ok = preconditions.adapterConnected
                )
                StatusLine(
                    text = preconditions.rpm?.let { "RPM ${it.toInt()}" } ?: "RPM —",
                    ok = preconditions.engineRunning
                )
                StatusLine(
                    text = preconditions.speedKph?.let { "Speed ${it.toInt()}" } ?: "Speed —",
                    ok = preconditions.parked
                )
                if (preconditions.message != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        preconditions.message,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = SwitchbackAccent
                    )
                }

                Spacer(Modifier.height(8.dp))
                SectionLabel("Ranges")
                PresetRow(
                    title = "Quick",
                    subtitle = "0x0000–0x1FFF · 0xDD00–0xDDFF · 0xF400–0xF4FF",
                    selected = preset == Mode22Preset.QUICK,
                    enabled = !busyScanning && !busyWatching,
                    onSelect = { preset = Mode22Preset.QUICK }
                )
                PresetRow(
                    title = "Extended",
                    subtitle = "Quick + 0x2000–0x3FFF · 0xE000–0xEFFF",
                    selected = preset == Mode22Preset.EXTENDED,
                    enabled = !busyScanning && !busyWatching,
                    onSelect = { preset = Mode22Preset.EXTENDED }
                )
                Text(
                    "Quick: ${Mode22Protocol.count(Mode22Preset.QUICK)} DIDs · " +
                        "Extended: ${Mode22Protocol.count(Mode22Preset.EXTENDED)} DIDs. " +
                        "0xF40C should match live RPM.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = SwitchbackMuted
                )

                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (busyScanning) {
                        PillButton(
                            text = "Pause",
                            onClick = { explorer.pauseScan() },
                            modifier = Modifier.weight(1f),
                            kind = PillKind.QUIET
                        )
                        PillButton(
                            text = "Cancel",
                            onClick = { explorer.cancelScan() },
                            modifier = Modifier.weight(1f),
                            kind = PillKind.WARNING
                        )
                    } else {
                        PillButton(
                            text = "Start scan",
                            onClick = { explorer.startScan(preset) },
                            modifier = Modifier.weight(1f),
                            kind = PillKind.PRIMARY,
                            icon = Icons.Default.PlayArrow,
                            enabled = canStart
                        )
                        if (state.canResume) {
                            PillButton(
                                text = "Resume",
                                onClick = { explorer.resumeScan() },
                                modifier = Modifier.weight(1f),
                                kind = PillKind.QUIET,
                                enabled = preconditions.ready && !busyWatching
                            )
                        }
                    }
                }
                if (!preconditions.ready && !busyScanning) {
                    Text(
                        "Scan stays disabled until the adapter is connected, RPM ≥ 400 and speed is 0.",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = SwitchbackMuted
                    )
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(2)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionLabel("Scan progress")
                    Text(
                        "${state.completedDids} / ${state.totalDids}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = SwitchbackInk
                    )
                }
                // A thin red line in a dark slot, filled to the scan's share.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.Black.copy(alpha = 0.40f))
                ) {
                    val fraction = progress.coerceIn(0f, 1f)
                    if (fraction > 0f) {
                        Box(
                            Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(SwitchbackPine)
                        )
                    }
                }
                Text(
                    state.statusMessage,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = if (state.pauseReason != null) SwitchbackAccent else SwitchbackMuted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricText("Positive", state.positiveCount.toString(), SwitchbackOk)
                    MetricText("Negative", state.negativeCount.toString(), SwitchbackInk)
                    MetricText("No data", state.noDataCount.toString(), SwitchbackMuted)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    MetricText("Unanswered", state.timeoutCount.toString(), SwitchbackAccent)
                    MetricText("Error", state.errorCount.toString(), SwitchbackAlert)
                }
                Text(
                    buildString {
                        state.currentDid?.let { append("Now: ${Mode22Protocol.didHex(it)} · ") }
                        append("${String.format(Locale.US, "%.1f", state.didsPerSecond)} DIDs/s")
                        state.etaMs?.let { append(" · ETA ${formatDuration(it)}") }
                        append(" · elapsed ${formatDuration(state.elapsedMs)}")
                    },
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = SwitchbackMuted
                )
                state.scanFilePath?.let { path ->
                    Text(
                        "files/mode22/${File(path).name}",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = SwitchbackMuted
                    )
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                SectionLabel("Watch log")
                Text(
                    "After a scan, record every positive DID round-robin while following the session below. " +
                        "A second CSV keeps the normal live PIDs at ~2 Hz for correlation.",
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = SwitchbackMuted
                )
                if (state.isWatching) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LampDot(SwitchbackOk)
                        Text(
                            "Recording · ${formatDuration(state.watchElapsedMs)} · " +
                                "${state.watchSamples} DID samples",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = SwitchbackOk
                        )
                    }
                    val rates = state.watchDidRates.entries.sortedBy { it.key }.take(6)
                    if (rates.isNotEmpty()) {
                        Text(
                            rates.joinToString("  ") { (did, rate) ->
                                "${Mode22Protocol.didHex(did)} ${String.format(Locale.US, "%.1f", rate)}/s"
                            } + if (state.watchDidRates.size > rates.size) "  +${state.watchDidRates.size - rates.size} more" else "",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = SwitchbackMuted
                        )
                    }
                    PillButton(
                        text = "Stop recording",
                        onClick = { explorer.stopWatch() },
                        kind = PillKind.QUIET
                    )
                } else {
                    PillButton(
                        text = if (positives.isEmpty()) "Record watch log (scan first)"
                        else "Record watch log (${positives.size} DIDs)",
                        onClick = { explorer.startWatch() },
                        kind = PillKind.QUIET,
                        enabled = positives.isNotEmpty() && !busyScanning && preconditions.adapterConnected
                    )
                }

                SectionLabel("Session")
                Text(
                    "Warm idle 60 s → 1500 rpm 20 s → 2500 rpm 20 s → 3500 rpm 10 s → " +
                        "idle 30 s → A/C on 20 s → A/C off 20 s → optional short drive.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = SwitchbackMuted
                )
                SessionStepTimer(compact)

                state.watchSamplesPath?.let { path ->
                    Text(
                        "files/mode22/${File(path).name} · ${File(path).name.removeSuffix(".csv")}-pids.csv",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        color = SwitchbackMuted
                    )
                }
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionLabel("Positive DIDs (${positives.size})")
                    if (state.negativeCount + state.noDataCount > 0) {
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            "${state.negativeCount} negative · ${state.noDataCount} no-data",
                            fontSize = 12.sp,
                            color = SwitchbackMuted
                        )
                    }
                }
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it.take(16) },
                    label = { Text("Filter DID hex or known name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = FieldShape,
                    colors = glassFieldColors()
                )
                if (positives.isEmpty()) {
                    Text(
                        "No positive DIDs yet. Start a Quick scan with the engine warm.",
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        color = SwitchbackMuted
                    )
                }
            }
        }

        items(filtered, key = { it.did }) { result ->
            DidResultRow(result)
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth()) {
                SectionLabel("Export")
                Text(
                    "Share a ZIP of the scan JSON and watch CSVs. The files stay in the app's " +
                        "private storage for a direct pull:",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = SwitchbackMuted
                )
                Text(
                    "adb exec-out run-as com.example.zoomies tar cf - files/mode22",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = SwitchbackInk
                )
                PillButton(
                    text = "Share scan + watch (ZIP)",
                    onClick = {
                        coroutineScope.launch {
                            val zip = withContext(Dispatchers.IO) { explorer.exportZip(context.cacheDir) }
                            if (zip == null) {
                                Toast.makeText(context, "Nothing to export yet", Toast.LENGTH_SHORT).show()
                            } else {
                                shareExplorerZip(context, zip)
                            }
                        }
                    },
                    kind = PillKind.QUIET,
                    enabled = state.scanFilePath != null || state.watchSamplesPath != null
                )
            }
        }
    }
}

@Composable
private fun ExplorerIntroCard(compact: Boolean) {
    GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(0)) {
        SectionLabel("Mode 22 explorer")
        Text(
            "Find the Mazda PCM's manufacturer-specific DIDs. Park with the engine running and " +
                "warm, and keep the phone on charge. The scan is read-only (service 22 only) and " +
                "normal live data pauses while each chunk runs, then resumes between chunks.",
            fontSize = 15.sp,
            lineHeight = 20.sp,
            color = SwitchbackInk
        )
        Text(
            "An unsupported DID normally answers 7F 22 31 quickly. Positive answers are saved " +
                "with their raw bytes so they can be correlated offline.",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = SwitchbackMuted
        )
    }
}

@Composable
private fun PresetRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .glass(RoundedCornerShape(14.dp), selected = selected)
            .clickable(enabled = enabled) { onSelect() }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = selected,
            onCheckedChange = { if (it) onSelect() },
            enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = SwitchbackPine)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
            Text(subtitle, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = SwitchbackMuted)
        }
    }
}

@Composable
private fun StatusLine(text: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        LampDot(if (ok) SwitchbackOk else SwitchbackAlert)
        Text(
            text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = SwitchbackInk,
            maxLines = 1
        )
    }
}

@Composable
private fun MetricText(label: String, value: String, color: Color) {
    Column {
        Text(value, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, color = color)
        Text(label, fontSize = 12.sp, lineHeight = 16.sp, color = SwitchbackMuted)
    }
}

@Composable
private fun DidResultRow(result: ExplorerResult) {
    GlassPanel(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Text(
                    "DID ${result.didHex}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = SwitchbackInk
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${result.byteCount} byte${if (result.byteCount == 1) "" else "s"}",
                    fontSize = 13.sp,
                    color = SwitchbackMuted
                )
            }
            result.knownLabel?.let { label ->
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .glass(com.example.zoomies.ui.alive.PillShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk, maxLines = 1)
                }
            }
        }
        Text(
            hexSpaced(result.dataHex),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontFamily = FontFamily.Monospace,
            color = SwitchbackInk
        )
        result.knownValue?.let { value ->
            Text(value, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
        }
    }
}

@Composable
private fun SessionStepTimer(compact: Boolean) {
    var running by rememberSaveable { mutableStateOf(false) }
    var stepIndex by rememberSaveable { mutableStateOf(0) }
    var remainingSec by remember { mutableStateOf(SESSION_STEPS[0].seconds) }

    LaunchedEffect(running, stepIndex) {
        if (!running) return@LaunchedEffect
        val step = SESSION_STEPS[stepIndex]
        val endMs = System.currentTimeMillis() + step.seconds * 1000L
        while (running) {
            val left = ((endMs - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)
            remainingSec = left.toInt()
            if (left == 0L) {
                if (stepIndex < SESSION_STEPS.lastIndex) {
                    stepIndex++
                } else {
                    running = false
                }
                break
            }
            delay(250)
        }
    }

    val step = SESSION_STEPS[stepIndex]
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.24f))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
            Text(
                "Step ${stepIndex + 1} of ${SESSION_STEPS.size} · ${step.label}",
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackInk
            )
            Text(
                if (running) "${remainingSec.coerceAtLeast(0)} s remaining" else "${step.seconds} s",
                fontSize = 13.sp,
                color = SwitchbackMuted
            )
        }
        TextAction(if (running) "Pause" else "Start", onClick = { running = !running })
        TextAction(
            "Next",
            onClick = {
                running = false
                stepIndex = if (stepIndex < SESSION_STEPS.lastIndex) stepIndex + 1 else 0
                remainingSec = SESSION_STEPS[stepIndex].seconds
            }
        )
        if (!compact) {
            TextAction(
                "Reset",
                onClick = {
                    running = false
                    stepIndex = 0
                    remainingSec = SESSION_STEPS[0].seconds
                }
            )
        }
    }
}

/** Formats a byte string as spaced hex, truncated so a long reply cannot flood the row. */
private fun hexSpaced(hex: String?): String {
    val bytes = Mode22Protocol.hexToBytes(hex)
    if (bytes.isEmpty()) return "(no data bytes)"
    val shown = bytes.take(40).joinToString(" ") { String.format(Locale.US, "%02X", it) }
    return if (bytes.size > 40) "$shown … (${bytes.size} bytes)" else shown
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSec / 60
    val seconds = totalSec % 60
    return if (minutes > 0) "${minutes}m ${seconds}s" else "${seconds}s"
}

/** Shares the export ZIP through the app's existing FileProvider (`cache/trip_exports`). */
private fun shareExplorerZip(context: Context, zip: File) {
    try {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", zip)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData(ClipDescription("Mode 22 export", arrayOf("application/zip")), ClipData.Item(uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Export Mode 22 data"))
    } catch (e: Exception) {
        Toast.makeText(context, "Export error: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
