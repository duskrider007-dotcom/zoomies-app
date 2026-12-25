package com.example.zoomies.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.theme.SwitchbackAccent
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackIce
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOk
import com.example.zoomies.theme.SwitchbackRedBright
import com.example.zoomies.ui.alive.LocalMotion
import com.example.zoomies.ui.alive.MotionLevel
import com.example.zoomies.ui.screens.dashboard.ClusterDialRules
import com.example.zoomies.ui.screens.dashboard.DialReading
import com.example.zoomies.ui.screens.dashboard.DialScale
import com.example.zoomies.ui.screens.dashboard.DialTone
import com.example.zoomies.ui.screens.dashboard.DialZone
import kotlin.math.cos
import kotlin.math.sin

fun dialToneColor(tone: DialTone) = when (tone) {
    DialTone.NORMAL -> SwitchbackInk
    DialTone.OK -> SwitchbackOk
    DialTone.COLD -> SwitchbackIce
    DialTone.CAUTION -> SwitchbackAccent
    DialTone.ALERT -> SwitchbackAlert
    DialTone.MUTED -> SwitchbackMuted
}

/**
 * One instrument. The needle rides the rim, so nothing ever covers the number in the middle, and
 * the track behind it is lit up to where it points. Parked, it sweeps once when its data arrives,
 * like the cluster in the car; driving, it only follows its value.
 */
@Composable
fun ClusterDial(
    label: String,
    reading: DialReading,
    scale: DialScale,
    modifier: Modifier = Modifier,
    zones: List<DialZone> = emptyList()
) {
    val description = listOf(label, reading.readout, reading.unit, reading.caption.orEmpty())
        .joinToString(" ").trim().replace(Regex("\\s+"), " ")
    val fraction = ClusterDialRules.fraction(reading.needleValue, scale.min, scale.max)
    val hasNeedle = fraction != null
    val following by animateFloatAsState(fraction ?: 0f, tween(320, easing = FastOutSlowInEasing), label = "clusterDialNeedle")
    val parked = LocalMotion.current == MotionLevel.FULL
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(hasNeedle, parked) {
        sweep.snapTo(0f)
        if (hasNeedle && parked) {
            sweep.animateTo(1f, tween(620, 140, FastOutSlowInEasing))
            sweep.animateTo(0f, tween(560, easing = FastOutSlowInEasing))
        }
    }
    val measurer = rememberTextMeasurer()
    val numberStyle = LocalTextStyle.current.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted)
    val light = when (reading.tone) {
        DialTone.NORMAL, DialTone.MUTED -> SwitchbackRedBright
        else -> dialToneColor(reading.tone)
    }

    BoxWithConstraints(modifier.aspectRatio(1f).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        val diameter = maxWidth
        val numbered = diameter >= 120.dp
        Spacer(
            Modifier.fillMaxSize().drawWithCache {
                val c = Offset(size.width / 2f, size.height / 2f)
                val r = size.width / 2f
                val stroke = 5.dp.toPx()
                val track = r - 8.dp.toPx()
                val arcAt = Offset(c.x - track, c.y - track)
                val arcSize = Size(track * 2f, track * 2f)
                fun at(degrees: Float, dist: Float): Offset {
                    val rad = Math.toRadians(degrees.toDouble())
                    return Offset(c.x + dist * cos(rad).toFloat(), c.y + dist * sin(rad).toFloat())
                }
                val face = Brush.radialGradient(0f to Color(0xF20B0C0E), 0.72f to Color(0xE6101215), 1f to Color(0xE61C1F23), center = c, radius = r)
                val rim = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.18f)),
                    Offset(r * 0.4f, 0f), Offset(size.width * 0.85f, size.height)
                )
                val numbers = if (!numbered) emptyList() else scale.majorTicks.mapNotNull { tick ->
                    val f = ClusterDialRules.fraction(tick, scale.min, scale.max) ?: return@mapNotNull null
                    val text = measurer.measure("%.0f".format(tick), numberStyle)
                    val p = at(ClusterDialRules.angleDeg(f), track - 19.dp.toPx())
                    text to Offset(p.x - text.size.width / 2f, p.y - text.size.height / 2f)
                }
                val needle = Path().apply { // points right; turned into place below
                    moveTo(c.x + track + stroke * 0.7f, c.y)
                    lineTo(c.x + track * 0.70f, c.y + 2.6.dp.toPx())
                    lineTo(c.x + track * 0.70f, c.y - 2.6.dp.toPx())
                    close()
                }
                onDrawBehind {
                    drawCircle(face, r - 0.5.dp.toPx(), c)
                    drawCircle(rim, r - 1.dp.toPx(), c, style = Stroke(1.3.dp.toPx()))
                    drawArc(
                        Color.White.copy(alpha = 0.09f), ClusterDialRules.START_DEG, ClusterDialRules.SWEEP_DEG, false,
                        arcAt, arcSize, style = Stroke(stroke, cap = StrokeCap.Round)
                    )
                    zones.forEach { zone ->
                        val from = ClusterDialRules.fraction(zone.from, scale.min, scale.max) ?: 0f
                        val to = ClusterDialRules.fraction(zone.to, scale.min, scale.max) ?: 0f
                        drawArc(
                            if (zone.tone == DialTone.ALERT) SwitchbackAlert else SwitchbackAccent.copy(alpha = 0.55f),
                            ClusterDialRules.angleDeg(from), (to - from) * ClusterDialRules.SWEEP_DEG, false,
                            arcAt, arcSize, style = Stroke(stroke)
                        )
                    }
                    fun tick(value: Float, long: Boolean) {
                        val f = ClusterDialRules.fraction(value, scale.min, scale.max) ?: return
                        val a = ClusterDialRules.angleDeg(f)
                        val outer = track - stroke
                        drawLine(
                            if (long) SwitchbackInk.copy(alpha = 0.8f) else SwitchbackMuted.copy(alpha = 0.55f),
                            at(a, outer - (if (long) 6.dp else 3.dp).toPx()), at(a, outer), (if (long) 1.8.dp else 1.dp).toPx(), StrokeCap.Round
                        )
                    }
                    ClusterDialRules.minorTicks(scale).forEach { tick(it, false) }
                    scale.majorTicks.forEach { tick(it, true) }
                    numbers.forEach { (text, where) -> drawText(text, topLeft = where) }

                    if (hasNeedle) {
                        val f = (following + (1f - following) * sweep.value).coerceIn(0f, 1f)
                        val a = ClusterDialRules.angleDeg(f)
                        val lit = f * ClusterDialRules.SWEEP_DEG
                        drawArc(light.copy(alpha = 0.16f), ClusterDialRules.START_DEG, lit, false, arcAt, arcSize, style = Stroke(stroke * 2.8f, cap = StrokeCap.Round))
                        drawArc(light.copy(alpha = 0.85f), ClusterDialRules.START_DEG, lit, false, arcAt, arcSize, style = Stroke(stroke * 0.8f, cap = StrokeCap.Round))
                        val tip = at(a, track)
                        drawCircle(Brush.radialGradient(listOf(light.copy(alpha = 0.50f), Color.Transparent), tip, stroke * 4.2f), stroke * 4.2f, tip)
                        rotate(a, c) { drawPath(needle, Color.White) }
                    }
                }
            }
        )

        Column(Modifier.offset(y = diameter * 0.015f), horizontalAlignment = Alignment.CenterHorizontally) {
            val big = (diameter.value * 0.25f).coerceIn(20f, 46f).let { if (reading.readout.length > 4) it * 0.82f else it }
            Text(
                reading.readout, fontSize = big.sp, lineHeight = (big * 1.02f).sp, fontWeight = FontWeight.Bold,
                color = dialToneColor(reading.tone), maxLines = 1
            )
            if (reading.unit.isNotEmpty()) {
                val small = (diameter.value * 0.085f).coerceIn(11f, 14f)
                Text(reading.unit, fontSize = small.sp, lineHeight = (small * 1.1f).sp, fontWeight = FontWeight.SemiBold, color = SwitchbackMuted, maxLines = 1)
            }
        }
        val name = (diameter.value * 0.092f).coerceIn(11.5f, 15f)
        Text(
            label.lowercase().replaceFirstChar(Char::uppercase),
            modifier = Modifier.align(Alignment.BottomCenter).offset(y = -diameter * 0.045f),
            fontSize = name.sp, lineHeight = (name * 1.1f).sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk.copy(alpha = 0.82f), maxLines = 1
        )
    }
}
