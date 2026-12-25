package com.example.zoomies.ui.screens.trips

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.fuel.FillUpDetection
import com.example.zoomies.data.fuel.FillUpSuggestion
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelMath
import com.example.zoomies.data.fuel.TripFuel
import com.example.zoomies.data.fuel.receipts.PendingShellReceipt
import com.example.zoomies.data.fuel.receipts.ShellReceiptMatcher
import com.example.zoomies.data.fuel.receipts.ShellReceiptServices
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.theme.SwitchbackAccent
import com.example.zoomies.theme.SwitchbackIce
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOnPine
import com.example.zoomies.theme.SwitchbackPine
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.components.SectionLabel
import com.example.zoomies.ui.components.SwitchbackHeader
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.ui.alive.GlassChip
import com.example.zoomies.ui.alive.GlassIconButton
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.LampDot
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.RouteTrail
import com.example.zoomies.ui.alive.TextAction
import com.example.zoomies.ui.alive.glass
import com.example.zoomies.ui.alive.rememberRouteArt
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact
import com.example.zoomies.ui.screens.trips.fuel.FillUpSheet
import com.example.zoomies.ui.screens.trips.fuel.FuelInTankCard
import com.example.zoomies.ui.screens.trips.fuel.FuelLogSheet
import com.example.zoomies.ui.screens.trips.fuel.ShellReceiptReviewSheet
import com.example.zoomies.data.hypermiling.WeeklyDistance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Screen 1h: Trips (Recording, Weekly Distance, Trip Log, Mass CSV/ZIP Export)
 */
@Composable
fun TripsScreen(
    repository: TelemetryRepository,
    onBack: () -> Unit = {},
    showBack: Boolean = true,
    onSelectionModeChange: (Boolean) -> Unit = {},
    selectedTripId: String? = null,
    onSelectedTripChange: (String?) -> Unit = {},
    /** Set by the fill-up notification: open the pre-filled sheet as soon as data is loaded. */
    openFillUpSuggestion: Boolean = false,
    onFillUpSuggestionOpened: () -> Unit = {},
    /** Set by the Shell receipts notification: open the review sheet once the store is loaded. */
    openShellReceipts: Boolean = false,
    onShellReceiptsOpened: () -> Unit = {},
    /** Set by the Home "Log fill-up" action: open the same fill-up sheet as the tank card. */
    openLogFillUp: Boolean = false,
    onLogFillUpOpened: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentTrip by repository.tripRecorder.currentTrip.collectAsState()
    val vehicleProfile by repository.vehicleProfile.collectAsState()
    val tripHistory by repository.tripRecorder.tripHistory.collectAsState()
    // Fuel log: one process-wide store, observed here and on the trip detail screen.
    val fuelStore = repository.fuelStore
    val fillUps by fuelStore.fillUps.collectAsState()
    val tripFuelByTrip by fuelStore.tripFuel.collectAsState()
    val currentFill by fuelStore.currentFill.collectAsState()
    var fuelLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(fuelStore) {
        fuelStore.ensureLoaded()
        fuelLoaded = true
    }

    // Which fuel sheet is open, and which fill-up is being edited. Only ids/flags are saved so a
    // rotation (or process death) reopens the same sheet against the freshly loaded flow.
    var fuelSheet by rememberSaveable { mutableStateOf(FUEL_SHEET_NONE) }
    var editingFillId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingFill = editingFillId?.let { id -> fillUps.firstOrNull { it.id == id } }
    // A Shell receipt being edited through the normal fill-up sheet; only the id is saved, so a
    // rotation rebuilds the prefill from the still-pending receipt.
    var editingReceiptId by rememberSaveable { mutableStateOf<String?>(null) }
    // A fill-up suggestion prefill (not an edit): kept only in memory; the user must confirm.
    var prefillFill by remember { mutableStateOf<FuelFillUp?>(null) }
    val fillUpSuggestion by repository.fillUpSuggestions.suggestion.collectAsState()
    LaunchedEffect(Unit) { repository.fillUpSuggestions.ensureLoaded() }

    // Shell receipts waiting for the owner's decision.
    val receiptStore = remember(context) { ShellReceiptServices.store(context) }
    val pendingReceipts by receiptStore.pending.collectAsState()
    var receiptsLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(receiptStore) {
        receiptStore.ensureLoaded()
        receiptsLoaded = true
    }
    val editingReceipt = editingReceiptId?.let { id ->
        pendingReceipts.firstOrNull { it.receipt.messageId == id }
    }

    fun openSuggestionFill(suggestion: FillUpSuggestion) {
        editingFillId = null
        prefillFill = FillUpDetection.toFuelFillUp(suggestion)
        fuelSheet = FUEL_SHEET_FILL
    }

    LaunchedEffect(openFillUpSuggestion, fillUpSuggestion) {
        val suggestion = fillUpSuggestion
        if (openFillUpSuggestion && suggestion != null) {
            openSuggestionFill(suggestion)
            onFillUpSuggestionOpened()
        }
    }

    // A restored edit id whose fill-up no longer exists (deleted elsewhere) must not resurrect a
    // blank "new fill-up" form; once the log has loaded, back out of the stale edit.
    LaunchedEffect(fuelLoaded, editingFillId, fillUps) {
        if (fuelLoaded && editingFillId != null && editingFill == null) {
            editingFillId = null
            if (fuelSheet == FUEL_SHEET_FILL) fuelSheet = FUEL_SHEET_NONE
        }
    }

    fun openNewFillUp() {
        editingFillId = null
        editingReceiptId = null
        fuelSheet = FUEL_SHEET_FILL
    }

    LaunchedEffect(openLogFillUp) {
        if (openLogFillUp) {
            openNewFillUp()
            onLogFillUpOpened()
        }
    }

    fun openFillUpLog() {
        fuelSheet = FUEL_SHEET_LOG
    }

    fun openReceiptEdit(pending: PendingShellReceipt) {
        editingFillId = null
        editingReceiptId = pending.receipt.messageId
        fuelSheet = FUEL_SHEET_FILL
    }

    // A restored receipt edit whose row was resolved elsewhere must not leave a blank form open.
    LaunchedEffect(receiptsLoaded, editingReceiptId, pendingReceipts) {
        if (receiptsLoaded && editingReceiptId != null && editingReceipt == null) {
            editingReceiptId = null
            if (fuelSheet == FUEL_SHEET_FILL) fuelSheet = FUEL_SHEET_NONE
        }
    }

    LaunchedEffect(openShellReceipts, receiptsLoaded, pendingReceipts) {
        if (!openShellReceipts || !receiptsLoaded) return@LaunchedEffect
        if (pendingReceipts.isNotEmpty()) fuelSheet = FUEL_SHEET_RECEIPTS
        onShellReceiptsOpened()
    }

    val compact = isLandscapeCompact()

    // The full point log is loaded from disk for the detail map. `selectedTripId` is hoisted to
    // ZoomiesApp so it survives rotation/process death; the trip object itself is not saveable.
    var loadedTrip by remember { mutableStateOf<TripSession?>(null) }
    var isLoadingTrip by remember { mutableStateOf(false) }
    var isSelectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedTripIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var isExporting by remember { mutableStateOf(false) }

    fun setSelectionMode(enabled: Boolean) {
        isSelectionMode = enabled
        if (!enabled) {
            selectedTripIds = emptyList()
        }
        onSelectionModeChange(enabled)
    }

    fun openTrip(trip: TripSession) {
        // The history list holds summaries (no point log), so a row's trip must NOT be handed to
        // the detail screen as-is: the map, the point inspector and the CSV all need the points,
        // and a points-free trip renders as "No GPS was recorded". Only a trip that already
        // carries its own points (the demo trip) is shown directly; everything else waits for
        // the loader below, which reads the full log from disk.
        val alreadyLoaded = loadedTrip?.id == trip.id && !needsFullTripLoad(loadedTrip, trip.id)
        if (!alreadyLoaded) {
            loadedTrip = trip.takeIf { !needsFullTripLoad(it, trip.id) }
            isLoadingTrip = loadedTrip == null
        }
        onSelectedTripChange(trip.id)
    }

    fun closeTrip() {
        loadedTrip = null
        onSelectedTripChange(null)
    }

    // Loads (or re-loads after process death) the full point log for the hoisted trip id.
    // Keyed on the history size too, so a restored id that arrives before the index still opens.
    LaunchedEffect(selectedTripId, tripHistory.size) {
        val id = selectedTripId
        if (id == null) {
            loadedTrip = null
            isLoadingTrip = false
            return@LaunchedEffect
        }
        // Only a trip that already carries its points counts as loaded: a summary would show the
        // "No GPS was recorded" placeholder even though the route is on disk.
        if (!needsFullTripLoad(loadedTrip, id)) return@LaunchedEffect

        isLoadingTrip = true
        val full = withContext(Dispatchers.IO) { repository.tripRecorder.loadFullTripBlocking(id) }
        isLoadingTrip = false
        loadedTrip = full ?: tripHistory.firstOrNull { it.id == id }
    }

    BackHandler(enabled = isSelectionMode) {
        setSelectionMode(false)
    }

    // Android back closes the detail map before leaving the Trips screen.
    BackHandler(enabled = !isSelectionMode && selectedTripId != null) {
        closeTrip()
    }

    if (isLoadingTrip) {
        TripDetailLoading(modifier = modifier)
        return
    }

    if (selectedTripId != null && loadedTrip != null) {
        TripDetailMapScreen(
            trip = loadedTrip!!,
            repository = repository,
            onBackClick = { closeTrip() },
            modifier = modifier
        )
        return
    }

    Box(
        modifier = modifier
            .fillMaxSize()
    ) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .horizontalSafeArea()
        ) {
            // Header Row: Normal Mode vs Selection Mode
            if (!isSelectionMode) {
                SwitchbackHeader(
                    title = "Trips",
                    onBack = if (showBack) onBack else null,
                    compact = compact
                ) {
                    if (tripHistory.isNotEmpty()) {
                        PillButton(
                            text = "Select",
                            onClick = { setSelectionMode(true) },
                            kind = PillKind.QUIET,
                            icon = Icons.Default.Checklist
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = if (compact) 6.dp else 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassIconButton(Icons.Default.Close, "Cancel selection", { setSelectionMode(false) })
                        Column {
                            Text(
                                text = if (selectedTripIds.isEmpty()) "Select trips" else "${selectedTripIds.size} selected",
                                fontSize = if (compact) 20.sp else 24.sp, lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold, color = SwitchbackInk, maxLines = 1
                            )
                            Text(text = "${tripHistory.size} total trips", fontSize = 13.sp, color = SwitchbackMuted, maxLines = 1)
                        }
                    }
                    val allSelected = selectedTripIds.size == tripHistory.size && tripHistory.isNotEmpty()
                    GlassChip(
                        text = if (allSelected) "Deselect All" else "Select All",
                        selected = allSelected,
                        onClick = { selectedTripIds = if (allSelected) emptyList() else tripHistory.map { it.id } }
                    )
                }
            }

            // Trip history rows are shared by the portrait list and the landscape right pane.
            fun LazyListScope.tripHistoryRows() {
                    // A confirmed fill-up is the only way this ever reaches the fuel log.
                    fillUpSuggestion?.let { suggestion ->
                        item(key = "fillup-suggestion-${suggestion.id}") {
                            FillUpSuggestionCard(
                                suggestion = suggestion,
                                onLog = { openSuggestionFill(suggestion) },
                                onDismiss = {
                                    scope.launch { repository.dismissFillUpSuggestion(suggestion.id) }
                                }
                            )
                        }
                    }
                    // Shell receipts that need the owner's decision before they reach the log.
                    if (pendingReceipts.isNotEmpty()) {
                        item(key = "shell-receipts-review") {
                            ShellReceiptReviewCard(
                                count = pendingReceipts.size,
                                onReview = { fuelSheet = FUEL_SHEET_RECEIPTS }
                            )
                        }
                    }
                    // 3. Completed Trip History List
                    if (tripHistory.isEmpty()) {
                        item {
                            SampleTripCard(
                                whenText = "Sample trip (demo data, not recorded)",
                                kmText = "64.2",
                                ecoText = "5.4",
                                zeroText = "6m 40s",
                                durText = "52m",
                                onViewMap = { openTrip(createSampleHillClimbTrip()) },
                                onShareCsv = {}
                            )
                        }
                        item {
                            SampleTripCard(
                                whenText = "Sample trip (demo data, not recorded)",
                                kmText = "18.1",
                                ecoText = "6.1",
                                zeroText = "1m 20s",
                                durText = "24m",
                                onViewMap = { openTrip(createSampleHillClimbTrip()) },
                                onShareCsv = {}
                            )
                        }
                    } else {
                        items(tripHistory, key = { it.id }) { trip ->
                            val isSelected = trip.id in selectedTripIds
                            val tripFuel = tripFuelByTrip[trip.id]
                            TripHistoryItemCard(
                                trip = trip,
                                fuel = tripFuel,
                                fuelCost = FuelMath.tripCost(trip, tripFuel).costCad,
                                isSelectionMode = isSelectionMode,
                                isSelected = isSelected,
                                onToggleSelect = {
                                    selectedTripIds = if (isSelected) {
                                        selectedTripIds - trip.id
                                    } else {
                                        selectedTripIds + trip.id
                                    }
                                },
                                onLongClick = {
                                    if (!isSelectionMode) {
                                        setSelectionMode(true)
                                        selectedTripIds = listOf(trip.id)
                                    }
                                },
                                onViewMap = { openTrip(trip) }
                            )
                        }
                    }
            }

            val bottomSpace = LocalNavSpace.current + if (isSelectionMode) 118.dp else 16.dp
            if (compact) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!isSelectionMode) {
                        Column(
                            modifier = Modifier.weight(0.40f).fillMaxHeight().verticalScroll(rememberScrollState())
                                .padding(bottom = bottomSpace),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            TripRecorderCard(
                                currentTrip = currentTrip,
                                autoTripRecording = vehicleProfile.autoTripRecording,
                                onStartFinish = {
                                    if (currentTrip != null) repository.tripRecorder.finishTrip()
                                    else repository.tripRecorder.startTrip()
                                },
                                modifier = Modifier.riseIn(0)
                            )
                            FuelInTankCard(
                                currentFill = currentFill,
                                onLogFillUp = { openNewFillUp() },
                                onOpenLog = { openFillUpLog() },
                                modifier = Modifier.riseIn(1)
                            )
                        }
                    }
                    LazyColumn(
                        modifier = Modifier.weight(if (isSelectionMode) 1f else 0.60f).fillMaxHeight(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = bottomSpace),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        tripHistoryRows()
                        if (!isSelectionMode) {
                            item { LastSevenDaysCard(trips = tripHistory) }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 14.dp, end = 14.dp, bottom = bottomSpace
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!isSelectionMode) {
                        item {
                            TripRecorderCard(
                                currentTrip = currentTrip,
                                autoTripRecording = vehicleProfile.autoTripRecording,
                                onStartFinish = {
                                    if (currentTrip != null) repository.tripRecorder.finishTrip()
                                    else repository.tripRecorder.startTrip()
                                },
                                modifier = Modifier.riseIn(0)
                            )
                        }
                        item {
                            FuelInTankCard(
                                currentFill = currentFill,
                                onLogFillUp = { openNewFillUp() },
                                onOpenLog = { openFillUpLog() },
                                modifier = Modifier.riseIn(1)
                            )
                        }
                    }
                    tripHistoryRows()
                    if (!isSelectionMode) {
                        item { LastSevenDaysCard(trips = tripHistory) }
                    }
                }
            }
        }

        // Floating selection bar, solid glass in place of the hidden nav bar.
        AnimatedVisibility(
            visible = isSelectionMode,
            enter = fadeIn(androidx.compose.animation.core.tween(160)),
            exit = fadeOut(androidx.compose.animation.core.tween(120)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().glass(solid = true).padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val count = selectedTripIds.size
                    val selectedTrips = tripHistory.filter { it.id in selectedTripIds }
                    val totalDistance = selectedTrips.sumOf { it.distanceKm.toDouble() }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (count == 0) "No trips selected" else "$count trip${if (count == 1) "" else "s"} selected",
                            fontSize = 16.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk, maxLines = 1
                        )
                        Text(
                            text = if (count > 0) "%.1f km total".format(totalDistance) else "Tap trips to select",
                            fontSize = 13.sp, color = SwitchbackMuted, maxLines = 1
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val hasSelection = count > 0
                        PillButton(
                            text = "ZIP",
                            onClick = {
                                val tripsToExport = tripHistory.filter { it.id in selectedTripIds }
                                if (tripsToExport.isNotEmpty()) {
                                    isExporting = true
                                    scope.launch(Dispatchers.IO) {
                                        try {
                                            val zipFile = repository.tripRecorder.exportToZipFile(tripsToExport)
                                            withContext(Dispatchers.Main) {
                                                shareZipFile(context, zipFile, "Export ${tripsToExport.size} Trips (ZIP)")
                                                isExporting = false
                                            }
                                        } catch (e: Exception) {
                                            withContext(Dispatchers.Main) {
                                                Toast.makeText(context, "ZIP export failed: ${e.message}", Toast.LENGTH_SHORT).show()
                                                isExporting = false
                                            }
                                        }
                                    }
                                }
                            },
                            kind = PillKind.QUIET, icon = Icons.Default.Archive,
                            enabled = hasSelection && !isExporting
                        )
                        PillButton(
                            text = if (count == 0) "Export CSV" else "Export CSV ($count)",
                            onClick = {
                                val tripsToExport = tripHistory.filter { it.id in selectedTripIds }
                                if (tripsToExport.isNotEmpty()) {
                                    isExporting = true
                                    scope.launch(Dispatchers.IO) {
                                        try {
                                            val files = repository.tripRecorder.exportMultipleToCsvFiles(tripsToExport)
                                            withContext(Dispatchers.Main) {
                                                shareCsvFiles(context, files, "Export ${files.size} Trips (CSV)")
                                                isExporting = false
                                            }
                                        } catch (e: Exception) {
                                            withContext(Dispatchers.Main) {
                                                Toast.makeText(context, "CSV export failed: ${e.message}", Toast.LENGTH_SHORT).show()
                                                isExporting = false
                                            }
                                        }
                                    }
                                }
                            },
                            kind = PillKind.PRIMARY, icon = Icons.Default.Share,
                            enabled = hasSelection && !isExporting
                        )
                    }
                }
            }
        }
    }

    // Fuel sheets. ModalBottomSheet hosts its own dialog window, so where this sits in the tree
    // does not affect the list; after rotation the saved flag/id above reopen the same sheet.
    when (fuelSheet) {
        FUEL_SHEET_LOG -> {
            val report = remember(fillUps, tripFuelByTrip, tripHistory) {
                FuelMath.report(fillUps, tripFuelByTrip, tripHistory)
            }
            FuelLogSheet(
                fillUps = fillUps,
                comparisons = report.comparisonsNewestFirst,
                totals = report.totals,
                onEdit = { fill ->
                    editingFillId = fill.id
                    fuelSheet = FUEL_SHEET_FILL
                },
                onDelete = { fill -> repository.deleteFuelFillUp(fill.id) },
                onAdd = { openNewFillUp() },
                onDismiss = { fuelSheet = FUEL_SHEET_NONE }
            )
        }

        FUEL_SHEET_RECEIPTS -> {
            ShellReceiptReviewSheet(
                pending = pendingReceipts,
                onAdd = { pending -> repository.addReviewedShellReceipt(pending) },
                onEdit = { pending -> openReceiptEdit(pending) },
                onSkip = { pending -> repository.skipShellReceipt(pending.receipt.messageId) },
                onSkipAll = { repository.skipAllShellReceipts() },
                onDismiss = { fuelSheet = FUEL_SHEET_NONE }
            )
        }

        FUEL_SHEET_FILL -> {
            // Wait for a restored edit id to resolve; passing a null initial would quietly turn
            // the restored edit into a brand-new fill-up.
            val receiptPrefill = editingReceipt?.let {
                ShellReceiptMatcher.toFillUp(it.receipt, it.filledToFull)
            }
            val ready = (editingFillId == null || editingFill != null) &&
                (editingReceiptId == null || editingReceipt != null)
            if (ready) {
                val receiptId = editingReceiptId
                val suggestionBeingLogged = fillUpSuggestion?.takeIf { prefillFill != null }
                FillUpSheet(
                    initial = editingFill ?: receiptPrefill ?: prefillFill,
                    onSave = { fill ->
                        when {
                            editingFillId != null -> repository.updateFuelFillUp(fill)
                            receiptId != null -> {
                                repository.logFuelFillUp(fill)
                                repository.markShellReceiptLogged(receiptId)
                            }
                            else -> repository.logFuelFillUp(fill)
                        }
                        suggestionBeingLogged?.let { suggestion ->
                            scope.launch { repository.dismissFillUpSuggestion(suggestion.id) }
                        }
                        prefillFill = null
                        fuelSheet = FUEL_SHEET_NONE
                        editingFillId = null
                        editingReceiptId = null
                    },
                    onDelete = editingFillId?.let { id ->
                        {
                            repository.deleteFuelFillUp(id)
                            fuelSheet = FUEL_SHEET_NONE
                            editingFillId = null
                        }
                    },
                    onDismiss = {
                        prefillFill = null
                        fuelSheet = FUEL_SHEET_NONE
                        editingFillId = null
                        editingReceiptId = null
                    },
                    isPrefillNew = editingFillId == null && (prefillFill != null || receiptId != null)
                )
            }
        }
    }
}

/** Saved fuel-sheet flags; only these ints and the fill-up id survive recreation, never objects. */
private const val FUEL_SHEET_NONE = 0
private const val FUEL_SHEET_FILL = 1
private const val FUEL_SHEET_LOG = 2
private const val FUEL_SHEET_RECEIPTS = 3

/**
 * In-app fill-up suggestion. Only "Log it" opens the prefilled form; nothing is written to the
 * fuel log until the owner confirms grade/brand/price there.
 */
@Composable
private fun FillUpSuggestionCard(
    suggestion: FillUpSuggestion,
    onLog: () -> Unit,
    onDismiss: () -> Unit
) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Text(
            text = "Looks like you filled up ~${suggestion.estimatedLitres.toInt()} L",
            fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk
        )
        Text(
            text = ("The fuel gauge rose %.0f points between trips (%.0f %% → %.0f %%). Log it with " +
                "the real grade, brand and price?").format(
                    suggestion.levelAfterPercent - suggestion.levelBeforePercent,
                    suggestion.levelBeforePercent,
                    suggestion.levelAfterPercent
                ),
            fontSize = 14.sp, color = SwitchbackMuted, lineHeight = 19.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton("Log it", onLog, kind = PillKind.QUIET, icon = Icons.Default.PlayArrow)
            TextAction("Dismiss", onDismiss, color = SwitchbackMuted)
        }
    }
}

/**
 * Shell receipts that Zoomies couldn't confirm with the fuel gauge. Opening the review sheet is
 * the only action here; nothing is logged until the owner chooses Add or Edit there.
 */
@Composable
private fun ShellReceiptReviewCard(
    count: Int,
    onReview: () -> Unit
) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Text(
            text = if (count == 1) "1 Shell receipt to review" else "$count Shell receipts to review",
            fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk
        )
        Text(
            text = "The fuel gauge didn't confirm these fills. Add, edit or skip them.",
            fontSize = 14.sp, color = SwitchbackMuted, lineHeight = 19.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Review", onReview, kind = PillKind.QUIET)
        }
    }
}

/** The recorder panel: a lamp and the state, the next line below, Start/Finish as the primary pill. */
@Composable
private fun TripRecorderCard(
    currentTrip: TripSession?,
    autoTripRecording: Boolean = true,
    onStartFinish: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isRecording = currentTrip != null
    val trip = currentTrip
    GlassPanel(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    LampDot(if (isRecording) SwitchbackOk else SwitchbackMuted.copy(alpha = 0.5f))
                    if (trip != null) {
                        val mins = trip.durationSeconds / 60
                        val secs = trip.durationSeconds % 60
                        Text(
                            text = "Recording · %.1f km · ${mins}m ${secs.toString().padStart(2, '0')}s".format(trip.distanceKm),
                            fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk, maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(text = "Not recording", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk, maxLines = 1)
                    }
                }
                Text(
                    text = if (trip != null) {
                        if (autoTripRecording) "Recording automatically while the engine runs" else "Tap Finish when you arrive"
                    } else if (autoTripRecording) "Starts automatically when the engine runs" else "Tap Start when you set off",
                    fontSize = 13.sp, color = SwitchbackMuted
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            PillButton(
                text = if (isRecording) "Finish" else "Start",
                onClick = onStartFinish,
                icon = if (isRecording) Icons.Default.Stop else Icons.Default.PlayArrow,
                large = true
            )
        }
    }
}

/**
 * "Last 7 days" distance panel: the owner's own trips bucketed by local day.
 */
@Composable
private fun LastSevenDaysCard(trips: List<TripSession>) {
    val now = remember { System.currentTimeMillis() }
    val perDay = remember(trips, now) { WeeklyDistance.dailyKm(trips, now) }
    val days = remember(now) { WeeklyDistance.dayLabels(now) }
    val totalKm = perDay.sum().toInt()
    val peakKm = perDay.maxOrNull() ?: 0f
    GlassPanel(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionLabel("Last 7 days")
            Text(text = "$totalKm km", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            days.forEachIndexed { idx, day ->
                val dayKm = perDay.getOrElse(idx) { 0f }
                val frac = if (peakKm > 0f) (dayKm / peakKm).coerceIn(0f, 1f) else 0f
                val isToday = idx == days.lastIndex
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Box(modifier = Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.BottomCenter) {
                        val barHeight = (48.dp * frac).coerceAtLeast(6.dp)
                        Box(
                            modifier = Modifier.fillMaxWidth().height(barHeight).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                                .background(
                                    if (dayKm <= 0f) Color.White.copy(alpha = 0.14f)
                                    else if (isToday) SwitchbackAccent
                                    else SwitchbackIce
                                )
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = day, fontSize = 12.sp, color = SwitchbackMuted, maxLines = 1)
                }
            }
        }
    }
}

/**
 * True when [held] cannot be shown as the detail trip for [id] without reading the point log.
 *
 * The history list holds summaries ([TripSession.toSummary]): they carry counts but no points,
 * because a list of 40 trip logs would have to be parsed on startup. Handing such a summary to
 * the detail screen renders the "No GPS was recorded" placeholder even though the route is on
 * disk, so a summary must always go through the loader. A trip that already carries its own
 * points (the demo trip, or one already loaded) is ready and must not be re-read.
 */
internal fun needsFullTripLoad(held: TripSession?, id: String): Boolean =
    held == null || held.id != id || held.points.isEmpty()

/** Shown while a trip's full point log is read from disk for the detail map. */
@Composable
private fun TripDetailLoading(modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        GlassPanel(Modifier.padding(horizontal = 24.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = SwitchbackRedBright, strokeWidth = 3.dp, modifier = Modifier.size(38.dp))
                Text(text = "Loading trip...", fontSize = 15.sp, color = SwitchbackMuted)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TripHistoryItemCard(
    trip: TripSession,
    fuel: TripFuel? = null,
    fuelCost: Double? = null,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onViewMap: () -> Unit
) {
    val dateStr = SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(trip.startTime))
    val ecoColor = FuelBand.forAverage(trip.averageLPer100Km)?.textColor ?: SwitchbackInk
    val ecoText = com.example.zoomies.data.hypermiling.EconomyFormat.lPer100(trip.averageLPer100Km, zeroText = "—")
    val line2 = TripRowFormat.line2(
        distanceKm = trip.distanceKm,
        durationSeconds = trip.durationSeconds,
        costCad = fuelCost,
        dfcoSeconds = trip.dfcoTimeSeconds
    )
    val art by rememberRouteArt(trip.id)
    Row(
        modifier = Modifier.fillMaxWidth()
            .defaultMinSize(minHeight = 76.dp)
            .glass(selected = isSelectionMode && isSelected)
            .then(
                if (isSelectionMode) Modifier.clickable { onToggleSelect() }
                else Modifier.combinedClickable(onClick = { onViewMap() }, onLongClick = onLongClick)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(modifier = Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            art?.let { RouteTrail(it, Modifier.size(56.dp), stroke = 2.dp) }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = dateStr, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
                    color = SwitchbackInk, modifier = Modifier.weight(1f, fill = false), maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (trip.hasGpsRoute.not()) TripRowTag("No GPS")
                if (trip.isManualTrip) TripRowTag("manual")
            }
            Text(text = line2, fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (isSelectionMode) {
                Text(
                    text = if (isSelected) "Selected for export" else "Tap to select",
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    color = if (isSelected) SwitchbackInk else SwitchbackMuted, maxLines = 1
                )
            }
        }
        if (isSelectionMode) {
            Box(
                modifier = Modifier.size(26.dp).clip(CircleShape)
                    .then(if (isSelected) Modifier.background(SwitchbackPine) else Modifier.border(1.5.dp, Color.White.copy(alpha = 0.25f), CircleShape)),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) Icon(Icons.Default.Check, "Selected", tint = SwitchbackOnPine, modifier = Modifier.size(15.dp))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(text = ecoText, fontSize = 22.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, color = ecoColor, maxLines = 1)
            if (ecoText != "—") {
                Text(text = "L/100", fontSize = 12.sp, lineHeight = 15.sp, color = SwitchbackMuted, maxLines = 1)
            }
        }
    }
}

/** Small outlined tag on a trip-history row ("No GPS", "manual"). */
@Composable
private fun TripRowTag(text: String) {
    Text(
        text = text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted,
        modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .border(1.dp, Color.White.copy(alpha = 0.16f), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        maxLines = 1
    )
}

@Composable
private fun SampleTripCard(
    whenText: String = "Today · 8:12 AM",
    kmText: String = "64.2",
    ecoText: String = "5.4",
    zeroText: String = "6m 40s",
    durText: String = "52m",
    onViewMap: () -> Unit,
    onShareCsv: () -> Unit
) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Text(text = whenText, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
        Text(text = "No trips recorded yet. These samples show what a trip looks like.", fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SampleStat(kmText, "km", Modifier.weight(1f))
                SampleStat(ecoText, "avg L/100 km", Modifier.weight(1f), valueColor = FuelBand.forAverage(ecoText.toFloatOrNull() ?: 0f)?.textColor ?: SwitchbackInk)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SampleStat(zeroText, "zero-fuel time", Modifier.weight(1f))
                SampleStat(durText, "duration", Modifier.weight(1f))
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillButton("View map", onViewMap, icon = Icons.Default.Map, kind = PillKind.QUIET, modifier = Modifier.weight(1f))
            PillButton("CSV", onShareCsv, icon = Icons.Default.Download, kind = PillKind.QUIET)
        }
    }
}

@Composable
private fun SampleStat(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color = SwitchbackInk) {
    Column(modifier = modifier) {
        Text(text = value, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, color = valueColor, maxLines = 1)
        Text(text = label, fontSize = 12.sp, color = SwitchbackMuted, maxLines = 1)
    }
}
