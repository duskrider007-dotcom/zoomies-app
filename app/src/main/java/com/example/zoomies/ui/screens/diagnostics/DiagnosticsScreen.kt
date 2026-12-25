package com.example.zoomies.ui.screens.diagnostics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.diagnostics.FreezeFrameSnapshot
import com.example.zoomies.data.diagnostics.DiagnosticEntryKind
import com.example.zoomies.data.diagnostics.DiagnosticHistoryEntry
import com.example.zoomies.data.model.ReadinessMonitor
import com.example.zoomies.data.model.fuelSystemStatusLabel
import com.example.zoomies.data.model.DtcCode
import com.example.zoomies.data.model.DtcSeverity
import com.example.zoomies.theme.SwitchbackAccent
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackIce
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.alive.GlassDialog
import com.example.zoomies.ui.alive.GlassIconButton
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.GlassTabs
import com.example.zoomies.ui.alive.LampDot
import com.example.zoomies.ui.alive.LocalMotion
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.MotionLevel
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.glass
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.SectionLabel
import com.example.zoomies.ui.components.SwitchbackHeader
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DiagnosticTab(val label: String) {
    DTC("Codes"),
    EMISSIONS("Emissions"),
    FREEZE_FRAME("Freeze frame"),
    MODE_06("Mode 06 / Misfires"),
    ECU_INFO("ECU Info"),
    EXPLORER("Explorer")
}

/**
 * Screen 1f: Diagnostics (Scan Only on Request)
 * Styled according to Switchback light mode design.
 */
@Composable
fun DiagnosticsScreen(
    repository: TelemetryRepository,
    onBack: () -> Unit = {},
    showBack: Boolean = true,
    modifier: Modifier = Modifier,
    initialTab: DiagnosticTab? = null
) {
    val coroutineScope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableStateOf(initialTab ?: DiagnosticTab.DTC) }
    val compact = isLandscapeCompact()

    // A debug deep link (EXPLORER) asks for a specific tab once the screen is composed.
    LaunchedEffect(initialTab) {
        if (initialTab != null && selectedTab != initialTab) selectedTab = initialTab
    }

    val scanResult by repository.dtcManager.scanResult.collectAsState()
    val freezeFrame by repository.freezeFrameManager.freezeFrame.collectAsState()
    val isFreezeLoading by repository.freezeFrameManager.isLoading.collectAsState()
    val mode06Results by repository.mode06Manager.testResults.collectAsState()
    val misfireSummaries by repository.mode06Manager.misfireSummaries.collectAsState()
    val isMode06Loading by repository.mode06Manager.isLoading.collectAsState()
    val mode06Status by repository.mode06Manager.statusMessage.collectAsState()
    val ecuInfo by repository.ecuInfoManager.ecuInfo.collectAsState()
    val isEcuLoading by repository.ecuInfoManager.isLoading.collectAsState()
    val scanHistory by repository.diagnosticHistoryStore.history.collectAsState()

    LaunchedEffect(Unit) { repository.diagnosticHistoryStore.ensureLoaded() }

    var showClearDialog by rememberSaveable { mutableStateOf(false) }

    val allCodes = scanResult.storedCodes + scanResult.pendingCodes + scanResult.permanentCodes
    val tabs = DiagnosticTab.entries

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .horizontalSafeArea()
    ) {
        SwitchbackHeader(
            title = "Diagnostics",
            onBack = if (showBack) onBack else null,
            compact = compact
        )

        GlassTabs(
            labels = tabs.map { it.label },
            selected = tabs.indexOf(selectedTab).coerceAtLeast(0),
            onSelect = { selectedTab = tabs[it] },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = if (compact) 2.dp else 4.dp),
            scrolls = true
        )

        Spacer(modifier = Modifier.height(if (compact) 6.dp else 10.dp))

        // Landscape reads best as one centred column: 720 dp keeps line lengths sane.
        Box(
            modifier = Modifier
                .padding(horizontal = 14.dp)
                .then(if (compact) Modifier.widthIn(max = 720.dp).fillMaxSize() else Modifier.fillMaxSize())
                .align(Alignment.CenterHorizontally)
        ) {
            when (selectedTab) {
                DiagnosticTab.DTC -> {
                    DtcTabContent(
                        scanResult = scanResult,
                        allCodes = allCodes,
                        history = scanHistory,
                        onScanClick = { coroutineScope.launch { repository.dtcManager.scanDtc() } },
                        onClearClick = { showClearDialog = true },
                        onNavigateToMode06 = { selectedTab = DiagnosticTab.MODE_06 }
                    )
                }

                DiagnosticTab.EMISSIONS -> {
                    EmissionsTabContent(
                        scanResult = scanResult,
                        onRefresh = { coroutineScope.launch { repository.dtcManager.scanDtc() } }
                    )
                }

                DiagnosticTab.FREEZE_FRAME -> {
                    FreezeFrameTabContent(
                        snapshot = freezeFrame,
                        isLoading = isFreezeLoading,
                        onRefresh = { coroutineScope.launch { repository.freezeFrameManager.readFreezeFrame() } }
                    )
                }

                DiagnosticTab.MODE_06 -> {
                    Mode06TabContent(
                        results = mode06Results,
                        misfireSummaries = misfireSummaries,
                        isLoading = isMode06Loading,
                        status = mode06Status,
                        onRefresh = { coroutineScope.launch { repository.mode06Manager.readMode06Monitors() } }
                    )
                }

                DiagnosticTab.ECU_INFO -> {
                    EcuInfoTabContent(
                        ecuInfo = ecuInfo,
                        isLoading = isEcuLoading,
                        onRefresh = { coroutineScope.launch { repository.ecuInfoManager.readEcuIdentifiers() } }
                    )
                }

                DiagnosticTab.EXPLORER -> {
                    Mode22ExplorerTabContent(
                        repository = repository,
                        compact = compact
                    )
                }
            }
        }
    }

    if (showClearDialog) {
        GlassDialog(
            onDismissRequest = { showClearDialog = false },
            title = "Clear Fault Codes?",
            buttons = {
                PillButton(
                    text = "Cancel",
                    onClick = { showClearDialog = false },
                    kind = PillKind.QUIET
                )
                PillButton(
                    text = "Clear Codes",
                    onClick = {
                        showClearDialog = false
                        coroutineScope.launch { repository.dtcManager.clearDtc() }
                    },
                    kind = PillKind.WARNING,
                    icon = Icons.Default.Delete
                )
            }
        ) {
            Text(
                "This executes OBD Mode 04 to erase stored/pending DTC codes and turn off the Check Engine Light. It will also reset I/M readiness monitors.\n\nEnsure engine is ON or ignition in RUN.",
                color = SwitchbackMuted,
                fontSize = 15.sp,
                lineHeight = 20.sp
            )
        }
    }
}

private val RowDividerColor = Color.White.copy(alpha = 0.07f)

@Composable
private fun ThinDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .drawBehind { drawRect(RowDividerColor) }
    )
}

@Composable
private fun StatusWords(dot: Color, words: String, wordsColor: Color = SwitchbackInk) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LampDot(dot)
        Text(words, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = wordsColor, maxLines = 1)
    }
}

@Composable
private fun RefreshAction(description: String, loading: Boolean, onRefresh: () -> Unit) {
    if (loading) {
        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = SwitchbackRedBright, strokeWidth = 2.dp)
        }
    } else {
        GlassIconButton(Icons.Default.Refresh, description, onClick = onRefresh)
    }
}

// -------------------------------------------------------------------------------------------------
// Sub-Tab 1: DTC Fault Codes
// -------------------------------------------------------------------------------------------------
@Composable
private fun DtcTabContent(
    scanResult: com.example.zoomies.data.diagnostics.DiagnosticScanResult,
    allCodes: List<DtcCode>,
    history: List<DiagnosticHistoryEntry> = emptyList(),
    onScanClick: () -> Unit,
    onClearClick: () -> Unit,
    onNavigateToMode06: () -> Unit = {}
) {
    val notScanned = scanResult.lastScanTimestamp <= 0
    val codeCount = when (allCodes.size) {
        0 -> "No codes"
        1 -> "1 code"
        else -> "${allCodes.size} codes"
    }
    val heroWords = when {
        notScanned -> "Not scanned yet"
        scanResult.milStatus -> "Check engine is on"
        else -> codeCount
    }
    // The light and the codes are two facts; the headline says one, this line the other.
    val secondFact = when {
        notScanned -> null
        scanResult.milStatus -> codeCount
        else -> "Check engine light is off"
    }
    val lampColor = when {
        notScanned -> SwitchbackMuted
        scanResult.milStatus -> SwitchbackAlert
        allCodes.isEmpty() -> SwitchbackOk
        else -> SwitchbackAccent
    }
    val scannedText = if (scanResult.lastScanTimestamp > 0) {
        val scannedAt = Date(scanResult.lastScanTimestamp)
        if (com.example.zoomies.data.diagnostics.Mode06Schedule.sameLocalDay(scanResult.lastScanTimestamp, System.currentTimeMillis())) {
            "Last scanned at ${SimpleDateFormat("h:mm a", Locale.getDefault()).format(scannedAt)}"
        } else {
            "Last scanned ${SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(scannedAt)}"
        }
    } else {
        "Codes are read only when you ask."
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = LocalNavSpace.current + 16.dp)
    ) {
        // The answer first, standing on the road with no panel around it.
        item {
            Column(modifier = Modifier.fillMaxWidth().riseIn(0).padding(top = 6.dp, bottom = 2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    LampDot(lampColor, modifier = Modifier.size(22.dp))
                    Text(
                        text = heroWords,
                        fontSize = 32.sp,
                        lineHeight = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (scanResult.milStatus && !notScanned) SwitchbackAlert else SwitchbackInk
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                if (secondFact != null) {
                    Text(
                        text = secondFact,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SwitchbackInk,
                        modifier = Modifier.padding(start = 38.dp)
                    )
                }
                Text(
                    text = scannedText,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = SwitchbackMuted,
                    modifier = Modifier.padding(start = 38.dp)
                )
                if (allCodes.isEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Ready when you are — tap Scan codes to read stored, pending and permanent codes.",
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        color = SwitchbackMuted,
                        modifier = Modifier.padding(start = 38.dp)
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().riseIn(1),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PillButton(
                    text = if (scanResult.isScanning) "Reading codes" else "Scan codes",
                    onClick = onScanClick,
                    modifier = Modifier.weight(1.3f),
                    kind = PillKind.PRIMARY,
                    icon = Icons.Default.Search,
                    enabled = !scanResult.isScanning
                )
                PillButton(
                    text = "Clear codes",
                    onClick = onClearClick,
                    modifier = Modifier.weight(1f),
                    kind = PillKind.WARNING,
                    icon = Icons.Default.Delete,
                    enabled = !scanResult.isScanning && allCodes.isNotEmpty()
                )
            }
        }

        val hasMisfireCode = allCodes.any { it.code.startsWith("P030") }
        if (hasMisfireCode) {
            item {
                GlassPanel(onClick = onNavigateToMode06, modifier = Modifier.fillMaxWidth().riseIn(2)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.Speed, contentDescription = null, tint = SwitchbackAlert, modifier = Modifier.size(22.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Cylinder misfire detected",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp,
                                color = SwitchbackInk
                            )
                            Text(
                                text = "Tap here to view Mode 06 per-cylinder misfire counters →",
                                fontSize = 14.sp,
                                lineHeight = 19.sp,
                                color = SwitchbackMuted
                            )
                        }
                    }
                }
            }
        }

        if (allCodes.isNotEmpty()) {
            itemsIndexed(
                items = allCodes,
                key = { index, dtc ->
                    val kind = when {
                        dtc.isPermanent -> "perm"
                        dtc.isPending -> "pend"
                        else -> "conf"
                    }
                    "${kind}_${dtc.code}_$index"
                }
            ) { _, dtc ->
                DtcItemCard(dtc = dtc, onInspectMisfires = onNavigateToMode06)
            }
        }

        // Everything persisted, newest first: a scan stays useful after a restart.
        if (history.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SectionLabel("Scan history")
                    Text(
                        text = "Newest first, tap to expand",
                        fontSize = 13.sp,
                        color = SwitchbackMuted,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            item {
                GlassPanel(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), spacing = 0.dp) {
                    history.forEachIndexed { index, entry ->
                        if (index > 0) ThinDivider()
                        ScanHistoryRow(entry = entry)
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Sub-Tab 2: I/M Emissions Readiness
// -------------------------------------------------------------------------------------------------
@Composable
private fun EmissionsTabContent(
    scanResult: com.example.zoomies.data.diagnostics.DiagnosticScanResult,
    onRefresh: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = LocalNavSpace.current + 16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().riseIn(0),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SectionLabel("Status since DTC reset (Mode 01 PID 01)", modifier = Modifier.weight(1f))
                RefreshAction("Refresh", loading = false, onRefresh = onRefresh)
            }
        }
        item {
            GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(1), padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), spacing = 0.dp) {
                if (scanResult.readinessMonitors.isEmpty()) {
                    Text(
                        "No readiness monitors reported yet.",
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        color = SwitchbackMuted,
                        modifier = Modifier.padding(vertical = 10.dp)
                    )
                } else {
                    scanResult.readinessMonitors.forEachIndexed { index, monitor ->
                        if (index > 0) ThinDivider()
                        ReadinessMonitorRow(monitor = monitor)
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Sub-Tab 3: Freeze Frame (Mode 02)
// -------------------------------------------------------------------------------------------------
@Composable
private fun FreezeFrameTabContent(
    snapshot: FreezeFrameSnapshot,
    isLoading: Boolean,
    onRefresh: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = LocalNavSpace.current + 16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().riseIn(0),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SectionLabel("Mode 02 freeze frame fault snapshot", modifier = Modifier.weight(1f))
                RefreshAction("Refresh", loading = isLoading, onRefresh = onRefresh)
            }
        }

        if (snapshot.dtcCode == null) {
            item {
                GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(1)) {
                    Text(
                        text = "No freeze frame stored — ${snapshot.statusMessage}",
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        color = SwitchbackMuted
                    )
                }
            }
        } else {
            item {
                GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(1)) {
                    Text(
                        text = "Trigger code: ${snapshot.dtcCode}",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = SwitchbackAlert
                    )
                    Text(
                        text = "Captured when fault criteria were first met.",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = SwitchbackMuted
                    )
                }
            }
            item {
                val params = buildList {
                    snapshot.speedKmh?.let { add("Vehicle Speed" to "${it.toInt()} km/h") }
                    snapshot.rpm?.let { add("Engine RPM" to "${it.toInt()} RPM") }
                    snapshot.engineLoadPct?.let { add("Engine Load" to "%.1f %%".format(it)) }
                    snapshot.coolantTempC?.let { add("Coolant Temp" to "${it.toInt()} °C") }
                    snapshot.intakeMapKpa?.let { add("Intake MAP" to "${it.toInt()} kPa") }
                    snapshot.shortTermFuelTrimPct?.let { add("STFT Bank 1" to "%.1f %%".format(it)) }
                    snapshot.longTermFuelTrimPct?.let { add("LTFT Bank 1" to "%.1f %%".format(it)) }
                    snapshot.fuelSystemStatus?.let { add("Fuel system" to (fuelSystemStatusLabel(it) ?: "code ${it.toInt()}")) }
                    snapshot.mafGPerSec?.let { add("MAF" to "%.2f g/s".format(it)) }
                    snapshot.intakeAirTempC?.let { add("IAT" to "${it.toInt()} °C") }
                    snapshot.timingAdvanceDeg?.let { add("Timing advance" to "%.1f°".format(it)) }
                    snapshot.baroKpa?.let { add("Barometric" to "${it.toInt()} kPa") }
                    snapshot.moduleVoltageV?.let { add("Module voltage" to "%.2f V".format(it)) }
                }
                GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(2), padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), spacing = 0.dp) {
                    params.forEachIndexed { index, (key, value) ->
                        if (index > 0) ThinDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = key, fontSize = 14.sp, color = SwitchbackMuted, modifier = Modifier.weight(1f))
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(text = value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk)
                        }
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Sub-Tab 4: Mode 06 On-Board Diagnostic Monitors & Misfire Counters
// -------------------------------------------------------------------------------------------------
@Composable
private fun Mode06TabContent(
    results: List<com.example.zoomies.data.diagnostics.Mode06TestResult>,
    misfireSummaries: List<com.example.zoomies.data.diagnostics.CylinderMisfireSummary>,
    isLoading: Boolean,
    status: String,
    onRefresh: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = LocalNavSpace.current + 16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().riseIn(0),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    SectionLabel("OBD-II Mode 06 misfire & component monitors")
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(text = status, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted, maxLines = 2)
                }
                RefreshAction("Query Mode 06", loading = isLoading, onRefresh = onRefresh)
            }
        }

        item {
            GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(1)) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Cylinder misfire counters",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                        color = SwitchbackInk
                    )
                    Text(
                        text = "Mazda CAN Mode 06 · \$A1 all-cyl, \$A2–\$A5 cyl 1–4",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = SwitchbackMuted
                    )
                    val hasAny = misfireSummaries.any { it.hasMisfires }
                    when {
                        hasAny -> StatusWords(SwitchbackAlert, "Misfires detected", SwitchbackAlert)
                        misfireSummaries.isNotEmpty() -> StatusWords(SwitchbackOk, "All normal", SwitchbackOk)
                        else -> StatusWords(SwitchbackMuted, "Not queried", SwitchbackMuted)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    (1..4).forEach { cylNum ->
                        val summary = misfireSummaries.find { it.cylinder == cylNum }
                        val currentCount = summary?.currentCycleCount
                        val historyCount = summary?.historyCount
                        val hasMisfire = (currentCount ?: 0) > 0 || (historyCount ?: 0) > 0
                        val isKnown = summary != null

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 92.dp)
                                .glass(
                                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                                    warning = hasMisfire
                                )
                                .padding(vertical = 10.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Cyl $cylNum",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SwitchbackMuted
                                )
                                Text(
                                    text = if (isKnown) "${currentCount ?: "—"}" else "—",
                                    fontSize = 26.sp,
                                    lineHeight = 30.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (!isKnown) SwitchbackMuted else if (hasMisfire) SwitchbackAlert else SwitchbackOk
                                )
                                Text(
                                    text = if (isKnown) "cur: ${currentCount ?: "—"}" else "tap refresh",
                                    fontSize = 12.sp,
                                    color = if (hasMisfire) SwitchbackAlert else SwitchbackMuted
                                )
                                Text(
                                    text = if (isKnown) "10-cyc ${historyCount ?: "—"}" else "",
                                    fontSize = 12.sp,
                                    color = SwitchbackMuted
                                )
                            }
                        }
                    }
                }

                Text(
                    text = if (misfireSummaries.any { it.hasMisfires }) {
                        "Active misfires logged on highlighted cylinder(s). Swap that cylinder's ignition coil or inspect the spark plug to isolate the cause."
                    } else {
                        "Per-cylinder misfire counters report live ignition/combustion misses before the Check Engine light flashes. 0 counts across all cylinders is healthy."
                    },
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = if (misfireSummaries.any { it.hasMisfires }) SwitchbackAlert else SwitchbackMuted
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionLabel("All Mode 06 on-board test results")
                Text(
                    text = "${results.size} monitors",
                    fontSize = 13.sp,
                    color = SwitchbackMuted
                )
            }
        }

        if (results.isEmpty()) {
            item {
                GlassPanel(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "No Mode 06 monitors queried yet — tap refresh to query Mazda misfire counters and component monitors.",
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        color = SwitchbackMuted
                    )
                }
            }
        } else {
            item {
                GlassPanel(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), spacing = 0.dp) {
                    results.forEachIndexed { index, item ->
                        if (index > 0) ThinDivider()
                        Column(
                            modifier = Modifier.padding(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = item.name,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SwitchbackInk,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                if (item.passed) {
                                    StatusWords(SwitchbackMuted, "Passed", SwitchbackMuted)
                                } else {
                                    StatusWords(SwitchbackAlert, "Failed", SwitchbackAlert)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "MID: ${item.mid} / TID: ${item.tid}",
                                    fontSize = 13.sp,
                                    color = SwitchbackMuted,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Val: ${item.value.toInt()} ${item.unit} (Min: ${item.minLimit.toInt()} · Max: ${item.maxLimit.toInt()})",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (item.passed) SwitchbackInk else SwitchbackAlert
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Sub-Tab 5: ECU Identifiers
// -------------------------------------------------------------------------------------------------
@Composable
private fun EcuInfoTabContent(
    ecuInfo: com.example.zoomies.data.diagnostics.EcuIdentifiers,
    isLoading: Boolean,
    onRefresh: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = LocalNavSpace.current + 16.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().riseIn(0),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SectionLabel("Vehicle ECU hardware identifiers (Mode 09)", modifier = Modifier.weight(1f))
                RefreshAction("Query ECU Info", loading = isLoading, onRefresh = onRefresh)
            }
        }
        item {
            GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(1), padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp), spacing = 0.dp) {
                Column(modifier = Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = "VIN (Vehicle Identification Number)", fontSize = 13.sp, color = SwitchbackMuted)
                    Text(
                        text = if (ecuInfo.vin.isNotEmpty()) ecuInfo.vin else "Not Available / Ignition Off",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = SwitchbackInk
                    )
                }
                ThinDivider()
                Column(modifier = Modifier.padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(text = "ECU Calibration ID", fontSize = 13.sp, color = SwitchbackMuted)
                    Text(
                        text = if (ecuInfo.calibrationId.isNotEmpty()) ecuInfo.calibrationId else "Not Available",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = SwitchbackInk
                    )
                }
            }
        }
    }
}

@Composable
private fun ScanHistoryRow(entry: DiagnosticHistoryEntry) {
    var expanded by rememberSaveable(entry.kind, entry.timestamp) { mutableStateOf(false) }
    val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(entry.timestamp))
    val moves = LocalMotion.current == MotionLevel.FULL

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clickable { expanded = !expanded }
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = entry.kind.label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SwitchbackInk
                    )
                    Text(text = stamp, fontSize = 13.sp, color = SwitchbackMuted)
                }
                Text(
                    text = entry.headline(),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = SwitchbackMuted
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = if (expanded) "−" else "+",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = SwitchbackRedBright
            )
        }
        if (moves) {
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(140)) + fadeOut(tween(120))
            ) {
                ScanHistoryDetail(entry)
            }
        } else if (expanded) {
            ScanHistoryDetail(entry)
        }
    }
}

@Composable
private fun ScanHistoryDetail(entry: DiagnosticHistoryEntry) {
    Column(
        modifier = Modifier.padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        when (entry.kind) {
            DiagnosticEntryKind.DTC_SCAN -> {
                val codes = buildList {
                    entry.storedCodes.forEach { add("${it.code} ${it.title} (confirmed)") }
                    entry.pendingCodes.forEach { add("${it.code} ${it.title} (pending)") }
                    entry.permanentCodes.forEach { add("${it.code} ${it.title} (permanent)") }
                }
                if (codes.isEmpty()) {
                    Text(text = "No codes stored.", fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
                } else {
                    codes.forEach { line ->
                        Text(text = "• $line", fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackInk)
                    }
                }
                if (entry.readiness.isNotEmpty()) {
                    Text(
                        text = "Readiness: " + entry.readiness.joinToString(", ") {
                            "${it.name}=${when {
                                !it.isAvailable -> "n/a"
                                it.isComplete -> "ready"
                                else -> "not ready"
                            }}"
                        },
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = SwitchbackMuted
                    )
                }
            }

            DiagnosticEntryKind.FREEZE_FRAME -> {
                val f = entry.freezeFrame
                if (f == null) {
                    Text(text = "No snapshot stored.", fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
                } else {
                    val params = buildList {
                        f.dtcCode?.let { add("DTC $it") }
                        f.speedKmh?.let { add("${it.toInt()} km/h") }
                        f.rpm?.let { add("${it.toInt()} rpm") }
                        f.engineLoadPct?.let { add("%.1f%% load".format(it)) }
                        f.coolantTempC?.let { add("${it.toInt()} °C") }
                        f.intakeMapKpa?.let { add("${it.toInt()} kPa MAP") }
                        f.shortTermFuelTrimPct?.let { add("STFT %.1f%%".format(it)) }
                        f.longTermFuelTrimPct?.let { add("LTFT %.1f%%".format(it)) }
                        f.fuelSystemStatus?.let { add(fuelSystemStatusLabel(it) ?: "FSS code ${it.toInt()}") }
                        f.mafGPerSec?.let { add("%.2f g/s MAF".format(it)) }
                        f.intakeAirTempC?.let { add("${it.toInt()} °C IAT") }
                        f.timingAdvanceDeg?.let { add("%.1f° timing".format(it)) }
                        f.baroKpa?.let { add("${it.toInt()} kPa baro") }
                        f.moduleVoltageV?.let { add("%.2f V".format(it)) }
                    }
                    Text(
                        text = if (params.isEmpty()) f.statusMessage else params.joinToString(" · "),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = SwitchbackInk
                    )
                }
            }

            DiagnosticEntryKind.MODE_06 -> {
                if (entry.mode06.isEmpty()) {
                    Text(text = "No monitors read.", fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
                } else {
                    entry.mode06.forEach { m ->
                        Text(
                            text = "• ${m.mid} ${m.tid} ${m.name}: ${m.value.toInt()} ${m.unit} " +
                                "(${m.minLimit.toInt()}–${m.maxLimit.toInt()}) " +
                                (if (m.passed) "pass" else "FAIL"),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = if (m.passed) SwitchbackInk else SwitchbackAlert
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DtcItemCard(
    dtc: DtcCode,
    onInspectMisfires: () -> Unit = {}
) {
    val statusText = when {
        dtc.isPermanent -> "Permanent (0A)"
        dtc.isPending -> "Pending"
        else -> "Confirmed"
    }
    val statusDot = when {
        dtc.isPermanent -> SwitchbackAlert
        dtc.isPending -> SwitchbackAccent
        else -> SwitchbackAlert
    }
    val severityColor = when (dtc.severity) {
        DtcSeverity.CRITICAL -> SwitchbackAlert
        DtcSeverity.MODERATE -> SwitchbackAccent
        DtcSeverity.MINOR -> SwitchbackIce
    }

    GlassPanel(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = dtc.code,
                    fontSize = 24.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = SwitchbackInk
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = dtc.title,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackInk
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 32.dp)
                        .glass(com.example.zoomies.ui.alive.PillShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LampDot(statusDot, size = 7.dp)
                    Text(
                        statusText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SwitchbackInk,
                        maxLines = 1
                    )
                }
                Text(
                    text = dtc.severity.label,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = severityColor
                )
            }
        }

        Text(
            text = dtc.description,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            color = SwitchbackMuted
        )

        if (dtc.code.startsWith("P030")) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable { onInspectMisfires() }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Inspect cylinder misfire counters in Mode 06 →",
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackRedBright
                )
            }
        }
    }
}

@Composable
private fun ReadinessMonitorRow(monitor: ReadinessMonitor) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = monitor.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
            Text(
                text = if (monitor.isAvailable) "Hardware supported" else "Not applicable",
                fontSize = 13.sp,
                lineHeight = 17.sp,
                color = SwitchbackMuted
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        when {
            !monitor.isAvailable -> StatusWords(SwitchbackMuted, "Not applicable", SwitchbackMuted)
            monitor.isComplete -> StatusWords(SwitchbackOk, "Ready", SwitchbackOk)
            else -> StatusWords(SwitchbackAccent, "Not ready", SwitchbackAccent)
        }
    }
}
