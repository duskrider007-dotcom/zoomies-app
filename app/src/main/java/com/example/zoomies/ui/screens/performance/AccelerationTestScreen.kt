package com.example.zoomies.ui.screens.performance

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.data.performance.AccelState
import com.example.zoomies.data.performance.PerformanceRun
import com.example.zoomies.theme.SwitchbackAccent
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.theme.SwitchbackPine
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.LampDot
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.PillButton
import com.example.zoomies.ui.alive.PillKind
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.SectionLabel
import com.example.zoomies.ui.components.SwitchbackHeader
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact

/** 0-100 timer: the road, the speed and the clock. Records and splits wait underneath. */
@Composable
fun AccelerationTestScreen(
    repository: TelemetryRepository,
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val accelManager = repository.accelerationManager
    val runState by accelManager.runState.collectAsState()
    val connectionState by repository.connectionManager.connectionState.collectAsState()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val compact = isLandscapeCompact()
    val busy = runState.state == AccelState.ARMED || runState.state == AccelState.RUNNING

    val clock: @Composable () -> Unit = { RunClock(runState, isConnected, compact) }
    val actions: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(if (busy) "Cancel run" else "Arm", { if (busy) accelManager.disarm() else accelManager.arm() }, Modifier.weight(1.7f), large = true)
            PillButton("Reset", { accelManager.reset() }, Modifier.weight(1f), PillKind.QUIET, Icons.Default.Refresh, large = true)
        }
    }

    Column(modifier.fillMaxSize().statusBarsPadding().horizontalSafeArea()) {
        SwitchbackHeader(title = "0–100", onBack = onBack, compact = compact)
        if (compact) {
            Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(
                    Modifier.weight(0.46f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = LocalNavSpace.current),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) { clock(); actions() }
                Column(
                    Modifier.weight(0.54f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(bottom = LocalNavSpace.current),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) { BestRecords(runState); Splits(runState) }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = LocalNavSpace.current),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(Modifier.fillMaxWidth().height(336.dp).riseIn(0), contentAlignment = Alignment.Center) { clock() }
                Box(Modifier.riseIn(1)) { actions() }
                BestRecords(runState, Modifier.riseIn(2))
                Splits(runState, Modifier.riseIn(3))
            }
        }
    }
}

@Composable
private fun RunClock(run: PerformanceRun, isConnected: Boolean, compact: Boolean) {
    val (lamp, says) = when (run.state) {
        AccelState.STANDBY -> SwitchbackMuted to "Stop the car to arm"
        AccelState.ARMED -> SwitchbackAccent to "Armed. Floor it to launch!"
        AccelState.RUNNING -> SwitchbackOk to "Launch detected. Accelerating!"
        AccelState.COMPLETED -> SwitchbackOk to "Run completed"
    }
    val timerMs = when (run.state) {
        AccelState.RUNNING -> run.runDurationMillis
        AccelState.COMPLETED -> run.split0to100 ?: run.split0to60 ?: run.runDurationMillis
        else -> 0L
    }
    val speed = if (isConnected) run.currentSpeedKmh.toInt().toString() else "—"
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            LampDot(lamp)
            Text(says, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk, maxLines = 1)
        }
        val big = if (compact) 88.sp else 148.sp
        // A dash at full size reads as a white bar, so it is set smaller in the same space.
        val size = if (isConnected) big else big * 0.6f
        Text(speed, fontSize = size, lineHeight = big, fontWeight = FontWeight.Bold, color = SwitchbackInk, maxLines = 1)
        Text("km/h", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted)
        Text(
            "%d:%02d.%02d".format(timerMs / 60_000, timerMs / 1000 % 60, timerMs % 1000 / 10),
            fontSize = if (compact) 28.sp else 38.sp, fontWeight = FontWeight.Bold,
            color = if (timerMs > 0) SwitchbackInk else SwitchbackMuted, modifier = Modifier.padding(top = if (compact) 4.dp else 14.dp)
        )
    }
}

@Composable
private fun BestRecords(run: PerformanceRun, modifier: Modifier = Modifier) {
    GlassPanel(modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Record("Best 0–60", run.best0to60Millis, Modifier.weight(1f))
            Record("Best 0–100", run.best0to100Millis, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Record(label: String, millis: Long?, modifier: Modifier) {
    Column(modifier) {
        SectionLabel(label)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(millis?.let { "%.2f".format(it / 1000f) } ?: "—", fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk)
            if (millis != null) Text("s", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted, modifier = Modifier.padding(bottom = 5.dp))
        }
    }
}

/** Each split has a bar as long as its share of the run, so the slow stretch is easy to see. */
@Composable
private fun Splits(run: PerformanceRun, modifier: Modifier = Modifier) {
    val splits = listOf(
        Triple("0–20 km/h", "Standing start", run.split0to20),
        Triple("0–40 km/h", "First gear pull", run.split0to40),
        Triple("0–60 km/h", "City acceleration", run.split0to60),
        Triple("0–80 km/h", "Merge speed", run.split0to80),
        Triple("0–100 km/h", "Highway benchmark", run.split0to100)
    )
    val longest = splits.mapNotNull { it.third }.maxOrNull() ?: 0L
    GlassPanel(modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), spacing = 0.dp) {
        SectionLabel("Splits")
        splits.forEach { (name, about, ms) ->
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk)
                    Text(about, fontSize = 13.sp, lineHeight = 17.sp, color = SwitchbackMuted)
                }
                Text(
                    ms?.let { "%.2f s".format(it / 1000f) } ?: "—", fontSize = 21.sp, fontWeight = FontWeight.Bold,
                    color = if (ms != null) SwitchbackInk else SwitchbackMuted
                )
            }
            Spacer(
                Modifier.fillMaxWidth().padding(top = 6.dp).height(4.dp).drawBehind {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(Color.White.copy(alpha = 0.08f), cornerRadius = r)
                    if (ms != null && longest > 0) drawRoundRect(
                        Brush.horizontalGradient(listOf(SwitchbackPine, SwitchbackRedBright)),
                        size = size.copy(width = size.width * ms / longest), cornerRadius = r
                    )
                }
            )
        }
    }
}
