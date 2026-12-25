package com.example.zoomies.ui.screens.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.fuel.FuelMath
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.alive.GlassChip
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.LampDot
import com.example.zoomies.ui.alive.LocalMotion
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.Motion
import com.example.zoomies.ui.alive.MotionLevel
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.RouteArt
import com.example.zoomies.ui.alive.RouteTrail
import com.example.zoomies.ui.alive.TextAction
import com.example.zoomies.ui.alive.focusIn
import com.example.zoomies.ui.alive.rememberReplay
import com.example.zoomies.ui.alive.rememberRouteArt
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.SectionLabel
import com.example.zoomies.ui.components.StatCell
import com.example.zoomies.ui.components.StatCellView
import com.example.zoomies.ui.components.SwitchbackHeader
import com.example.zoomies.ui.components.SwitchbackScreen
import com.example.zoomies.ui.components.connectionLook
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact
import com.example.zoomies.ui.screens.dashboard.EngineHealthRules
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val RECENT_DRIVES = 10

/**
 * Home: the view through the windscreen. The drive you pick is written on the road and, parked,
 * driven again by a light along its route. Below it, the week, the tank and the engine.
 * None of the car's own dials (speed, rpm, fuel level) are repeated here.
 */
@Composable
fun HomeScreen(
    repository: TelemetryRepository,
    onNavigate: (SwitchbackScreen) -> Unit,
    onOpenTrip: (String) -> Unit,
    onLogFillUp: () -> Unit,
    onOpenAdapter: () -> Unit,
    modifier: Modifier = Modifier
) {
    val readings by repository.sensorReadings.collectAsState()
    val metrics by repository.hypermilingMetrics.collectAsState()
    val connectionState by repository.connectionManager.connectionState.collectAsState()
    val savedAdapter by repository.savedAdapter.collectAsState()
    val vehicleProfile by repository.vehicleProfile.collectAsState()
    val tripHistory by repository.tripRecorder.tripHistory.collectAsState()
    val currentTrip by repository.tripRecorder.currentTrip.collectAsState()
    val scan by repository.dtcManager.scanResult.collectAsState()

    val fuelStore = repository.fuelStore
    val currentFill by fuelStore.currentFill.collectAsState()
    val tripFuelByTrip by fuelStore.tripFuel.collectAsState()
    LaunchedEffect(fuelStore) { fuelStore.ensureLoaded() }

    val look = connectionLook(connectionState, savedAdapter != null)
    val nowMs = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val tripCost = { trip: com.example.zoomies.data.model.TripSession -> FuelMath.tripCost(trip, tripFuelByTrip[trip.id]).costCad }
    val dashboard = HomeDashboardRules.build(
        live = look.isLive,
        instantLPer100Km = metrics.instantLPer100Km,
        isDfcoActive = metrics.isDfcoActive,
        fuelFlowKnown = metrics.fuelFlowKnown,
        coolantC = EngineHealthRules.freshValue(readings, ObdPid.COOLANT_TEMP, nowMs),
        currentTrip = currentTrip,
        history = tripHistory,
        tripCost = tripCost,
        autoTripRecording = vehicleProfile.autoTripRecording,
        currentFill = currentFill,
        scan = scan,
        nowMs = nowMs,
        zone = zone
    )

    val drives = remember(tripHistory, tripFuelByTrip) {
        HomeDashboardRules.recentTrips(tripHistory, RECENT_DRIVES).map {
            HomeDashboardRules.driveSection(it, tripCost, nowMs, zone) to HomeDashboardRules.shortDate(it, zone)
        }
    }
    var pickedId by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = drives.firstOrNull { it.first.tripId == pickedId }?.first ?: drives.firstOrNull()?.first
    val recording = dashboard.status.recording

    val onStartStop: () -> Unit = {
        if (currentTrip != null) repository.tripRecorder.finishTrip() else repository.tripRecorder.startTrip()
    }

    val hero: @Composable (Modifier) -> Unit = { heroModifier ->
        if (recording) LiveHero(repository, dashboard, heroModifier)
        else DriveHero(picked, onOpenTrip, heroModifier)
    }
    val actions: @Composable () -> Unit = {
        Row(
            Modifier.fillMaxWidth().riseIn(1).padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillButton(
                text = if (recording) "Stop" else "Start",
                icon = if (recording) Icons.Default.Stop else Icons.Default.PlayArrow,
                onClick = onStartStop,
                large = true
            )
            if (!recording && picked != null) {
                PillButton("Open drive", { onOpenTrip(picked.tripId) }, kind = PillKind.QUIET, large = true)
            }
        }
        Text(
            text = if (recording) dashboard.status.subtitle else "${dashboard.status.title}. ${dashboard.status.subtitle}.",
            fontSize = 14.sp,
            lineHeight = 19.sp,
            color = SwitchbackMuted,
            modifier = Modifier.riseIn(1).padding(horizontal = 20.dp)
        )
    }
    val panels: @Composable ColumnScope.() -> Unit = {
        if (savedAdapter == null) AdapterPanel(onOpenAdapter)
        GlassPanel(Modifier.fillMaxWidth().riseIn(3)) {
            SectionLabel("This week")
            StatCellRow(dashboard.week)
        }
        FuelPanel(dashboard.fuel, onLogFillUp, Modifier.riseIn(4))
        EnginePanel(dashboard.engine, onNavigate, Modifier.riseIn(5))
    }

    val compact = isLandscapeCompact()
    Column(modifier.fillMaxSize().statusBarsPadding().horizontalSafeArea()) {
        SwitchbackHeader(title = "Zoomies", onBack = null, compact = compact, titleSize = 26.sp) {
            GlassChip(look.label, dot = look.color, onClick = onOpenAdapter)
        }
        if (compact) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(
                    Modifier.weight(1.1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = LocalNavSpace.current),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    hero(Modifier.fillMaxWidth().height(170.dp))
                    actions()
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(end = 12.dp, bottom = LocalNavSpace.current),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RecentDrives(drives, picked?.tripId.takeIf { !recording }, { pickedId = it }, onOpenTrip, PaddingValues(0.dp))
                    panels()
                }
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = LocalNavSpace.current),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                hero(Modifier.fillMaxWidth().height(304.dp))
                actions()
                Spacer(Modifier.height(6.dp))
                RecentDrives(drives, picked?.tripId.takeIf { !recording }, { pickedId = it }, onOpenTrip, PaddingValues(horizontal = 14.dp))
                Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = panels)
            }
        }
    }
}

/** Above the number in portrait, beside it in landscape. */
private fun Modifier.heroTrail(compact: Boolean): Modifier =
    if (compact) fillMaxWidth(0.52f).fillMaxHeight(0.9f) else fillMaxWidth(0.86f).fillMaxHeight(0.54f).padding(end = 8.dp)

/** A finished drive: its number, its line of facts and its route, replayed while parked. Tap to replay. */
@Composable
private fun DriveHero(drive: LastTripSection?, onOpenTrip: (String) -> Unit, modifier: Modifier) {
    if (drive == null) {
        HeroText("Ready", "", "No drives yet", "Your first drive will be drawn here.", modifier)
        return
    }
    val art by rememberRouteArt(drive.tripId)
    val replay = rememberReplay(drive.tripId, art)
    Box(modifier) {
        art?.let {
            RouteTrail(
                it, replay = replay,
                modifier = Modifier.align(Alignment.TopEnd).heroTrail(isLandscapeCompact())
                    .clickable(interactionSource = null, indication = null, onClickLabel = "Replay this drive") { replay.again() }
            )
        }
        val slides = LocalMotion.current == MotionLevel.FULL
        AnimatedContent(
            drive,
            transitionSpec = { fadeIn(tween(if (slides) 260 else Motion.QUICK, if (slides) 80 else 0)) togetherWith fadeOut(tween(Motion.QUICK)) },
            contentKey = { it.tripId },
            modifier = Modifier.align(Alignment.BottomStart),
            label = "heroDrive"
        ) { shown ->
            HeroText(
                shown.lPer100, if (shown.lPer100 == "—") "" else "L/100 km", shown.title, shown.line,
                Modifier.clickable(interactionSource = null, indication = null, onClickLabel = "Open this drive") { onOpenTrip(shown.tripId) },
                speedKmh = { replay.speedKmh.takeIf { shown.tripId == drive.tripId } }
            )
        }
    }
}

/** The drive being recorded: its route so far, what the engine uses now, and how the trip is going. */
@Composable
private fun LiveHero(repository: TelemetryRepository, dashboard: HomeDashboard, modifier: Modifier) {
    val art by produceState<RouteArt?>(null) {
        while (true) {
            value = withContext(Dispatchers.Default) { RouteArt.of(repository.tripRecorder.currentPoints()) } ?: value
            delay(8_000)
        }
    }
    Box(modifier) {
        art?.let {
            RouteTrail(it, Modifier.align(Alignment.TopEnd).heroTrail(isLandscapeCompact()))
        }
        val cells = dashboard.live.orEmpty()
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                LampDot(SwitchbackRedBright)
                Text("Recording", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
            }
            cells.firstOrNull()?.let { HeroNumber(it.value, it.label) }
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) { cells.drop(1).forEach { StatCellView(it) } }
        }
    }
}

@Composable
private fun HeroText(number: String, unit: String, title: String, line: String, modifier: Modifier = Modifier, speedKmh: () -> Int? = { null }) {
    Column(modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.Bottom) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk.copy(alpha = 0.86f))
            ReplaySpeed(speedKmh)
        }
        HeroNumber(number, unit)
        Text(line, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
    }
}

/** How fast the car was going where the replay is now. On its own, so only this redraws as it changes. */
@Composable
private fun ReplaySpeed(speedKmh: () -> Int?) {
    val speed = speedKmh() ?: return
    Text(
        "$speed km/h", fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted,
        maxLines = 1, softWrap = false, modifier = Modifier.clearAndSetSemantics { }
    )
}

@Composable
private fun HeroNumber(number: String, unit: String) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            number, fontSize = if (number.length > 4) 64.sp else 92.sp, lineHeight = 88.sp, fontWeight = FontWeight.Bold,
            color = SwitchbackInk, maxLines = 1, modifier = Modifier.focusIn("hero")
        )
        Text(unit, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted, modifier = Modifier.padding(bottom = 15.dp))
    }
}

/** Every drive has its own picture. Tap one to bring it up; tap it again to open it. */
@Composable
private fun RecentDrives(
    drives: List<Pair<LastTripSection, String>>,
    pickedId: String?,
    onPick: (String) -> Unit,
    onOpen: (String) -> Unit,
    edges: PaddingValues
) {
    if (drives.isEmpty()) return
    LazyRow(Modifier.fillMaxWidth().riseIn(2), contentPadding = edges, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(drives, key = { _, it -> it.first.tripId }) { _, (drive, date) ->
            val art by rememberRouteArt(drive.tripId)
            val picked = drive.tripId == pickedId
            GlassPanel(
                Modifier.width(118.dp).height(142.dp),
                selected = picked,
                onClick = { if (picked || pickedId == null) onOpen(drive.tripId) else onPick(drive.tripId) },
                padding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
                spacing = 0.dp
            ) {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    art?.let { RouteTrail(it, Modifier.fillMaxSize(), stroke = 2.dp) }
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(drive.lPer100, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk)
                    Text("L/100", fontSize = 12.sp, color = SwitchbackMuted, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
                }
                Text(
                    "$date · ${drive.cells[1].value} km", fontSize = 12.sp, lineHeight = 15.sp, color = SwitchbackMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AdapterPanel(onOpenAdapter: () -> Unit) {
    GlassPanel(Modifier.fillMaxWidth().riseIn(2), padding = PaddingValues(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("No OBD adapter set up", fontSize = 15.sp, color = SwitchbackInk, modifier = Modifier.weight(1f))
            TextAction("Set up", onOpenAdapter)
        }
    }
}

@Composable
private fun FuelPanel(fuel: FuelSection?, onLogFillUp: () -> Unit, modifier: Modifier) {
    GlassPanel(modifier.fillMaxWidth(), padding = PaddingValues(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 12.dp), spacing = 1.dp) {
        PanelTop("Fuel in tank", "Log fill-up", onLogFillUp)
        if (fuel == null) {
            Text("No fill-up logged", fontSize = 16.sp, color = SwitchbackMuted)
        } else {
            Text(fuel.title, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
            Text(fuel.subtitle, fontSize = 14.sp, lineHeight = 19.sp, color = SwitchbackMuted)
            fuel.sinceFill?.let { Text(it, fontSize = 14.sp, lineHeight = 19.sp, color = SwitchbackMuted) }
        }
    }
}

@Composable
private fun EnginePanel(engine: EngineSection, onNavigate: (SwitchbackScreen) -> Unit, modifier: Modifier) {
    GlassPanel(modifier.fillMaxWidth(), padding = PaddingValues(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 12.dp), spacing = 1.dp) {
        PanelTop("Engine", "Scan codes") { onNavigate(SwitchbackScreen.DIAGNOSTICS) }
        Text(
            engine.codes, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
            color = if (engine.codesAlert) SwitchbackAlert else SwitchbackInk
        )
        engine.misfires?.let {
            Text(it, fontSize = 14.sp, lineHeight = 19.sp, color = if (engine.misfiresAlert) SwitchbackAlert else SwitchbackMuted)
        }
    }
}

@Composable
private fun PanelTop(label: String, action: String, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionLabel(label, Modifier.weight(1f))
        TextAction(action, onAction)
    }
}

@Composable
private fun StatCellRow(cells: List<StatCell>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        cells.forEach { StatCellView(it, Modifier.weight(1f)) }
    }
}
