package com.example.zoomies.ui.screens.trips

import android.annotation.SuppressLint
import android.content.Intent
import android.view.MotionEvent
import android.widget.Toast
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.example.zoomies.data.hypermiling.GearDisplay
import com.example.zoomies.data.hypermiling.MazdaGearEstimator
import com.example.zoomies.data.model.VehicleProfile
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.fuel.FuelMath
import com.example.zoomies.data.fuel.TripFuel
import com.example.zoomies.data.hypermiling.EconomyFormat
import com.example.zoomies.data.model.KnockEpisode
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.weather.WeatherBrief
import com.example.zoomies.theme.SwitchbackBg
import com.example.zoomies.theme.SwitchbackBg2
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.theme.SwitchbackAccent
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackWarning
import com.example.zoomies.ui.alive.GlassDialog
import com.example.zoomies.ui.alive.GlassIconButton
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.LampDot
import com.example.zoomies.ui.alive.LocalMotion
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.MotionLevel
import com.example.zoomies.ui.alive.PanelShape
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.RouteTrail
import com.example.zoomies.ui.alive.TextAction
import com.example.zoomies.ui.alive.glass
import com.example.zoomies.ui.alive.rememberReplay
import com.example.zoomies.ui.alive.rememberRouteArt
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.SectionLabel
import com.example.zoomies.ui.components.StatCell
import com.example.zoomies.ui.components.StatCellView
import com.example.zoomies.ui.components.SwitchbackHeader
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact
import com.example.zoomies.ui.screens.trips.fuel.FuelFormat
import com.example.zoomies.ui.screens.trips.fuel.TripFuelEditor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TripDetailMapScreen(
    trip: TripSession,
    repository: TelemetryRepository,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showDeleteConfirm by remember { mutableStateOf(false) }
    // Exporting/loading the CSV is disk work: do it off the main thread, then share on Main.
    val onShareCsv: () -> Unit = {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { repository.tripRecorder.exportToCsvFile(trip) }
                shareCsvFiles(context, listOf(file), "Export Trip CSV")
            } catch (e: Exception) {
                Toast.makeText(context, "CSV export failed: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Fuel for this trip. The store is process-wide, so a fill-up logged on the trips list (or
    // an assignment refresh) reaches this screen through the flow without a reload.
    val fuelStore = repository.fuelStore
    val fillUps by fuelStore.fillUps.collectAsState()
    val tripFuelByTrip by fuelStore.tripFuel.collectAsState()
    LaunchedEffect(fuelStore) { fuelStore.ensureLoaded() }
    val tripFuel = tripFuelByTrip[trip.id]
    // The fill-up the trip's AUTO fuel came from. Its own timestamp is the label date; the
    // record's updatedAtMs is when the assignment last changed, which may be much later.
    val tripFuelFillUp = tripFuel?.fillUpId?.let { id -> fillUps.firstOrNull { it.id == id } }
    val fuelCost = remember(trip, tripFuel) { FuelMath.tripCost(trip, tripFuel) }
    var showFuelEditor by rememberSaveable { mutableStateOf(false) }

    val dateStr = SimpleDateFormat("MMM d, yyyy • HH:mm", Locale.getDefault()).format(Date(trip.startTime))
    val vehicleProfile by repository.vehicleProfile.collectAsState()
    val gearEstimator = remember { MazdaGearEstimator() }

    // Always the trip's own data. A trip without a GPS route shows the "no route" canvas;
    // it must never be swapped for sample data.
    val effectivePoints = remember(trip) { trip.points }
    val geoPoints = remember(effectivePoints) {
        effectivePoints.filter { it.latitude != null && it.longitude != null }
    }
    val hasGps = geoPoints.size >= 2
    var selectedPoint by remember { mutableStateOf<TripPoint?>(null) }
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    val darkMap = true // App is always dark now (Night dash), so the trip map is always dark.

    // Sync Compose selectedPoint changes to WebView
    LaunchedEffect(selectedPoint, webViewInstance) {
        if (selectedPoint != null) {
            val idx = geoPoints.indexOf(selectedPoint)
            if (idx >= 0) {
                webViewInstance?.evaluateJavascript("window.selectPoint && window.selectPoint($idx);", null)
            }
        } else {
            webViewInstance?.evaluateJavascript("window.clearSelection && window.clearSelection();", null)
        }
    }

    // 4 Summary Metrics (Req #1 & #3)
    // Flagged episodes come from live tracking (or the summary sidecar); sample trips without
    // episodes fall back to the point log so they still show a count.
    val luggingCount = remember(effectivePoints) { calculateLuggingEvents(effectivePoints) }
    val elevationGainMeters = remember(trip) { trip.elevationGainMeters?.toDouble() ?: calculateTotalElevationGain(effectivePoints) }
    val maxAccelG = remember(effectivePoints) { calculateMaxAccelG(effectivePoints) }

    val compact = isLandscapeCompact()
    val zoomIn: () -> Unit = {
        webViewInstance?.evaluateJavascript("document.querySelector('.leaflet-control-zoom-in')?.click();", null)
    }
    val zoomOut: () -> Unit = {
        webViewInstance?.evaluateJavascript("document.querySelector('.leaflet-control-zoom-out')?.click();", null)
    }
    val fitRoute: () -> Unit = {
        webViewInstance?.evaluateJavascript("window.fitRoute && window.fitRoute(true);", null)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .horizontalSafeArea()
    ) {
        SwitchbackHeader(
            title = dateStr,
            onBack = onBackClick,
            compact = compact,
            titleSize = 20.sp,
            subtitle = "%.1f km".format(trip.distanceKm),
            modifier = Modifier.riseIn(0)
        ) {
            GlassIconButton(Icons.Default.Share, "Share CSV", onShareCsv)
            GlassIconButton(Icons.Default.Delete, "Delete", { showDeleteConfirm = true })
        }

        if (compact) {
            // Landscape: the route map owns the left 55 % at full height, the statistics
            // column scrolls on the right.
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TripRouteMapCard(
                    geoPoints = geoPoints,
                    hasGps = hasGps,
                    darkMap = darkMap,
                    selectedPoint = selectedPoint,
                    onPointSelected = { selectedPoint = it },
                    onWebViewReady = { webViewInstance = it },
                    onZoomIn = zoomIn,
                    onZoomOut = zoomOut,
                    onFitRoute = fitRoute,
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight()
                )

                Column(
                    modifier = Modifier
                        .weight(0.45f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = LocalNavSpace.current),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TripHero(
                        trip = trip,
                        fuelCost = fuelCost,
                        compact = true,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )

                    TripStatsPanel(
                        trip = trip,
                        fuelCost = fuelCost,
                        luggingCount = luggingCount,
                        elevationGainMeters = elevationGainMeters,
                        maxAccelG = maxAccelG
                    )

                    TripPostMapSections(
                        trip = trip,
                        selectedPoint = selectedPoint,
                        onSelectPoint = { selectedPoint = it },
                        geoPoints = geoPoints,
                        hasGps = hasGps,
                        gearEstimator = gearEstimator,
                        vehicleProfile = vehicleProfile,
                        tripFuel = tripFuel,
                        fuelFillUpTimeMs = tripFuelFillUp?.timestampMs,
                        fuelCost = fuelCost,
                        onEditFuel = { showFuelEditor = true },
                        compact = true
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp)
                    .padding(bottom = LocalNavSpace.current + 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TripHero(
                    trip = trip,
                    fuelCost = fuelCost,
                    compact = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .riseIn(1)
                        .padding(horizontal = 4.dp)
                )

                TripStatsPanel(
                    trip = trip,
                    fuelCost = fuelCost,
                    luggingCount = luggingCount,
                    elevationGainMeters = elevationGainMeters,
                    maxAccelG = maxAccelG,
                    modifier = Modifier.riseIn(2)
                )

                TripRouteMapCard(
                    geoPoints = geoPoints,
                    hasGps = hasGps,
                    darkMap = darkMap,
                    selectedPoint = selectedPoint,
                    onPointSelected = { selectedPoint = it },
                    onWebViewReady = { webViewInstance = it },
                    onZoomIn = zoomIn,
                    onZoomOut = zoomOut,
                    onFitRoute = fitRoute,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                )

                TripPostMapSections(
                    trip = trip,
                    selectedPoint = selectedPoint,
                    onSelectPoint = { selectedPoint = it },
                    geoPoints = geoPoints,
                    hasGps = hasGps,
                    gearEstimator = gearEstimator,
                    vehicleProfile = vehicleProfile,
                    tripFuel = tripFuel,
                    fuelFillUpTimeMs = tripFuelFillUp?.timestampMs,
                    fuelCost = fuelCost,
                    onEditFuel = { showFuelEditor = true },
                    compact = false
                )
            }
        }
    }

    if (showFuelEditor) {
        TripFuelEditor(
            tripFuel = tripFuel,
            fillUps = fillUps,
            onPickFillUp = { fill ->
                // Picking a fill-up copies its values into a MANUAL choice for this trip only,
                // so later edits to other fill-ups cannot silently change this trip.
                repository.setManualTripFuel(
                    trip.id,
                    fill.id,
                    fill.grade,
                    fill.octane,
                    fill.brand,
                    fill.pricePerLitre
                )
                showFuelEditor = false
            },
            onSetManual = { grade, octane, brand, pricePerLitre ->
                repository.setManualTripFuel(trip.id, null, grade, octane, brand, pricePerLitre)
                showFuelEditor = false
            },
            onRevertToAuto = {
                repository.revertTripFuelToAuto(trip.id)
                showFuelEditor = false
            },
            onDismiss = { showFuelEditor = false }
        )
    }

    if (showDeleteConfirm) {
        GlassDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = "Delete trip log?",
            buttons = {
                PillButton(
                    text = "Cancel",
                    onClick = { showDeleteConfirm = false },
                    kind = PillKind.QUIET
                )
                PillButton(
                    text = "Delete",
                    onClick = {
                        repository.tripRecorder.deleteTrip(trip.id)
                        showDeleteConfirm = false
                        onBackClick()
                    },
                    kind = PillKind.WARNING
                )
            }
        ) {
            Text(
                text = "Are you sure you want to delete this trip and its recorded telemetry?",
                fontSize = 15.sp,
                lineHeight = 21.sp,
                color = SwitchbackMuted
            )
        }
    }
}

/** The drive as a title card standing on the road: its average economy, the headline facts
 * and its route, drawn in and replayable while parked. */
@Composable
private fun TripHero(
    trip: TripSession,
    fuelCost: FuelMath.TripFuelCost,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val avgEco = trip.averageLPer100Km
    val avgEcoColor = FuelBand.forAverage(avgEco)?.textColor ?: SwitchbackInk
    val art by rememberRouteArt(trip.id)
    val replay = rememberReplay(trip.id, art)
    val trailSize = if (compact) 118.dp else 150.dp
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = EconomyFormat.lPer100(avgEco, zeroText = "—"),
                    fontSize = if (compact) 56.sp else 68.sp,
                    lineHeight = if (compact) 60.sp else 74.sp,
                    fontWeight = FontWeight.Bold,
                    color = avgEcoColor,
                    maxLines = 1
                )
                Text(
                    text = "L/100 km",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackMuted,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }
            Text(
                text = "%.1f km · %s · %s".format(
                    trip.distanceKm,
                    TripRowFormat.durationText(trip.durationSeconds),
                    FuelFormat.money(fuelCost.costCad)
                ),
                fontSize = 18.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackInk
            )
        }
        Box(Modifier.size(trailSize)) {
            art?.let {
                RouteTrail(
                    it,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(interactionSource = null, indication = null, onClickLabel = "Replay this drive") { replay.again() },
                    replay = replay
                )
            }
        }
    }
}

/** The interactive route map in a glass rim, or the striped "no GPS" placeholder.
 * The rim sits outside the map so the map itself stays fully interactive and unblurred. */
@Composable
private fun TripRouteMapCard(
    geoPoints: List<TripPoint>,
    hasGps: Boolean,
    darkMap: Boolean,
    selectedPoint: TripPoint?,
    onPointSelected: (TripPoint) -> Unit,
    onWebViewReady: (WebView?) -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onFitRoute: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .glass(PanelShape, solid = true)
            .padding(2.dp)
            .clip(PanelShape)
    ) {
        if (hasGps) {
            InteractiveStreetRouteMap(
                points = geoPoints,
                darkMap = darkMap,
                onPointSelected = onPointSelected,
                onWebViewReady = onWebViewReady,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 10.dp, bottom = 26.dp), // clear of the map's credit line
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SolidGlassIconButton(Icons.Default.ZoomIn, "Zoom in", onZoomIn)
                SolidGlassIconButton(Icons.Default.ZoomOut, "Zoom out", onZoomOut)
                SolidGlassIconButton(Icons.Default.ZoomOutMap, "Fit route", onFitRoute)
            }
        } else {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val stripeColor = SwitchbackBg2
                val stripeWidth = 28f
                var x = -h
                while (x < w + h) {
                    drawLine(
                        color = stripeColor,
                        start = Offset(x, 0f),
                        end = Offset(x + h, h),
                        strokeWidth = stripeWidth
                    )
                    x += stripeWidth * 2
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "No GPS was recorded on this trip",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackInk
                )
                Text(
                    text = "Location was off or not allowed while driving. Distance and fuel come from the car, so they're still right.",
                    fontSize = 13.sp,
                    color = SwitchbackMuted,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

/** A round icon button with solid glass backing, for sitting over the map. */
@Composable
private fun SolidGlassIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .glass(CircleShape, solid = true)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = SwitchbackInk, modifier = Modifier.size(21.dp))
    }
}

/** The rest of the drive's facts in one glass panel: a tidy 3-column grid, with the
 * economy and tire notes as small muted lines in its foot. Unknown values are "—". */
@Composable
private fun TripStatsPanel(
    trip: TripSession,
    fuelCost: FuelMath.TripFuelCost,
    luggingCount: Int,
    elevationGainMeters: Double?,
    maxAccelG: Float,
    modifier: Modifier = Modifier
) {
    val durationSeconds = trip.durationSeconds
    val avgSpeedKmh = if (durationSeconds > 0) trip.distanceKm.toDouble() / (durationSeconds / 3600.0) else null

    val notes = buildList {
        if (trip.hasPartialFuelCoverage) {
            add(
                false to
                    "Economy based on %.1f of %.1f km. OBD data stopped for the rest (engine off or connection lost), so that part is excluded."
                        .format(trip.economyDistanceKm, trip.distanceKm)
            )
        }
        trip.tireLabel?.let { add(false to "Speed corrected for tires: $it (×%.3f).".format(trip.tireCorrection)) }
        val ratio = trip.speedCheckRatio
        if (ratio != null && trip.speedCheckNeedsAttention) {
            val pct = (ratio - 1f) * 100f
            add(
                true to
                    "GPS says the corrected speed reads %.1f%% %s. Check the tire size in Settings; it offers a suggested correction."
                        .format(kotlin.math.abs(pct), if (pct > 0) "low" else "high")
            )
        }
    }

    GlassPanel(modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCellView(
                cell = StatCell("Fuel", "%.2f".format(trip.fuelConsumedLiters), unit = "L"),
                modifier = Modifier.weight(1f)
            )
            StatCellView(
                cell = StatCell("Avg speed", avgSpeedKmh?.let { "%.0f".format(it) } ?: "—", unit = "km/h"),
                modifier = Modifier.weight(1f)
            )
            StatCellView(
                cell = StatCell("Fuel cut", TripRowFormat.dfcoText(trip.dfcoTimeSeconds)),
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCellView(
                cell = StatCell("Idle", TripRowFormat.dfcoText(trip.idleTimeSeconds)),
                modifier = Modifier.weight(1f)
            )
            StatCellView(
                cell = StatCell(
                    "Max speed",
                    if (trip.maxSpeedKmh > 0f) "%.0f".format(trip.maxSpeedKmh) else "—",
                    unit = "km/h"
                ),
                modifier = Modifier.weight(1f)
            )
            StatCellView(
                cell = StatCell(
                    "Elevation gain",
                    elevationGainMeters?.let { "+${it.roundToInt()}" } ?: "—",
                    unit = "m"
                ),
                modifier = Modifier.weight(1f)
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCellView(
                cell = StatCell("Max accel", "%.2f".format(maxAccelG), unit = "g"),
                modifier = Modifier.weight(1f)
            )
            StatCellView(
                cell = StatCell("Lugging", luggingCount.toString()),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.weight(1f))
        }
        if (notes.isNotEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.White.copy(alpha = 0.07f))
            )
            notes.forEach { (needsAction, note) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (needsAction) LampDot(SwitchbackAccent)
                    Text(text = note, fontSize = 13.sp, lineHeight = 18.sp, color = SwitchbackMuted)
                }
            }
        }
    }
}

/** Everything below the map on the trip screen: point inspector, fuel legend, tiles, knock and misfires. */
@Composable
private fun TripPostMapSections(
    trip: TripSession,
    selectedPoint: TripPoint?,
    onSelectPoint: (TripPoint?) -> Unit,
    geoPoints: List<TripPoint>,
    hasGps: Boolean,
    gearEstimator: MazdaGearEstimator,
    vehicleProfile: com.example.zoomies.data.model.VehicleProfile,
    tripFuel: TripFuel?,
    /** The originating fill-up's own timestamp, null when it was deleted or the fuel is manual. */
    fuelFillUpTimeMs: Long?,
    fuelCost: FuelMath.TripFuelCost,
    onEditFuel: () -> Unit,
    compact: Boolean
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 14.dp)
    ) {
// Interactive map point inspection (Req #2)
    val moves = LocalMotion.current == MotionLevel.FULL
    AnimatedVisibility(
        visible = selectedPoint != null,
        enter = if (moves) fadeIn() + expandVertically() else fadeIn(),
        exit = if (moves) fadeOut() + shrinkVertically() else fadeOut()
    ) {
        if (selectedPoint != null) {
            val pt = selectedPoint
            val ptIndex = geoPoints.indexOf(pt)
            val inclineVal = calculatePointIncline(ptIndex, geoPoints)
            val gearRes = gearEstimator.estimateGear(
                pt.speedKmh,
                pt.engineRpm ?: 0f,
                pt.engineLoad ?: 0f,
                vehicleProfile
            )
            val gearStr = when (gearRes.gear) {
                GearDisplay.GEAR_1 -> "1st"
                GearDisplay.GEAR_2 -> "2nd"
                GearDisplay.GEAR_3 -> "3rd"
                GearDisplay.GEAR_4 -> "4th"
                GearDisplay.GEAR_5 -> "5th"
                GearDisplay.GEAR_6 -> "6th"
                GearDisplay.NEUTRAL -> "Neutral"
                GearDisplay.SHIFTING -> "Shift"
            }
            val altStr = pt.altitudeMeters?.let { "${it.roundToInt()}m alt" } ?: ""
            val band = FuelBand.classify(pt)

            GlassPanel(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Selected point",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SwitchbackInk
                        )
                        if (altStr.isNotEmpty()) {
                            Text(
                                text = altStr,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = SwitchbackMuted
                            )
                        }
                    }
                    GlassIconButton(Icons.Default.Close, "Close", { onSelectPoint(null) })
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PointStat(
                        label = "Incline",
                        value = (if (inclineVal >= 0f) "+" else "") + "%.1f%%".format(inclineVal),
                        valueColor = if (inclineVal > 4f) SwitchbackAlert else SwitchbackInk,
                        modifier = Modifier.weight(1f)
                    )
                    PointStat(
                        label = "Load",
                        value = pt.engineLoad?.let { "${it.roundToInt()}%" } ?: "—",
                        valueColor = if ((pt.engineLoad ?: 0f) > 75f) SwitchbackAlert else SwitchbackInk,
                        modifier = Modifier.weight(1f)
                    )
                    PointStat(
                        label = "Gear",
                        value = gearStr,
                        modifier = Modifier.weight(1f)
                    )
                    PointStat(
                        label = "L/100 km",
                        value = if (pt.isDfcoActive) "0.0 DFCO" else EconomyFormat.lPer100(pt.instantLPer100Km),
                        valueColor = band.textColor,
                        modifier = Modifier.weight(1.1f)
                    )
                }
                val flags = buildList {
                    add(band.label)
                    if (pt.knockFlagged) add(pt.knockRetard?.let { "knock retard %.1f°".format(kotlin.math.abs(it)) } ?: "knock retard —")
                    if (pt.isLugging) add("lugging")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 16.dp, height = 6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(band.color)
                    )
                    Text(
                        text = flags.joinToString(" · "),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (pt.knockFlagged || pt.isLugging) SwitchbackAlert else SwitchbackMuted
                    )
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ExtraPointChip("Fuel sys", com.example.zoomies.data.model.fuelSystemStatusLabel(pt.fuelSystemStatus) ?: "—")
                    ExtraPointChip("Volt", pt.controlModuleVoltage?.let { "%.2f V".format(it) } ?: "—")
                    ExtraPointChip("Fuel", pt.fuelLevelPercent?.let { "%.0f%%".format(it) } ?: "—")
                    ExtraPointChip("Ambient", pt.ambientAirTempC?.let { "%.0f °C".format(it) } ?: "—")
                    ExtraPointChip("Cat", pt.catalystTempC?.let { "%.0f °C".format(it) } ?: "—")
                    ExtraPointChip("Purge", pt.evapPurgePercent?.let { "%.0f%%".format(it) } ?: "—")
                    ExtraPointChip("Evap", pt.evapVaporPressurePa?.let { "%.0f Pa".format(it) } ?: "—")
                }
            }
        }
    }

// What the route colours mean, with the share of distance in each
if (hasGps) {
    FuelBandLegend(points = geoPoints)
}

TripFuelCard(
    fuel = tripFuel,
    fillUpTimeMs = fuelFillUpTimeMs,
    cost = fuelCost,
    onEdit = onEditFuel
)

// The day's weather at the start of the trip: cold air, rain and headwind all move economy.
trip.weather?.let { TripWeatherCard(it) }

MisfireSection(trip = trip)

EcuStatusSection(trip = trip)

DailyMode06Section(trip = trip)

// Knock retard is last and starts collapsed: it is the exception report, not the headline.
KnockRetardSection(
    trip = trip,
    ignoreDeg = vehicleProfile.knockIgnoreDeg,
    onSelectEpisode = { episode ->
        val nearest = geoPoints.minByOrNull { kotlin.math.abs(it.timestamp - episode.startMs) }
        if (nearest != null) onSelectPoint(nearest)
    }
)

    }
}

/**
 * The day's weather at the trip's start. Weather is a real input to fuel economy — cold air is
 * denser, rain raises rolling resistance and a headwind adds load — so the brief is stored with
 * the drive rather than guessed at later. A value the lookup did not return shows "—".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TripWeatherCard(weather: WeatherBrief) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Weather at start",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackInk
            )
            Text(text = weather.source, fontSize = 12.sp, color = SwitchbackMuted)
        }
        Text(
            text = weather.brief,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = SwitchbackInk
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ExtraPointChip("Temp", weather.temperatureC?.let { "%.0f °C".format(it) } ?: "—")
            ExtraPointChip("Humidity", weather.humidityPercent?.let { "%.0f%%".format(it) } ?: "—")
            ExtraPointChip("Pressure", weather.pressureHpa?.let { "%.0f hPa".format(it) } ?: "—")
            ExtraPointChip("Rain", weather.precipitationMm?.let { "%.1f mm".format(it) } ?: "—")
            ExtraPointChip("Wind", weather.windSpeedKmh?.let { "%.0f km/h".format(it) } ?: "—")
        }
    }
}

/**
 * The fuel this trip ran on: grade/octane, station, $/L, trip cost and $/100 km, with where the
 * values came from. Everything uncomputable shows "—" (zero-not-fake).
 */
@Composable
private fun TripFuelCard(
    fuel: TripFuel?,
    /** Timestamp of the fill-up the fuel came from; null when deleted or manually entered. */
    fillUpTimeMs: Long?,
    cost: FuelMath.TripFuelCost,
    onEdit: () -> Unit
) {
    GlassPanel(Modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "Fuel", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
            TextAction("Edit", onEdit)
        }

        if (fuel == null) {
            Text(
                text = "No fuel assigned to this trip yet.",
                fontSize = 14.sp,
                color = SwitchbackMuted
            )
        } else {
            Text(
                text = buildString {
                    append(fuel.gradeLabel)
                    append(" · ")
                    append(fuel.brand?.takeIf { it.isNotBlank() } ?: FuelFormat.UNKNOWN)
                    append(" · ")
                    append(FuelFormat.pricePerLitre(fuel.pricePerLitre))
                },
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackInk
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                FuelStat("Trip cost", FuelFormat.money(cost.costCad), Modifier.weight(1f))
                FuelStat("$/100 km", FuelFormat.per100Km(cost.costPer100KmCad), Modifier.weight(1f))
            }
            Text(
                // The label follows the fill-up's own timestamp, never updatedAtMs.
                text = FuelFormat.sourceLabel(fuel.source, fillUpTimeMs),
                fontSize = 13.sp,
                color = SwitchbackMuted
            )
            if (cost.partialCoverage) {
                Text(
                    text = "Cost covers only the part of the trip with fuel data.",
                    fontSize = 13.sp,
                    color = SwitchbackMuted
                )
            }
        }
    }
}

@Composable
private fun FuelStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(text = label, fontSize = 12.sp, color = SwitchbackMuted, maxLines = 1)
        Text(
            text = value,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = SwitchbackInk,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun KnockRetardSection(
    trip: TripSession,
    ignoreDeg: Float,
    onSelectEpisode: (KnockEpisode) -> Unit
) {
    val flagged = trip.knockEpisodes.filter { it.flagged }
    val excused = trip.knockEpisodes.filterNot { it.flagged }
    val peak = trip.knockEpisodes.maxOfOrNull { it.peakRetardDeg }
    val totalMs = trip.knockEpisodes.sumOf { it.durationMs }
    var expanded by rememberSaveable(trip.id) { mutableStateOf(false) }
    var showExcused by remember(trip.id) { mutableStateOf(false) }
    val moves = LocalMotion.current == MotionLevel.FULL

    GlassPanel(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Knock retard",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackInk
                )
                if (trip.knockEpisodes.isEmpty()) {
                    Text(
                        text = "No retard over the %.1f° leeway.".format(ignoreDeg),
                        fontSize = 13.sp,
                        color = SwitchbackMuted
                    )
                } else {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = SwitchbackMuted)) {
                                append("${trip.knockEpisodes.size} episodes · ")
                            }
                            withStyle(SpanStyle(color = if (flagged.isNotEmpty()) SwitchbackAccent else SwitchbackMuted)) {
                                append("${flagged.size} flagged")
                            }
                            withStyle(SpanStyle(color = SwitchbackMuted)) {
                                append(" · peak ")
                                append(peak?.let { "%.1f°".format(it) } ?: "—")
                                append(" · ")
                                append(formatEpisodeDuration(totalMs))
                                append(" in retard")
                                if (trip.knockEpisodesTruncated) append(" · list capped at 1000")
                            }
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (expanded) "Collapse knock retard" else "Expand knock retard",
                tint = SwitchbackMuted,
                modifier = Modifier.size(22.dp)
            )
        }

        AnimatedVisibility(
            visible = expanded && trip.knockEpisodes.isNotEmpty(),
            enter = if (moves) fadeIn() + expandVertically() else fadeIn(),
            exit = if (moves) fadeOut() + shrinkVertically() else fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (trip.knockEpisodes.any { it.derivedFromPoints }) {
                    Text(
                        text = "(from 1-second log, approximate)",
                        fontSize = 12.sp,
                        color = SwitchbackMuted
                    )
                }

                flagged.forEachIndexed { index, episode ->
                    if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
                    KnockEpisodeRow(episode = episode, flagged = true, onClick = { onSelectEpisode(episode) })
                }

                if (excused.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showExcused = !showExcused }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${if (showExcused) "▾" else "▸"} Excused (${excused.size})",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = SwitchbackMuted
                        )
                    }
                    AnimatedVisibility(
                        visible = showExcused,
                        enter = if (moves) fadeIn() + expandVertically() else fadeIn(),
                        exit = if (moves) fadeOut() + shrinkVertically() else fadeOut()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            excused.forEachIndexed { index, episode ->
                                if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
                                KnockEpisodeRow(episode = episode, flagged = false, onClick = { onSelectEpisode(episode) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KnockEpisodeRow(episode: KnockEpisode, flagged: Boolean, onClick: () -> Unit) {
    val time = SimpleDateFormat("h:mm:ss a", Locale.getDefault()).format(Date(episode.startMs))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = SwitchbackInk)) {
                    append("$time · peak ")
                }
                withStyle(SpanStyle(color = SwitchbackAccent)) {
                    append("%.1f°".format(episode.peakRetardDeg))
                }
                withStyle(SpanStyle(color = SwitchbackInk)) {
                    append(" · avg %.1f°".format(episode.avgRetardDeg))
                }
            },
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = buildString {
                append(formatEpisodeDuration(episode.durationMs))
                append(" · ")
                append(episode.rpmAtPeak?.let { "%.0f rpm".format(it) } ?: "— rpm")
                append(" · fill ")
                append(episode.maxFill?.let { "%.0f%%".format(it * 100f) } ?: "—")
                append(" · ")
                append(episode.speedAtPeakKmh?.let { "%.0f km/h".format(it) } ?: "— km/h")
                append(" · timing ")
                append(episode.timingAtPeakDeg?.let { "%.1f°".format(it) } ?: "—")
                append(" · IAT ")
                append(episode.iatC?.let { "%.0f°C".format(it) } ?: "—")
                if (!flagged) append(if (episode.hardPull) " · hard pull" else " · brief / small")
            },
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = SwitchbackMuted
        )
    }
}

/**
 * Mode 06 misfire counters recorded during the trip: the last read per cylinder, the change
 * since the first read, the ten-cycle EWMA, and how often the counters were sampled.
 */
@Composable
private fun MisfireSection(trip: TripSession) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Text(
            text = "Misfires (Mode 06)",
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = SwitchbackInk
        )

        when {
            trip.misfireSupported == false -> Text(
                text = "Not supported by the ECU.",
                fontSize = 14.sp,
                color = SwitchbackMuted
            )
            trip.misfireSnapshots.isEmpty() -> Text(
                text = "No reads this trip (too short or engine off).",
                fontSize = 14.sp,
                color = SwitchbackMuted
            )
            else -> {
                val changes = trip.misfireChanges()
                if (changes.isEmpty()) {
                    Text(text = "No per-cylinder counters in the reads.", fontSize = 14.sp, color = SwitchbackMuted)
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(text = "Cylinder", fontSize = 12.sp, color = SwitchbackMuted, modifier = Modifier.weight(1f))
                        Text(text = "Last read", fontSize = 12.sp, color = SwitchbackMuted, modifier = Modifier.weight(1f))
                        Text(text = "This trip", fontSize = 12.sp, color = SwitchbackMuted, modifier = Modifier.weight(1f))
                        Text(text = "10-cyc avg", fontSize = 12.sp, color = SwitchbackMuted, modifier = Modifier.weight(1f))
                    }
                }
                changes.forEach { change ->
                    val last = change.lastCycleCount
                    val delta = change.changeDuringTrip
                    val ink = if ((last ?: 0) > 0) SwitchbackAlert else SwitchbackInk
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(text = "Cyl ${change.cylinder}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ink, modifier = Modifier.weight(1f))
                        Text(text = last?.toString() ?: "—", fontSize = 14.sp, color = ink, modifier = Modifier.weight(1f))
                        Text(text = delta?.let { if (it >= 0) "+$it" else "$it" } ?: "—", fontSize = 14.sp, color = ink, modifier = Modifier.weight(1f))
                        Text(text = change.tenCycleAverage?.toString() ?: "—", fontSize = 14.sp, color = ink, modifier = Modifier.weight(1f))
                    }
                }
                trip.lastMisfireSnapshot?.allCylindersCurrentCycle?.let { all ->
                    Text(
                        text = "All cylinders (current drive cycle): $all",
                        fontSize = 13.sp,
                        color = SwitchbackMuted
                    )
                }
                val times = trip.misfireSnapshots.joinToString(", ") {
                    SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(it.timestampMs))
                }
                Text(
                    text = "${trip.misfireSnapshots.size} reads · $times",
                    fontSize = 12.sp,
                    color = SwitchbackMuted
                )
            }
        }
    }
}

/** "12.4 s" for short pulls, "3m 05s" once they get long. */
private fun formatEpisodeDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000.0
    return if (totalSeconds < 60.0) {
        "%.1f s".format(totalSeconds)
    } else {
        val minutes = (durationMs / 60_000L).toInt()
        val seconds = ((durationMs % 60_000L) / 1000L).toInt()
        "%dm %02ds".format(minutes, seconds)
    }
}

/**
 * Legend for the route colours: one chip per band that appears on this trip, with the
 * share of the driven distance spent in it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FuelBandLegend(points: List<TripPoint>, modifier: Modifier = Modifier) {
    val shares = remember(points) { FuelBand.distanceShare(points) }
    GlassPanel(modifier.fillMaxWidth()) {
        SectionLabel("Route colour · L/100 km")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FuelBand.entries.filter { it in shares }.forEach { band ->
                val pct = (shares.getValue(band) * 100f).roundToInt()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 16.dp, height = 6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(band.color)
                    )
                    Text(
                        text = band.label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SwitchbackInk
                    )
                    Text(
                        text = "${band.rangeText} · ${if (pct == 0) "<1" else pct}%",
                        fontSize = 13.sp,
                        color = SwitchbackMuted
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.TouchApp,
                contentDescription = null,
                tint = SwitchbackRedBright,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Tap the route to inspect incline, load, gear & L/100 km",
                fontSize = 13.sp,
                color = SwitchbackMuted
            )
        }
    }
}

private const val MAP_BG_LIGHT = "#F2F3F0"
private const val MAP_BG_DARK = "#111315"

/**
 * Trip route on a Leaflet street map (Esri light / dark gray canvas tiles), coloured by
 * [FuelBand]. The page is built off the main thread; until it is ready a placeholder shows.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InteractiveStreetRouteMap(
    points: List<TripPoint>,
    darkMap: Boolean,
    onPointSelected: (TripPoint) -> Unit,
    onWebViewReady: (WebView?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val currentPoints by rememberUpdatedState(points)
    val currentOnPointSelected by rememberUpdatedState(onPointSelected)

    val html by produceState<String?>(initialValue = null, points, darkMap) {
        value = withContext(Dispatchers.Default) {
            val css = runCatching { context.assets.open("leaflet/leaflet.css").bufferedReader().use { it.readText() } }.getOrDefault("")
            val js = runCatching { context.assets.open("leaflet/leaflet.js").bufferedReader().use { it.readText() } }.getOrDefault("")
            buildStreetRouteHtml(points, css, js, darkMap)
        }
    }

    Box(
        modifier = modifier.background(Color(android.graphics.Color.parseColor(if (darkMap) MAP_BG_DARK else MAP_BG_LIGHT))),
        contentAlignment = Alignment.Center
    ) {
        val page = html
        if (page == null) {
            Text(
                text = "Loading map…",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = com.example.zoomies.theme.SwitchbackMuted
            )
        } else {
            key(page) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.cacheMode = WebSettings.LOAD_DEFAULT
                            settings.userAgentString = "${settings.userAgentString} ZoomiesApp/1.0"
                            setBackgroundColor(SwitchbackBg.toArgb())

                            // Let the map pan and zoom without the page scroll stealing the gesture.
                            setOnTouchListener { v, event ->
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
                                }
                                false
                            }

                            addJavascriptInterface(object {
                                @JavascriptInterface
                                fun onPointClicked(index: Int) {
                                    post { currentPoints.getOrNull(index)?.let(currentOnPointSelected) }
                                }
                            }, "AndroidBridge")

                            // The page's own zoom and fit controls are replaced by the glass
                            // buttons overlaid in Compose; hiding them here keeps one set.
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String) {
                                    view.evaluateJavascript(
                                        "var z=document.querySelector('.leaflet-control-zoom'); if(z) z.style.display='none';" +
                                            "var f=document.querySelector('.fit-btn'); if(f) f.style.display='none';",
                                        null
                                    )
                                }

                                /** The map's credit links open in the browser, never in place of the map. */
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    return true
                                }
                            }
                            loadDataWithBaseURL("https://zoomies.app/", page, "text/html", "UTF-8", null)
                            onWebViewReady(this)
                        }
                    },
                    onRelease = { webView ->
                        onWebViewReady(null)
                        webView.stopLoading()
                        webView.destroy()
                    }
                )
            }
        }
    }
}

/**
 * Self-contained map page: inline Leaflet, Esri canvas tiles, the route split into runs of the
 * same [FuelBand], start/finish, OBD-lost and knock pins. Point details live in the Compose
 * card, so the page only reports the tapped index through `AndroidBridge.onPointClicked`.
 */
private fun buildStreetRouteHtml(
    points: List<TripPoint>,
    leafletCss: String,
    leafletJs: String,
    darkMap: Boolean
): String {
    val validPoints = points.filter { it.latitude != null && it.longitude != null }
    // [lat, lon, band, knockFlagged, obdStale]
    val pointsJson = validPoints.joinToString(",", "[", "]") { pt ->
        String.format(
            Locale.US, "[%.6f,%.6f,%d,%d,%d]",
            pt.latitude, pt.longitude, FuelBand.classify(pt).ordinal,
            if (pt.knockFlagged) 1 else 0, if (pt.obdStale) 1 else 0
        )
    }
    val bandColorsJson = FuelBand.entries.joinToString(",", "[", "]") { "\"${it.hex}\"" }
    val tileStyle = if (darkMap) "Dark" else "Light"
    val bg = if (darkMap) MAP_BG_DARK else MAP_BG_LIGHT
    val halo = if (darkMap) "#0B0E0C" else "#FFFFFF"
    val chipBg = if (darkMap) "rgba(32,38,35,0.94)" else "rgba(255,255,255,0.94)"
    val chipInk = if (darkMap) "#E6EAE7" else "#17201C"
    val chipLine = if (darkMap) "rgba(255,255,255,0.12)" else "rgba(23,32,28,0.12)"

    return """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<style>
$leafletCss
html, body { margin: 0; padding: 0; width: 100%; height: 100%; overflow: hidden; background: $bg;
  font-family: Roboto, -apple-system, sans-serif; -webkit-user-select: none; user-select: none; }
#map { position: absolute; inset: 0; background: $bg; }
.leaflet-container { background: $bg; font-family: inherit; }
.leaflet-control-zoom { border: 1px solid $chipLine !important; border-radius: 12px !important; overflow: hidden;
  box-shadow: 0 1px 4px rgba(0,0,0,0.15) !important; }
.leaflet-control-zoom a { background: $chipBg !important; color: $chipInk !important; border-color: $chipLine !important;
  width: 32px !important; height: 32px !important; line-height: 30px !important; font-size: 18px !important; }
.leaflet-control-attribution { background: transparent !important; color: ${if (darkMap) "#8A948F" else "#7D8A82"} !important;
  font-size: 9px !important; padding: 0 6px 2px !important; }
.leaflet-control-attribution a { color: inherit !important; text-decoration: none; }
.fit-btn { position: absolute; top: 10px; right: 10px; z-index: 1000; width: 36px; height: 36px; border-radius: 50%;
  background: $chipBg; border: 1px solid $chipLine; box-shadow: 0 1px 4px rgba(0,0,0,0.15);
  display: flex; align-items: center; justify-content: center; padding: 0; }
.fit-btn svg { width: 18px; height: 18px; stroke: $chipInk; fill: none; stroke-width: 2; stroke-linecap: round; stroke-linejoin: round; }
.offline { position: absolute; left: 10px; top: 10px; z-index: 1000; display: none; padding: 5px 10px; border-radius: 10px;
  background: $chipBg; border: 1px solid $chipLine; color: $chipInk; font-size: 11px; font-weight: 600; }
.pin { display: flex; align-items: center; justify-content: center; border-radius: 50%; font-weight: 800;
  font-size: 11px; border: 2px solid #FFFFFF; box-shadow: 0 1px 3px rgba(0,0,0,0.35); box-sizing: border-box; }
.pin-a { background: #D0202E; color: #FFFFFF; }
.pin-b { background: #F2F3F5; color: #111315; }
.pin-off { background: #4A5159; color: #FFFFFF; font-size: 10px; }
.pin-knock { background: #EBC166; border: 1px solid #FFFFFF; }
.sel-ring { border-radius: 50%; border: 3px solid ${if (darkMap) "#FFFFFF" else "#17201C"};
  background: rgba(235,193,102,0.55); box-shadow: 0 0 0 3px rgba(235,193,102,0.35); box-sizing: border-box; }
</style>
</head>
<body>
<div id="map"></div>
<div id="offline" class="offline">Map tiles offline · route still shown</div>
<button class="fit-btn" onclick="fitRoute(true)" aria-label="Fit route">
  <svg viewBox="0 0 24 24"><path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/></svg>
</button>
<script>
$leafletJs
</script>
<script>
(function() {
  var pts = $pointsJson;
  var bandColors = $bandColorsJson;
  var map = null, route = null, selMarker = null, pendingSel = null, userMoved = false;

  function hasSize() {
    var r = document.getElementById('map').getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }

  function fitRoute(animate) {
    if (!map || !route) return;
    var b = route.getBounds();
    if (b.isValid()) map.fitBounds(b, { padding: [28, 28], maxZoom: 17, animate: !!animate });
    userMoved = false;
  }
  window.fitRoute = fitRoute;

  function init() {
    map = L.map('map', { zoomControl: false, preferCanvas: true, attributionControl: true });
    map.attributionControl.setPrefix(false);
    L.control.zoom({ position: 'bottomright' }).addTo(map);

    // Esri gray canvas: muted, keyless. Base and street labels are separate layers.
    var esri = 'https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_${tileStyle}_Gray_';
    var tiles = L.tileLayer(esri + 'Base/MapServer/tile/{z}/{y}/{x}', {
      maxNativeZoom: 16, maxZoom: 19,
      attribution: 'Tiles © Esri · © OpenStreetMap contributors'
    }).addTo(map);
    L.tileLayer(esri + 'Reference/MapServer/tile/{z}/{y}/{x}', { maxNativeZoom: 16, maxZoom: 19 }).addTo(map);
    var tileErrors = 0, tileLoads = 0;
    tiles.on('tileerror', function() {
      tileErrors++;
      if (tileLoads === 0 && tileErrors >= 3) document.getElementById('offline').style.display = 'block';
    });
    tiles.on('tileload', function() {
      tileLoads++;
      document.getElementById('offline').style.display = 'none';
    });
    window.addEventListener('online', function() { tileErrors = 0; tiles.redraw(); });

    route = L.featureGroup().addTo(map);
    if (pts.length >= 2) {
      var all = pts.map(function(p) { return [p[0], p[1]]; });
      L.polyline(all, { color: '$halo', weight: 9, opacity: 0.85, lineCap: 'round', lineJoin: 'round', interactive: false }).addTo(route);

      // Segment i-1 -> i takes the band of point i; consecutive segments of one band form a run.
      var runFrom = 0, runBand = pts[1][2];
      for (var i = 2; i <= pts.length; i++) {
        if (i === pts.length || pts[i][2] !== runBand) {
          var coords = [];
          for (var j = runFrom; j <= i - 1; j++) coords.push([pts[j][0], pts[j][1]]);
          L.polyline(coords, { color: bandColors[runBand], weight: 5, opacity: 1, lineCap: 'round', lineJoin: 'round', interactive: false }).addTo(route);
          if (i < pts.length) { runFrom = i - 1; runBand = pts[i][2]; }
        }
      }

      function pin(lat, lon, cls, html, size, z) {
        L.marker([lat, lon], {
          icon: L.divIcon({ className: 'pin ' + cls, html: html, iconSize: [size, size], iconAnchor: [size / 2, size / 2] }),
          interactive: false, keyboard: false, zIndexOffset: z
        }).addTo(route);
      }
      for (var s = 1; s < pts.length; s++) {
        if (pts[s][4] && !pts[s - 1][4]) pin(pts[s][0], pts[s][1], 'pin-off', '⏻', 20, 500);
      }
      for (var k = 0; k < pts.length; k++) {
        if (pts[k][3] && (k === 0 || !pts[k - 1][3])) pin(pts[k][0], pts[k][1], 'pin-knock', '', 8, 600);
      }
      var last = pts[pts.length - 1];
      pin(pts[0][0], pts[0][1], 'pin-a', 'A', 22, 800);
      pin(last[0], last[1], 'pin-b', 'B', 22, 900);

      // Tap near the route selects the closest point (within ~48 px).
      map.on('click', function(e) {
        var tap = e.containerPoint, best = -1, bestD = 48 * 48;
        for (var i = 0; i < pts.length; i++) {
          var c = map.latLngToContainerPoint([pts[i][0], pts[i][1]]);
          var dx = c.x - tap.x, dy = c.y - tap.y, d = dx * dx + dy * dy;
          if (d < bestD) { bestD = d; best = i; }
        }
        if (best < 0) return;
        showSelection(best, false);
        if (window.AndroidBridge) window.AndroidBridge.onPointClicked(best);
      });
      fitRoute(false);
    } else if (pts.length === 1) {
      map.setView([pts[0][0], pts[0][1]], 16);
    }
    // Only the driver's own pans and zooms stop the auto re-fit on resize.
    map.on('dragstart', function() { userMoved = true; });
    var mapEl = document.getElementById('map');
    mapEl.addEventListener('touchstart', function(e) { if (e.touches.length > 1) userMoved = true; }, { passive: true });
    document.querySelector('.leaflet-control-zoom').addEventListener('click', function() { userMoved = true; });
    if (pendingSel !== null) { var p = pendingSel; pendingSel = null; window.selectPoint(p); }
  }

  function showSelection(idx, pan) {
    var ll = L.latLng(pts[idx][0], pts[idx][1]);
    if (!selMarker) {
      selMarker = L.marker(ll, {
        icon: L.divIcon({ className: 'sel-ring', iconSize: [22, 22], iconAnchor: [11, 11] }),
        interactive: false, keyboard: false, zIndexOffset: 2000
      }).addTo(map);
    } else {
      selMarker.setLatLng(ll);
    }
    if (pan && !map.getBounds().pad(-0.1).contains(ll)) map.panTo(ll, { animate: true, duration: 0.4 });
  }

  window.selectPoint = function(idx) {
    if (idx < 0 || idx >= pts.length) return;
    if (!map) { pendingSel = idx; return; }
    showSelection(idx, true);
  };
  window.clearSelection = function() {
    pendingSel = null;
    if (map && selMarker) { map.removeLayer(selMarker); selMarker = null; }
  };

  // Leaflet needs a laid-out container: wait for a real size, then follow any resize.
  function onResize() {
    if (!map) { if (hasSize()) init(); return; }
    map.invalidateSize(false);
    if (!userMoved) fitRoute(false);
  }
  if (window.ResizeObserver) new ResizeObserver(onResize).observe(document.getElementById('map'));
  window.addEventListener('resize', onResize);
  (function waitForSize() { if (map) return; if (hasSize()) init(); else requestAnimationFrame(waitForSize); })();
})();
</script>
</body>
</html>
""".trimIndent()
}

/**
 * Total elevation gain in metres, using the jitter-resistant filter in [TripMath]
 * (accuracy filter, median smoothing, 3 m hysteresis). Null when there is not enough data.
 */
fun calculateTotalElevationGain(points: List<TripPoint>): Double? =
    com.example.zoomies.data.hypermiling.TripMath.elevationGainMeters(points)?.toDouble()

/**
 * Counts distinct knock events across trip points, debouncing consecutive points.
 */
fun calculateKnockEvents(points: List<TripPoint>): Int {
    var count = 0
    var inEvent = false
    for (pt in points) {
        // Only retard outside the leeway (see KnockMonitor) counts as an event.
        val isKnock = pt.knockFlagged
        if (isKnock && !inEvent) {
            count++
            inEvent = true
        } else if (!isKnock) {
            inEvent = false
        }
    }
    return count
}

/**
 * Counts distinct lugging events across trip points, debouncing consecutive points.
 */
fun calculateLuggingEvents(points: List<TripPoint>): Int {
    var count = 0
    var inEvent = false
    for (pt in points) {
        if (pt.isLugging && !inEvent) {
            count++
            inEvent = true
        } else if (!pt.isLugging) {
            inEvent = false
        }
    }
    return count
}

/**
 * Calculates maximum forward acceleration in g.
 */
fun calculateMaxAccelG(points: List<TripPoint>): Float {
    return (points.maxOfOrNull { it.accelerationG } ?: 0f).coerceAtLeast(0f)
}

/**
 * Calculates incline percentage for a given point index using altitude and GPS distance.
 * If slopePercent is already stored and non-zero, uses that; otherwise computes
 * vertical rise / horizontal run * 100%.
 */
fun calculatePointIncline(index: Int, points: List<TripPoint>): Float {
    if (index !in points.indices) return 0f
    val pt = points[index]
    if (pt.slopePercent != 0f) return pt.slopePercent

    val prev = if (index > 0) points[index - 1] else pt
    val next = if (index < points.size - 1) points[index + 1] else pt

    val altPrev = prev.altitudeMeters ?: pt.altitudeMeters ?: return 0f
    val altNext = next.altitudeMeters ?: pt.altitudeMeters ?: return 0f

    val latPrev = prev.latitude ?: pt.latitude ?: return 0f
    val lonPrev = prev.longitude ?: pt.longitude ?: return 0f
    val latNext = next.latitude ?: pt.latitude ?: return 0f
    val lonNext = next.longitude ?: pt.longitude ?: return 0f

    val distanceM = calculateHaversineDistanceMeters(latPrev, lonPrev, latNext, lonNext)
    if (distanceM < 3.0) return 0f

    val riseM = altNext - altPrev
    return ((riseM / distanceM) * 100.0).toFloat().coerceIn(-30f, 30f)
}

/**
 * Computes great-circle distance between two GPS coordinates in meters.
 */
fun calculateHaversineDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371000.0 // Earth radius in meters
    val lat1Rad = Math.toRadians(lat1)
    val lat2Rad = Math.toRadians(lat2)
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val sinDLat = sin(dLat / 2)
    val sinDLon = sin(dLon / 2)
    val a = sinDLat * sinDLat + cos(lat1Rad) * cos(lat2Rad) * sinDLon * sinDLon
    val c = 2 * atan2(sqrt(a), sqrt(1.0 - a))
    return r * c
}

/**
 * Generates realistic sample hill-climb trip points with varying elevation, gears, loads,
 * knock events, and lugging events for testing and demo playback.
 */
fun generateSampleHillClimbPoints(): List<TripPoint> {
    val now = System.currentTimeMillis() - 1800000L
    val startLat = 45.3850
    val startLon = -75.6950

    // 36 points tracing an ascent from 120m to 285m, summit, and descent
    val elevationProfile = listOf(
        // Flat approach (pts 0-5)
        120.0, 121.0, 120.5, 122.0, 123.0, 125.0,
        // Gradual incline 3-4% (pts 6-11)
        129.0, 134.0, 140.0, 146.0, 153.0, 161.0,
        // Steep hill climb 6-7.5% (pts 12-19)
        170.0, 180.0, 191.0, 203.0, 215.0, 228.0, 242.0, 256.0,
        // Summit crest & transition (pts 20-25)
        268.0, 276.0, 282.0, 285.0, 285.5, 284.0,
        // Scenic descent & DFCO (pts 26-31)
        278.0, 269.0, 258.0, 245.0, 232.0, 220.0,
        // Valley run (pts 32-35)
        212.0, 208.0, 205.0, 204.0
    )

    return elevationProfile.mapIndexed { idx, alt ->
        val t = now + idx * 4000L
        val lat = startLat + idx * 0.0018 + (sin(idx.toDouble() * 0.5) * 0.0008)
        val lon = startLon + idx * 0.0022 + (cos(idx.toDouble() * 0.4) * 0.0006)

        // Telemetry dynamics based on segment
        val d = when (idx) {
            in 0..5 -> SamplePointDynamics(62f, 1800f, 38f, 5.2f, false, 0f, false, 0.12f)
            in 6..11 -> SamplePointDynamics(56f, 1720f, 58f, 7.1f, false, 0f, false, 0.18f)
            in 12..18 -> SamplePointDynamics(48f, 2350f, 78f, 9.6f, false, 0f, false, 0.28f)
            19 -> SamplePointDynamics(46f, 2450f, 86f, 11.2f, false, -0.8f, false, 0.44f) // Knock event!
            in 20..23 -> SamplePointDynamics(50f, 2300f, 72f, 8.8f, false, 0f, false, 0.20f)
            24 -> SamplePointDynamics(38f, 1250f, 88f, 10.4f, false, 0f, true, 0.08f) // Lugging event!
            25 -> SamplePointDynamics(52f, 2100f, 48f, 6.2f, false, 0f, false, 0.15f)
            in 26..31 -> SamplePointDynamics(65f, 2050f, 16f, 0.0f, true, 0f, false, -0.15f) // DFCO descent!
            else -> SamplePointDynamics(60f, 1780f, 35f, 4.9f, false, 0f, false, 0.10f)
        }

        TripPoint(
            timestamp = t,
            latitude = lat,
            longitude = lon,
            altitudeMeters = alt,
            speedKmh = d.speed,
            accelerationG = d.accel,
            slopePercent = 0f,
            instantLPer100Km = d.l100,
            fuelFlowLitersPerHour = if (d.isDfco) 0f else d.speed * d.l100 / 100f,
            engineRpm = d.rpm,
            engineLoad = d.load,
            relativeThrottlePercent = if (d.isDfco) 0f else d.load * 0.75f,
            isDfcoActive = d.isDfco,
            ignitionTiming = if (d.knock != 0f) 14.5f else 22.0f,
            knockRetard = d.knock,
            isLugging = d.isLug,
            isAboutToLug = false,
            coolantTempC = 88f,
            intakeAirTempC = 22f,
            fuelRailPressureActualBar = 118f
        )
    }
}

private data class SamplePointDynamics(
    val speed: Float,
    val rpm: Float,
    val load: Float,
    val l100: Float,
    val isDfco: Boolean,
    val knock: Float,
    val isLug: Boolean,
    val accel: Float
)

/**
 * Creates a complete mock TripSession with realistic hill climb data for testing and demo.
 */
fun createSampleHillClimbTrip(): TripSession {
    val pts = generateSampleHillClimbPoints()
    return TripSession(
        id = "sample-hill-climb",
        title = "Gatineau Ridge Climb",
        startTime = pts.first().timestamp,
        endTime = pts.last().timestamp,
        distanceKm = 64.2f,
        fuelConsumedLiters = 3.47f,
        idleTimeSeconds = 45L,
        idleFuelLiters = 0.05f,
        dfcoTimeSeconds = 400L,
        maxSpeedKmh = 72f,
        ecoScore = 88,
        points = pts
    )
}

/** Codes-cleared counters, MIL history and readiness, from the quiet once-per-trip read. */
@Composable
private fun EcuStatusSection(trip: TripSession) {
    val status = trip.latestEcuStatus
    GlassPanel(Modifier.fillMaxWidth()) {
        Text(text = "ECU status", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
        if (status == null) {
            Text(
                text = "Not recorded (the ECU did not answer the status counters).",
                fontSize = 14.sp,
                color = SwitchbackMuted
            )
        } else {
            trip.joinedEngineStartSeconds?.let {
                Text(
                    text = "App joined %.1f min after engine start.".format(it / 60.0),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SwitchbackWarning
                )
            }
            val cleared = buildList {
                status.kmSinceCodesCleared?.let { add("$it km") }
                status.warmUpsSinceCodesCleared?.let { add("$it warm-ups") }
                status.minutesSinceCodesCleared?.let { add("$it min") }
            }
            Text(
                text = "Codes cleared: " + (if (cleared.isEmpty()) "unknown" else "${cleared.joinToString(" / ")} ago"),
                fontSize = 14.sp,
                color = SwitchbackInk
            )
            val milHistory = buildList {
                status.kmWithMilOn?.let { add("$it km") }
                status.minutesWithMilOn?.let { add("$it min") }
            }
            Text(
                text = "MIL: " + (status.milOn?.let { if (it) "on" else "off" } ?: "unknown") +
                    (if (milHistory.isEmpty()) "" else " · with MIL on ${milHistory.joinToString(" / ")}"),
                fontSize = 14.sp,
                color = if (status.milOn == true) SwitchbackAlert else SwitchbackMuted
            )
            if (status.readinessMonitors.isNotEmpty()) {
                val incomplete = status.readinessMonitors.filter { it.isAvailable && !it.isComplete }
                Text(
                    text = if (incomplete.isEmpty()) {
                        "Readiness: all available monitors complete."
                    } else {
                        "Readiness incomplete: ${incomplete.joinToString(", ") { it.name }}"
                    },
                    fontSize = 14.sp,
                    color = if (incomplete.isEmpty()) SwitchbackOk else SwitchbackWarning,
                    lineHeight = 19.sp
                )
            }
        }
    }
}

/** The once-a-day full Mode 06 monitor read, with each value against its own limits. */
@Composable
private fun DailyMode06Section(trip: TripSession) {
    GlassPanel(Modifier.fillMaxWidth()) {
        Text(text = "Daily Mode 06 monitors", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
        if (trip.mode06Monitors.isEmpty()) {
            Text(text = "Not recorded for this trip.", fontSize = 14.sp, color = SwitchbackMuted)
        } else {
            trip.mode06Monitors.forEach { m ->
                Text(
                    text = "${m.name}: %.1f %s (limits %.1f–%.1f) %s".format(
                        m.value, m.unit, m.minLimit, m.maxLimit, if (m.passed) "pass" else "FAIL"
                    ),
                    fontSize = 13.sp,
                    color = if (m.passed) SwitchbackInk else SwitchbackAlert,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

private const val COLLAPSED_LINES = 10

/** One value-over-label readout in the selected point panel. */
@Composable
private fun PointStat(label: String, value: String, valueColor: Color = SwitchbackInk, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(text = label, fontSize = 12.sp, color = SwitchbackMuted, maxLines = 1)
        Text(
            text = value,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

/** One small label/value pair for the extra polled PIDs in the point inspector. */
@Composable
private fun ExtraPointChip(label: String, value: String) {
    Column {
        Text(
            text = label,
            fontSize = 12.sp,
            color = SwitchbackMuted,
            maxLines = 1
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = SwitchbackInk,
            maxLines = 1
        )
    }
}
