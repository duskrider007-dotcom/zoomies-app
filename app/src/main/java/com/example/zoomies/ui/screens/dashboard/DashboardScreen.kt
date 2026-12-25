package com.example.zoomies.ui.screens.dashboard

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.example.zoomies.ui.alive.GlassChip
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.GlassTabs
import com.example.zoomies.ui.alive.LampDot
import com.example.zoomies.ui.alive.LocalMotion
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.Motion
import com.example.zoomies.ui.alive.TextAction
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.ClusterDial
import com.example.zoomies.ui.components.dialToneColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.diagnostics.CylinderMisfireSummary
import com.example.zoomies.data.hypermiling.HypermilingMetrics
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.theme.SwitchbackAccent
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.components.connectionLook
import com.example.zoomies.ui.components.SwitchbackHeader
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact
import kotlinx.coroutines.delay

enum class DashboardLayout(val label: String) {
    ENGINE("Engine"),
    SENSORS("Sensors"),
    GRAPH("Graph")
}

private const val LIVE_GRAPH_SAMPLES = 60
private const val LIVE_GRAPH_SAMPLE_MS = 500L
private val NO_VALUE = EngineHealthRules.NO_VALUE

/** Engine-health PIDs listed on the Sensors tab (no speed, RPM or fuel level: the cluster has those). */
private val ENGINE_HEALTH_PIDS = listOf(
    ObdPid.KNOCK_RETARD,
    ObdPid.TIMING_ADVANCE,
    ObdPid.SHORT_TERM_FUEL_TRIM_1,
    ObdPid.LONG_TERM_FUEL_TRIM_1,
    ObdPid.COMMANDED_LAMBDA,
    ObdPid.MEASURED_LAMBDA,
    ObdPid.MEASURED_LAMBDA_CURRENT,
    ObdPid.COOLANT_TEMP,
    ObdPid.INTAKE_AIR_TEMP,
    ObdPid.AMBIENT_AIR_TEMP,
    ObdPid.INTAKE_MAP,
    ObdPid.MAF_FLOW_RATE,
    ObdPid.RELATIVE_THROTTLE_POS,
    ObdPid.ENGINE_LOAD,
    ObdPid.ABSOLUTE_LOAD,
    ObdPid.BAROMETRIC_PRESSURE,
    ObdPid.CONTROL_MODULE_VOLTAGE,
    ObdPid.CATALYST_TEMP_B1S1,
    ObdPid.ENGINE_OIL_TEMP,
    ObdPid.FUEL_RAIL_PRESSURE_DIRECT,
    ObdPid.COMMANDED_FUEL_RAIL_PRESSURE
)

/**
 * Screen 1d: Live Dash (Engine, Sensors, Graph).
 *
 * The car's cluster already shows speed, RPM, gear and fuel level, so this screen covers
 * what it does not: how the engine is actually running (knock, timing, trims, lambda,
 * temperatures, charging, misfires). Fuel economy is now the centre cluster dial (with
 * cylinder fill left and coolant right), in a Mazda-cluster layout.
 */
@Composable
fun DashboardScreen(
    repository: TelemetryRepository,
    onBack: () -> Unit = {},
    showBack: Boolean = true,
    onOpenBluetoothModal: () -> Unit = {},
    requestedTab: DashboardLayout? = null,
    dialDemo: Boolean = false,
    modifier: Modifier = Modifier
) {
    var currentLayout by rememberSaveable { mutableStateOf(DashboardLayout.ENGINE) }
    val compact = isLandscapeCompact()

    // Debug-only deep link (adb: --es debug_dash_tab ENGINE|SENSORS|GRAPH).
    LaunchedEffect(requestedTab) {
        if (requestedTab != null) currentLayout = requestedTab
    }

    val readings by repository.sensorReadings.collectAsState()
    val metrics by repository.hypermilingMetrics.collectAsState()
    val misfires by repository.mode06Manager.misfireSummaries.collectAsState()
    val connectionState by repository.connectionManager.connectionState.collectAsState()
    val savedAdapter by repository.savedAdapter.collectAsState()

    val nowMs = System.currentTimeMillis()

    // Knock PID is negative when the ECU pulls timing; display as positive retard.
    val knockRetardDeg = EngineHealthRules.retardDegrees(
        EngineHealthRules.freshValue(readings, ObdPid.KNOCK_RETARD, nowMs)
    )
    var peakRetard by rememberSaveable { mutableStateOf(0f) }
    LaunchedEffect(knockRetardDeg) {
        val current = knockRetardDeg ?: return@LaunchedEffect
        if (current > peakRetard) peakRetard = current
    }

    // Graph histories are sampled here (TelemetryRepository's live graph flows are economy
    // oriented and its screen-facing values are not ours to change).
    val latestReadings by rememberUpdatedState(readings)
    val knockHistory = remember { mutableStateListOf<Float>() }
    val timingHistory = remember { mutableStateListOf<Float>() }
    val trimHistory = remember { mutableStateListOf<Float>() }
    val coolantHistory = remember { mutableStateListOf<Float>() }
    val lambdaHistory = remember { mutableStateListOf<Float>() }

    LaunchedEffect(Unit) {
        while (true) {
            delay(LIVE_GRAPH_SAMPLE_MS)
            val sampleTime = System.currentTimeMillis()
            fun sample(pid: ObdPid): Float? =
                EngineHealthRules.freshValue(latestReadings, pid, sampleTime)

            EngineHealthRules.retardDegrees(sample(ObdPid.KNOCK_RETARD))
                ?.let { knockHistory.pushSample(it) }
            sample(ObdPid.TIMING_ADVANCE)?.let { timingHistory.pushSample(it) }

            EngineHealthRules.totalTrim(
                sample(ObdPid.SHORT_TERM_FUEL_TRIM_1),
                sample(ObdPid.LONG_TERM_FUEL_TRIM_1)
            )?.let { trimHistory.pushSample(it) }

            sample(ObdPid.COOLANT_TEMP)?.let { coolantHistory.pushSample(it) }
            EngineHealthRules.measuredLambda(
                sample(ObdPid.MEASURED_LAMBDA),
                sample(ObdPid.MEASURED_LAMBDA_CURRENT)
            )?.let { lambdaHistory.pushSample(it) }
        }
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
            // Header Row: Back button, "Live" title, adapter state chip
            val look = connectionLook(connectionState, savedAdapter != null)
            SwitchbackHeader(
                title = "Live",
                onBack = if (showBack) onBack else null,
                compact = compact
            ) {
                GlassChip(
                    text = look.label,
                    dot = look.color,
                    onClick = onOpenBluetoothModal,
                    modifier = Modifier.semantics {
                        contentDescription = "Bluetooth Status"
                    }
                )
            }

            // Engine / Sensors / Graph tabs, equal widths
            GlassTabs(
                labels = DashboardLayout.entries.map { it.label },
                selected = currentLayout.ordinal,
                onSelect = { currentLayout = DashboardLayout.entries[it] },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                height = if (compact) 44.dp else 46.dp
            )

            Spacer(modifier = Modifier.height(if (compact) 6.dp else 10.dp))

            // Each tab owns its own scrolling so the landscape split panes scroll independently.
            val motionLevel = LocalMotion.current
            AnimatedContent(
                targetState = currentLayout,
                transitionSpec = { Motion.page(motionLevel, true) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                label = "dashLayoutTransition"
            ) { layout ->
                when (layout) {
                    DashboardLayout.ENGINE -> EngineView(
                        readings = readings,
                        metrics = metrics,
                        misfires = misfires,
                        nowMs = nowMs,
                        knockRetardDeg = knockRetardDeg,
                        peakRetard = peakRetard,
                        onResetPeak = { peakRetard = 0f },
                        compact = compact,
                        dialDemo = dialDemo
                    )

                    DashboardLayout.SENSORS -> SensorsView(
                        readings = readings,
                        nowMs = nowMs,
                        compact = compact
                    )

                    DashboardLayout.GRAPH -> GraphView(
                        readings = readings,
                        nowMs = nowMs,
                        knockHistory = knockHistory,
                        timingHistory = timingHistory,
                        trimHistory = trimHistory,
                        coolantHistory = coolantHistory,
                        lambdaHistory = lambdaHistory,
                        compact = compact
                    )
                }
            }
        }
    }
}

private fun MutableList<Float>.pushSample(value: Float) {
    add(value)
    while (size > LIVE_GRAPH_SAMPLES) removeAt(0)
}

// ------------------------------------------------------------------------------------------
// Engine tab
// ------------------------------------------------------------------------------------------

@Composable
private fun EngineView(
    readings: Map<ObdPid, SensorReading>,
    metrics: HypermilingMetrics,
    misfires: List<CylinderMisfireSummary>,
    nowMs: Long,
    knockRetardDeg: Float?,
    peakRetard: Float,
    onResetPeak: () -> Unit,
    compact: Boolean = false,
    dialDemo: Boolean = false
) {
    fun fresh(pid: ObdPid): Float? = EngineHealthRules.freshValue(readings, pid, nowMs)

    val knockState = knockRetardDeg?.let {
        EngineHealthRules.knockState(it, metrics.knock.flagged, metrics.knock.excused)
    } ?: EngineHealthRules.KnockState.NONE

    val timing = fresh(ObdPid.TIMING_ADVANCE)
    val coolant = fresh(ObdPid.COOLANT_TEMP)
    val intakeAir = fresh(ObdPid.INTAKE_AIR_TEMP)
    val ambient = fresh(ObdPid.AMBIENT_AIR_TEMP)
    val heatSoak = EngineHealthRules.isHeatSoak(intakeAir, ambient)
    val intakeRise = EngineHealthRules.intakeRiseOverAmbient(intakeAir, ambient)
    val volts = fresh(ObdPid.CONTROL_MODULE_VOLTAGE)
    val engineRunning = EngineHealthRules.engineRunning(fresh(ObdPid.ENGINE_RPM))
    val voltageState = volts?.let { EngineHealthRules.voltageState(it, engineRunning) }
    val catalyst = fresh(ObdPid.CATALYST_TEMP_B1S1)
    val oil = fresh(ObdPid.ENGINE_OIL_TEMP)
    val mapKpa = fresh(ObdPid.INTAKE_MAP)

    val shortTerm = fresh(ObdPid.SHORT_TERM_FUEL_TRIM_1)
    val longTerm = fresh(ObdPid.LONG_TERM_FUEL_TRIM_1)
    val totalTrim = EngineHealthRules.totalTrim(shortTerm, longTerm)

    val commandedLambda = fresh(ObdPid.COMMANDED_LAMBDA)
    val measuredLambda = EngineHealthRules.measuredLambda(
        fresh(ObdPid.MEASURED_LAMBDA),
        fresh(ObdPid.MEASURED_LAMBDA_CURRENT)
    )
    val lambdaDifference = EngineHealthRules.lambdaDifference(commandedLambda, measuredLambda)

    val railActual = fresh(ObdPid.FUEL_RAIL_PRESSURE_DIRECT)
    val railCommanded = fresh(ObdPid.COMMANDED_FUEL_RAIL_PRESSURE)
    val railDeviation = EngineHealthRules.railDeviationPercent(railActual, railCommanded)

    val engineTiles = mutableListOf(
        EngineTileSpec(
            label = "Lugging state",
            value = when {
                metrics.isLugging -> "Lugging"
                metrics.isAboutToLug -> "About to lug"
                else -> "Not lugging"
            },
            valueColor = when {
                metrics.isLugging -> SwitchbackAlert
                metrics.isAboutToLug -> SwitchbackAccent
                else -> SwitchbackMuted
            },
            dotColor = when {
                metrics.isLugging -> SwitchbackAlert
                metrics.isAboutToLug -> SwitchbackAccent
                else -> null
            },
            status = when {
                metrics.isLugging -> metrics.suggestedGearAdvice.ifBlank {
                    "Engine is under load at low RPM. Select a lower gear."
                }
                metrics.isAboutToLug -> metrics.suggestedGearAdvice.ifBlank {
                    "Ease off the throttle or downshift."
                }
                else -> null
            },
            statusColor = when {
                metrics.isLugging -> SwitchbackAlert
                metrics.isAboutToLug -> SwitchbackAccent
                else -> SwitchbackMuted
            }
        ),
        EngineTileSpec(
            label = "Ignition timing",
            value = timing?.let { "%.1f".format(it) } ?: NO_VALUE,
            unit = if (timing != null) "° BTDC" else "",
            valueColor = if (timing == null) SwitchbackMuted else SwitchbackInk,
            status = if (timing == null) "no fresh timing" else null
        )
    )

    val environmentTiles = buildList {
        add(
            EngineTileSpec(
                label = "Intake air",
                value = intakeAir?.let { "%.0f".format(it) } ?: NO_VALUE,
                unit = if (intakeAir != null) "°C" else "",
                valueColor = if (intakeAir == null) SwitchbackMuted else SwitchbackInk,
                status = when {
                    intakeAir == null -> "no intake temp"
                    heatSoak -> "heat soak — knock risk"
                    else -> "intake temp"
                },
                statusColor = if (heatSoak) SwitchbackAccent else SwitchbackMuted,
                dotColor = if (heatSoak) SwitchbackAccent else null,
                secondary = if (intakeRise != null && ambient != null) {
                    "ambient %.0f °C · %+.0f °C rise".format(ambient, intakeRise)
                } else {
                    null
                }
            )
        )
        add(
            EngineTileSpec(
                label = "Charging",
                value = volts?.let { "%.1f".format(it) } ?: NO_VALUE,
                unit = if (volts != null) "V" else "",
                valueColor = when (voltageState) {
                    EngineHealthRules.VoltageState.NOT_CHARGING,
                    EngineHealthRules.VoltageState.LOW -> SwitchbackAccent
                    EngineHealthRules.VoltageState.NORMAL -> SwitchbackOk
                    EngineHealthRules.VoltageState.HIGH -> SwitchbackAlert
                    null -> SwitchbackMuted
                },
                status = when {
                    voltageState == null -> "no voltage data"
                    !engineRunning -> "${voltageState.label} · engine off"
                    else -> voltageState.label
                },
                statusColor = if (voltageState == EngineHealthRules.VoltageState.NOT_CHARGING) {
                    SwitchbackAccent
                } else {
                    SwitchbackMuted
                },
                dotColor = when (voltageState) {
                    EngineHealthRules.VoltageState.NOT_CHARGING,
                    EngineHealthRules.VoltageState.LOW -> SwitchbackAccent
                    EngineHealthRules.VoltageState.HIGH -> SwitchbackAlert
                    else -> null
                }
            )
        )
        if (catalyst != null) {
            add(
                EngineTileSpec(
                    label = "Catalyst",
                    value = "%.0f".format(catalyst),
                    unit = "°C"
                )
            )
        }
        if (oil != null) {
            add(
                EngineTileSpec(
                    label = "Oil temp",
                    value = "%.0f".format(oil),
                    unit = "°C"
                )
            )
        }
    }
    engineTiles.addAll(environmentTiles)

    val fillReading = if (dialDemo) ClusterDialRules.fill(0.62f, 95f) else ClusterDialRules.fill(metrics.fill, mapKpa)
    val economyReading = if (dialDemo) ClusterDialRules.economy(false, true, 5.4f)
        else ClusterDialRules.economy(metrics.isDfcoActive, metrics.fuelFlowKnown, metrics.instantLPer100Km)
    val coolantReading = if (dialDemo) ClusterDialRules.coolant(91f) else ClusterDialRules.coolant(coolant)

    if (compact) {
        // Landscape: dials and misfires on the left, the merged grid and detail panels on the right.
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(0.42f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = LocalNavSpace.current),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ClusterCard(fillReading, economyReading, coolantReading, demo = dialDemo, modifier = Modifier.riseIn(0))

                MisfireCard(misfires, modifier = Modifier.riseIn(3))
            }

            Column(
                modifier = Modifier
                    .weight(0.58f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = LocalNavSpace.current),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                EngineTileGrid(engineTiles, columns = 2, modifier = Modifier.riseIn(1))
                FuelTrimCard(shortTerm = shortTerm, longTerm = longTerm, total = totalTrim, modifier = Modifier.riseIn(2))
                LambdaCard(
                    commanded = commandedLambda,
                    measured = measuredLambda,
                    difference = lambdaDifference,
                    modifier = Modifier.riseIn(3)
                )
                if (railActual != null || railCommanded != null) {
                    RailPressureCard(
                        actual = railActual,
                        commanded = railCommanded,
                        deviationPercent = railDeviation,
                        modifier = Modifier.riseIn(4)
                    )
                }

                KnockCard(
                    retardDeg = knockRetardDeg,
                    state = knockState,
                    peakRetard = peakRetard,
                    onResetPeak = onResetPeak,
                    modifier = Modifier.riseIn(5)
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp)
                .padding(bottom = LocalNavSpace.current),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ClusterCard(fillReading, economyReading, coolantReading, demo = dialDemo, modifier = Modifier.riseIn(0))

            EngineTileGrid(engineTiles, modifier = Modifier.riseIn(1))
            FuelTrimCard(shortTerm = shortTerm, longTerm = longTerm, total = totalTrim, modifier = Modifier.riseIn(2))
            LambdaCard(
                commanded = commandedLambda,
                measured = measuredLambda,
                difference = lambdaDifference,
                modifier = Modifier.riseIn(3)
            )
            if (railActual != null || railCommanded != null) {
                RailPressureCard(
                    actual = railActual,
                    commanded = railCommanded,
                    deviationPercent = railDeviation,
                    modifier = Modifier.riseIn(4)
                )
            }

            MisfireCard(misfires, modifier = Modifier.riseIn(5))

            KnockCard(
                retardDeg = knockRetardDeg,
                state = knockState,
                peakRetard = peakRetard,
                onResetPeak = onResetPeak,
                modifier = Modifier.riseIn(6)
            )
        }
    }
}


@Composable
private fun ClusterCard(fill: DialReading, economy: DialReading, coolant: DialReading, demo: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth()
    ) {
        if (demo) {
            Text(
                text = "Sample values (debug)",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackAccent,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            listOf(
                Triple("Fill", fill, ClusterDialRules.FILL_SCALE),
                Triple("Economy", economy, ClusterDialRules.ECONOMY_SCALE),
                Triple("Coolant", coolant, ClusterDialRules.COOLANT_SCALE)
            ).forEachIndexed { index, (label, reading, scale) ->
                Column(
                    modifier = Modifier.weight(when (index) { 1 -> 1.3f else -> 1f }),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    ClusterDial(
                        label = label,
                        reading = reading,
                        scale = scale,
                        modifier = Modifier.fillMaxWidth(),
                        zones = if (label == "Coolant") ClusterDialRules.COOLANT_ZONES else emptyList()
                    )
                    Text(
                        text = reading.caption ?: "",
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (reading.tone == DialTone.CAUTION || reading.tone == DialTone.ALERT) {
                            dialToneColor(reading.tone)
                        } else {
                            SwitchbackMuted
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun KnockCard(
    retardDeg: Float?,
    state: EngineHealthRules.KnockState,
    peakRetard: Float,
    onResetPeak: () -> Unit,
    modifier: Modifier = Modifier
) {
    val valueColor = when {
        retardDeg == null -> SwitchbackMuted
        retardDeg > 0f -> SwitchbackAccent
        else -> SwitchbackInk
    }

    DetailPanel(
        title = "Knock retard",
        modifier = modifier,
        trailing = {
            Text(
                text = "peak %.1f°".format(peakRetard),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = SwitchbackMuted
            )
            TextAction("Reset", onResetPeak)
        }
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            if (retardDeg != null && retardDeg > 0f) {
                LampDot(SwitchbackAccent, modifier = Modifier.padding(end = 8.dp, bottom = 8.dp))
            }
            Text(
                text = retardDeg?.let { "%.1f".format(it) } ?: NO_VALUE,
                fontSize = 28.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
                color = valueColor
            )
            if (retardDeg != null) {
                Text(
                    text = " ° retard",
                    fontSize = 13.sp,
                    color = SwitchbackMuted,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }

        Text(
            text = if (retardDeg == null) "Knock PID not reported" else state.label,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Medium,
            color = SwitchbackMuted
        )
    }
}

@Composable
private fun FuelTrimCard(
    shortTerm: Float?,
    longTerm: Float?,
    total: Float?,
    modifier: Modifier = Modifier
) {
    val severity = total?.let { EngineHealthRules.trimSeverity(it) }
    val totalColor = when (severity) {
        EngineHealthRules.TrimSeverity.OK -> SwitchbackOk
        EngineHealthRules.TrimSeverity.CAUTION -> SwitchbackAccent
        EngineHealthRules.TrimSeverity.ALERT -> SwitchbackAlert
        null -> SwitchbackMuted
    }

    DetailPanel(
        title = "Fuel trims",
        modifier = modifier,
        trailing = {
            // Status chip: the severity words were already in the old code (trimDirection).
            GlassChip(
                text = total?.let { "${EngineHealthRules.trimDirection(it)} · ${"%+.1f%%".format(it)}" } ?: NO_VALUE,
                dot = if (total != null) totalColor else null
            )
        }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatValue(
                label = "STFT",
                value = shortTerm?.let { "%+.1f%%".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = if (shortTerm == null) SwitchbackMuted else SwitchbackInk
            )
            StatValue(
                label = "LTFT",
                value = longTerm?.let { "%+.1f%%".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = if (longTerm == null) SwitchbackMuted else SwitchbackInk
            )
            StatValue(
                label = "Total",
                value = total?.let { "%+.1f%%".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = totalColor
            )
        }

        Text(
            text = "Positive = adding fuel (running lean). Sustained high positive trims point to " +
                "P0171 (System Too Lean, Bank 1).",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = SwitchbackMuted
        )
    }
}

@Composable
private fun LambdaCard(
    commanded: Float?,
    measured: Float?,
    difference: Float?,
    modifier: Modifier = Modifier
) {
    DetailPanel(title = "Lambda (wideband O2)", modifier = modifier) {

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatValue(
                label = "Commanded",
                value = commanded?.let { "%.3f".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = if (commanded == null) SwitchbackMuted else SwitchbackInk
            )
            StatValue(
                label = "Measured",
                value = measured?.let { "%.3f".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = if (measured == null) SwitchbackMuted else SwitchbackInk
            )
            StatValue(
                label = "Difference",
                value = difference?.let { "%+.3f".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = if (difference == null) SwitchbackMuted else SwitchbackInk
            )
        }

        Text(
            text = "Measured above commanded = lean; below = rich.",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = SwitchbackMuted
        )
    }
}

@Composable
private fun RailPressureCard(
    actual: Float?,
    commanded: Float?,
    deviationPercent: Float?,
    modifier: Modifier = Modifier
) {
    DetailPanel(title = "DI fuel rail pressure", modifier = modifier) {

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatValue(
                label = "Actual",
                value = actual?.let { "%.1f bar".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = if (actual == null) SwitchbackMuted else SwitchbackInk
            )
            StatValue(
                label = "Commanded",
                value = commanded?.let { "%.1f bar".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = if (commanded == null) SwitchbackMuted else SwitchbackInk
            )
            StatValue(
                label = "Deviation",
                value = deviationPercent?.let { "%+.0f%%".format(it) } ?: NO_VALUE,
                modifier = Modifier.weight(1f),
                valueColor = if (deviationPercent == null) SwitchbackMuted else SwitchbackInk
            )
        }

        Text(
            text = "Commanded follows load; a large gap can mean a weak high-pressure pump or a sensor offset.",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = SwitchbackMuted
        )
    }
}

@Composable
private fun MisfireCard(misfires: List<CylinderMisfireSummary>, modifier: Modifier = Modifier) {
    DetailPanel(title = "Misfires (this drive cycle)", modifier = modifier) {
        if (misfires.isEmpty()) {
            Text(
                text = "No misfire read yet — counters are read during trips.",
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                color = SwitchbackMuted
            )
            return@DetailPanel
        }

        val byCylinder = misfires.associateBy { it.cylinder }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (cylinder in 1..4) {
                val summary = byCylinder[cylinder]
                val current = summary?.currentCycleCount
                val history = summary?.historyCount
                val currentColor = when {
                    current == null -> SwitchbackMuted
                    current == 0 -> SwitchbackOk
                    else -> SwitchbackAlert
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Cyl $cylinder",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SwitchbackMuted
                    )
                    Text(
                        text = current?.toString() ?: NO_VALUE,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = currentColor
                    )
                    Text(
                        text = history?.let { "10-cyc $it" } ?: "10-cyc —",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = SwitchbackMuted
                    )
                }
            }
        }

        val totalCurrent = misfires.sumOf { it.currentCycleCount ?: 0 }
        Text(
            text = if (totalCurrent == 0) {
                "No misfires counted this cycle."
            } else {
                "$totalCurrent misfires counted this cycle."
            },
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            color = if (totalCurrent == 0) SwitchbackOk else SwitchbackAlert
        )
    }
}

// ------------------------------------------------------------------------------------------
// Sensors tab
// ------------------------------------------------------------------------------------------

private data class SensorEntry(val label: String, val value: String, val unit: String)

private fun sensorEntry(
    readings: Map<ObdPid, SensorReading>,
    pid: ObdPid,
    nowMs: Long
): SensorEntry {
    val reading = EngineHealthRules.freshReading(readings, pid, nowMs)
    val value = when {
        reading == null -> NO_VALUE
        pid == ObdPid.KNOCK_RETARD ->
            "%.1f".format(EngineHealthRules.retardDegrees(reading.rawValue) ?: 0f)

        pid == ObdPid.SHORT_TERM_FUEL_TRIM_1 || pid == ObdPid.LONG_TERM_FUEL_TRIM_1 ->
            "%+.1f".format(reading.rawValue)

        pid == ObdPid.COMMANDED_LAMBDA ||
            pid == ObdPid.MEASURED_LAMBDA ||
            pid == ObdPid.MEASURED_LAMBDA_CURRENT -> "%.3f".format(reading.rawValue)

        else -> reading.formatDisplayValue(UnitSystem.METRIC)
    }
    val unit = when (pid) {
        ObdPid.KNOCK_RETARD -> "° retard"
        ObdPid.COMMANDED_LAMBDA,
        ObdPid.MEASURED_LAMBDA,
        ObdPid.MEASURED_LAMBDA_CURRENT -> "λ"

        else -> pid.unitMetric
    }
    return SensorEntry(label = pid.pidName, value = value, unit = unit)
}

@Composable
private fun SensorsView(
    readings: Map<ObdPid, SensorReading>,
    nowMs: Long,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val entries = ENGINE_HEALTH_PIDS.map { sensorEntry(readings, it, nowMs) }
    val columns = if (compact) 3 else 2

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
            .padding(bottom = LocalNavSpace.current),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        GlassPanel(modifier = Modifier.fillMaxWidth().riseIn(0)) {
            Text(
                text = "Engine health PIDs. — means unsupported or no fresh data.",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                color = SwitchbackMuted
            )
            entries.chunked(columns).forEach { rowEntries ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    rowEntries.forEach { entry ->
                        CompactReadingTile(
                            entry = entry,
                            modifier = Modifier.weight(columns.toFloat() / rowEntries.size)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactReadingTile(
    entry: SensorEntry,
    modifier: Modifier = Modifier
) {
    val hasValue = entry.value != NO_VALUE
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = entry.value,
                fontSize = 20.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                color = if (hasValue) SwitchbackInk else SwitchbackMuted,
                maxLines = 1
            )
            if (hasValue && entry.unit.isNotEmpty()) {
                Text(
                    text = " ${entry.unit}",
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = SwitchbackMuted,
                    modifier = Modifier.padding(bottom = 2.dp),
                    maxLines = 1
                )
            }
        }
        Text(
            text = entry.label,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            color = SwitchbackMuted,
            maxLines = 2
        )
    }
}

// ------------------------------------------------------------------------------------------
// Graph tab
// ------------------------------------------------------------------------------------------

@Composable
private fun GraphView(
    readings: Map<ObdPid, SensorReading>,
    nowMs: Long,
    knockHistory: List<Float>,
    timingHistory: List<Float>,
    trimHistory: List<Float>,
    coolantHistory: List<Float>,
    lambdaHistory: List<Float>,
    compact: Boolean = false
) {
    fun fresh(pid: ObdPid): Float? = EngineHealthRules.freshValue(readings, pid, nowMs)

    val knock = EngineHealthRules.retardDegrees(fresh(ObdPid.KNOCK_RETARD))
    val timing = fresh(ObdPid.TIMING_ADVANCE)
    val totalTrim = EngineHealthRules.totalTrim(
        fresh(ObdPid.SHORT_TERM_FUEL_TRIM_1),
        fresh(ObdPid.LONG_TERM_FUEL_TRIM_1)
    )
    val coolant = fresh(ObdPid.COOLANT_TEMP)
    val measuredLambda = EngineHealthRules.measuredLambda(
        fresh(ObdPid.MEASURED_LAMBDA),
        fresh(ObdPid.MEASURED_LAMBDA_CURRENT)
    )

    val cards: List<@Composable (Modifier) -> Unit> = listOf(
        { modifier ->
            GraphCard(
                title = "Knock retard",
                currentValue = knock?.let { "%.1f".format(it) } ?: NO_VALUE,
                unit = "° retard",
                history = knockHistory,
                lineColor = SwitchbackAlert,
                minValue = 0f,
                maxValue = 8f,
                modifier = modifier,
                chartHeight = if (compact) 62.dp else 90.dp
            )
        },
        { modifier ->
            GraphCard(
                title = "Ignition timing",
                currentValue = timing?.let { "%.1f".format(it) } ?: NO_VALUE,
                unit = "° BTDC",
                history = timingHistory,
                lineColor = SwitchbackRedBright,
                minValue = -10f,
                maxValue = 45f,
                modifier = modifier,
                chartHeight = if (compact) 62.dp else 90.dp
            )
        },
        { modifier ->
            GraphCard(
                title = "Total fuel trim",
                currentValue = totalTrim?.let { "%+.1f".format(it) } ?: NO_VALUE,
                unit = "%",
                history = trimHistory,
                lineColor = SwitchbackAccent,
                minValue = -25f,
                maxValue = 25f,
                modifier = modifier,
                chartHeight = if (compact) 62.dp else 90.dp
            )
        },
        { modifier ->
            GraphCard(
                title = "Coolant temperature",
                currentValue = coolant?.let { "%.0f".format(it) } ?: NO_VALUE,
                unit = "°C",
                history = coolantHistory,
                lineColor = SwitchbackAlert,
                minValue = 40f,
                maxValue = 120f,
                modifier = modifier,
                chartHeight = if (compact) 62.dp else 90.dp
            )
        },
        { modifier ->
            GraphCard(
                title = "Lambda (measured)",
                currentValue = measuredLambda?.let { "%.3f".format(it) } ?: NO_VALUE,
                unit = "λ",
                history = lambdaHistory,
                lineColor = SwitchbackOk,
                minValue = 0.8f,
                maxValue = 1.2f,
                modifier = modifier,
                chartHeight = if (compact) 62.dp else 90.dp
            )
        }
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
            .padding(bottom = LocalNavSpace.current),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (compact) {
            // Two charts per row so five graphs fit in a short landscape window.
            cards.chunked(2).forEach { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { card ->
                        card(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                    if (row.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        } else {
            cards.forEach { card -> card(Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun GraphCard(
    title: String,
    currentValue: String,
    unit: String,
    history: List<Float>,
    lineColor: Color,
    minValue: Float,
    maxValue: Float,
    modifier: Modifier = Modifier,
    chartHeight: androidx.compose.ui.unit.Dp = 90.dp
) {
    GlassPanel(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackInk,
                modifier = Modifier.weight(1f)
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = currentValue,
                    fontSize = 22.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (currentValue == NO_VALUE) SwitchbackMuted else SwitchbackInk
                )
                if (currentValue != NO_VALUE && unit.isNotEmpty()) {
                    Text(
                        text = " $unit",
                        fontSize = 13.sp,
                        color = SwitchbackMuted,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
            }
        }

        EngineTraceChart(
            points = history,
            lineColor = lineColor,
            minValue = minValue,
            maxValue = maxValue,
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
        )
    }
}

/**
 * Normalised trace chart with an explicit value range, so signed traces (fuel trim,
 * timing) and narrow-band traces (lambda) keep their shape. The shared LiveLineChart
 * scales 0..max and would crush those.
 */
@Composable
private fun EngineTraceChart(
    points: List<Float>,
    lineColor: Color,
    minValue: Float,
    maxValue: Float,
    modifier: Modifier = Modifier
) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        // One faint midline only; the trace carries the chart.
        drawLine(
            color = Color.White.copy(alpha = 0.07f),
            start = Offset(0f, h * 0.5f),
            end = Offset(w, h * 0.5f),
            strokeWidth = 1f
        )

        if (points.size < 2) {
            val label = measurer.measure(
                androidx.compose.ui.text.AnnotatedString("No data yet"),
                style = androidx.compose.ui.text.TextStyle(
                    color = SwitchbackMuted,
                    fontSize = 13.sp
                )
            )
            drawText(
                textLayoutResult = label,
                topLeft = Offset((w - label.size.width) / 2f, (h - label.size.height) / 2f)
            )
            return@Canvas
        }

        val range = (maxValue - minValue).coerceAtLeast(0.001f)
        val path = Path()
        val step = w / (points.size - 1)
        var lastPoint = Offset.Zero
        points.forEachIndexed { index, value ->
            val normalized = ((value - minValue) / range).coerceIn(0f, 1f)
            val x = index * step
            val y = (1f - normalized) * h
            lastPoint = Offset(x, y)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        // Soft vertical gradient under the line.
        val fill = Path().apply {
            addPath(path)
            lineTo(lastPoint.x, h)
            lineTo(0f, h)
            close()
        }
        drawPath(
            path = fill,
            brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0f)),
                startY = 0f,
                endY = h
            )
        )
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
        // Brighter last point.
        drawCircle(color = lineColor.copy(alpha = 0.35f), radius = 7.dp.toPx(), center = lastPoint)
        drawCircle(color = Color.White, radius = 3.dp.toPx(), center = lastPoint)
    }
}

// ------------------------------------------------------------------------------------------
// Shared pieces
// ------------------------------------------------------------------------------------------

private data class EngineTileSpec(
    val label: String,
    val value: String,
    val unit: String = "",
    val valueColor: Color = SwitchbackInk,
    val status: String? = null,
    val statusColor: Color = SwitchbackMuted,
    val secondary: String? = null,
    val dotColor: Color? = null
)

@Composable
private fun EngineTileGrid(tiles: List<EngineTileSpec>, columns: Int = 2, modifier: Modifier = Modifier) {
    GlassPanel(modifier = modifier.fillMaxWidth()) {
        tiles.chunked(columns).forEach { rowTiles ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                rowTiles.forEach { tile ->
                    EngineTile(
                        spec = tile,
                        modifier = Modifier.weight(columns.toFloat() / rowTiles.size)
                    )
                }
            }
        }
    }
}

@Composable
private fun EngineTile(
    spec: EngineTileSpec,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            spec.dotColor?.let { dot ->
                LampDot(dot, modifier = Modifier.padding(end = 7.dp, bottom = 7.dp))
            }
            Text(
                text = spec.value,
                fontSize = if (spec.value.length > 8) 20.sp else 23.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.Bold,
                color = spec.valueColor,
                maxLines = 1
            )
            if (spec.unit.isNotEmpty()) {
                Text(
                    text = " ${spec.unit}",
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = SwitchbackMuted,
                    modifier = Modifier.padding(bottom = 3.dp),
                    maxLines = 1
                )
            }
        }
        Text(
            text = spec.label,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            color = SwitchbackMuted,
            maxLines = 2
        )
        spec.status?.let { status ->
            Text(
                text = status,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                color = spec.statusColor
            )
        }
        spec.secondary?.let { secondary ->
            Text(
                text = secondary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                color = SwitchbackMuted
            )
        }
    }
}

/**
 * One engine detail panel, always open: 17 sp headline and a trailing slot
 * (status chip, peak/reset).
 */
@Composable
private fun DetailPanel(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    GlassPanel(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackInk,
                modifier = Modifier.weight(1f)
            )
            trailing()
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun StatValue(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = SwitchbackInk
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            text = value,
            fontSize = 21.sp,
            lineHeight = 25.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
            maxLines = 1
        )
        Text(
            text = label,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            color = SwitchbackMuted,
            maxLines = 1
        )
    }
}
