package com.example.zoomies.ui.screens.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackPine
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.alive.GlassPanel
import com.example.zoomies.ui.alive.LocalNavSpace
import com.example.zoomies.ui.alive.riseIn
import com.example.zoomies.ui.components.SwitchbackHeader
import com.example.zoomies.ui.components.SwitchbackScreen
import com.example.zoomies.ui.components.connectionLook
import com.example.zoomies.ui.components.horizontalSafeArea
import com.example.zoomies.ui.components.isLandscapeCompact
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** More: four doors, each with its own small instrument and what it would tell you right now. */
@Composable
fun MoreScreen(
    repository: TelemetryRepository,
    onNavigate: (SwitchbackScreen) -> Unit,
    onOpenAdapter: () -> Unit,
    modifier: Modifier = Modifier
) {
    val compact = isLandscapeCompact()
    val enabled by repository.pollingScheduler.enabledPids.collectAsState()
    val run by repository.accelerationManager.runState.collectAsState()
    val connection by repository.connectionManager.connectionState.collectAsState()
    val adapter by repository.savedAdapter.collectAsState()
    val look = connectionLook(connection, adapter != null)
    val total = ObdPid.values().size
    val best = run.best0to100Millis
    val profile by repository.vehicleProfile.collectAsState()
    val tires = "Tires ${profile.activeTire.displayName()}"

    val tiles: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> Tile("Sensors", "${enabled.size} of $total on", "Every PID: live values and polling on or off", { onNavigate(SwitchbackScreen.SENSORS) }, m, compact) { trace() } },
        { m -> Tile("0–100 timer", best?.let { "Best %.2f s".format(it / 1000f) } ?: "No run yet", "Acceleration runs and splits", { onNavigate(SwitchbackScreen.PERFORMANCE) }, m, compact) { stopwatch() } },
        { m -> Tile("OBD adapter", look.label, "Connect, reconnect or pair", onOpenAdapter, m, compact) { signal(look.color) } },
        { m -> Tile("Settings", tires, "Recording, alerts, fuel, tires, battery", { onNavigate(SwitchbackScreen.TUNING) }, m, compact) { sliders() } }
    )

    Column(
        modifier.fillMaxSize().statusBarsPadding().horizontalSafeArea()
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalNavSpace.current)
    ) {
        SwitchbackHeader(title = "More", onBack = null, compact = compact)
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(if (compact) 4 else 2).forEachIndexed { r, row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEachIndexed { c, tile -> tile(Modifier.weight(1f).riseIn(r * 2 + c)) }
                }
            }
        }
    }
}

@Composable
private fun Tile(title: String, status: String, about: String, onClick: () -> Unit, modifier: Modifier, compact: Boolean, art: DrawScope.() -> Unit) {
    val artHeight: Dp = if (compact) 84.dp else 104.dp
    GlassPanel(modifier.height(if (compact) 206.dp else 232.dp), onClick = onClick, padding = PaddingValues(16.dp), spacing = 2.dp) {
        Spacer(Modifier.fillMaxWidth().height(artHeight).drawWithCache { onDrawBehind(art) })
        Spacer(Modifier.weight(1f))
        Text(title, fontSize = 21.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold, color = SwitchbackInk, maxLines = 1)
        Text(status, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk.copy(alpha = 0.82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(about, fontSize = 13.sp, lineHeight = 16.sp, color = SwitchbackMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

private val Lit = Brush.linearGradient(listOf(SwitchbackPine, SwitchbackRedBright, Color(0xFFFFC3B8)))
private val Dim = Color.White.copy(alpha = 0.13f)

/** A sensor trace with one clear pulse in it. */
private fun DrawScope.trace() {
    val line = Path()
    for (i in 0..90) {
        val t = i / 90f
        val pulse = exp(-((t - 0.62f) * 15f).let { it * it }) * 0.72f - exp(-((t - 0.73f) * 17f).let { it * it }) * 0.30f
        val y = size.height * (0.66f - pulse * 0.72f + 0.035f * sin(t * 21f))
        if (i == 0) line.moveTo(0f, y) else line.lineTo(size.width * t, y)
    }
    for (k in 1..3) drawLine(Dim, Offset(0f, size.height * k / 4f), Offset(size.width, size.height * k / 4f), 1.dp.toPx())
    drawPath(line, SwitchbackRedBright.copy(alpha = 0.18f), style = Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(line, Lit, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** A gauge three quarters of the way to the end of its scale. */
private fun DrawScope.stopwatch() {
    val r = size.height * 0.56f
    val c = Offset(size.width * 0.5f, size.height * 0.62f)
    val box = Size(r * 2, r * 2)
    val at = Offset(c.x - r, c.y - r)
    drawArc(Dim, 160f, 220f, false, at, box, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
    drawArc(SwitchbackRedBright.copy(alpha = 0.18f), 160f, 158f, false, at, box, style = Stroke(14.dp.toPx(), cap = StrokeCap.Round))
    drawArc(Lit, 160f, 158f, false, at, box, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
    val a = (160f + 158f) / 180f * PI.toFloat()
    drawLine(Color.White, Offset(c.x + cos(a) * r * 0.42f, c.y + sin(a) * r * 0.42f), Offset(c.x + cos(a) * r * 0.86f, c.y + sin(a) * r * 0.86f), 3.dp.toPx(), StrokeCap.Round)
}

/** Waves leaving a small dongle, in the colour of the real connection. */
private fun DrawScope.signal(state: Color) {
    val c = Offset(size.width * 0.5f, size.height * 0.88f)
    for (k in 1..3) {
        val r = size.height * 0.26f * k
        val alpha = 0.95f - 0.27f * k
        drawArc(state.copy(alpha = alpha * 0.25f), 215f, 110f, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = Stroke(11.dp.toPx(), cap = StrokeCap.Round))
        drawArc(state.copy(alpha = alpha), 215f, 110f, false, Offset(c.x - r, c.y - r), Size(r * 2, r * 2), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
    }
    drawCircle(Brush.radialGradient(listOf(state.copy(alpha = 0.6f), Color.Transparent), c, 16.dp.toPx()), 16.dp.toPx(), c)
    drawCircle(Color.White, 5.dp.toPx(), c)
}

/** Three faders. */
private fun DrawScope.sliders() {
    listOf(0.72f, 0.34f, 0.56f).forEachIndexed { i, at ->
        val y = size.height * (0.22f + 0.29f * i)
        val h = 6.dp.toPx()
        val corner = CornerRadius(h / 2)
        drawRoundRect(Dim, Offset(0f, y - h / 2), Size(size.width, h), corner)
        drawRoundRect(Lit, Offset(0f, y - h / 2), Size(size.width * at, h), corner)
        val knob = Offset(size.width * at, y)
        drawCircle(Brush.radialGradient(listOf(SwitchbackPine.copy(alpha = 0.6f), Color.Transparent), knob, 18.dp.toPx()), 18.dp.toPx(), knob)
        drawCircle(Color.White, 8.dp.toPx(), knob)
    }
}
