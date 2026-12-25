package com.example.zoomies.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.data.model.SensorReading
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.theme.SpeedCyan
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.ui.alive.glass

@Composable
fun SensorCard(
    reading: SensorReading,
    unitSystem: UnitSystem,
    modifier: Modifier = Modifier,
    accentColor: Color = SpeedCyan
) {
    val formatted = reading.formatDisplayValue(unitSystem)
    val unit = reading.getUnit(unitSystem)
    val hasValue = formatted !in setOf("—", "–", "-")

    Box(
        modifier = modifier.glass().padding(14.dp)
    ) {
        // Background subtle sparkline with a soft fill and a brighter last point.
        if (reading.history.size > 2) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(35.dp)
                    .align(Alignment.BottomEnd)
            ) {
                val w = size.width
                val h = size.height
                val min = reading.minValue
                val max = (reading.maxValue - min).coerceAtLeast(1f)
                val path = Path()
                val step = w / (reading.history.size - 1)
                var lastPoint = androidx.compose.ui.geometry.Offset.Zero

                reading.history.forEachIndexed { i, v ->
                    val y = h - ((v - min) / max) * h
                    val x = i * step
                    lastPoint = androidx.compose.ui.geometry.Offset(x, y)
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }

                val fill = Path().apply {
                    addPath(path)
                    lineTo(lastPoint.x, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(
                    path = fill,
                    brush = Brush.verticalGradient(
                        listOf(accentColor.copy(alpha = 0.18f), accentColor.copy(alpha = 0f)),
                        startY = 0f,
                        endY = h
                    )
                )
                drawPath(
                    path = path,
                    color = accentColor.copy(alpha = 0.45f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.8f),
                    radius = 2.5.dp.toPx(),
                    center = lastPoint
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = formatted,
                    fontSize = 24.sp,
                    lineHeight = 28.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (hasValue) SwitchbackInk else SwitchbackMuted,
                    maxLines = 1
                )
                if (hasValue && unit.isNotEmpty()) {
                    Text(
                        text = unit,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        modifier = Modifier.padding(bottom = 3.dp),
                        maxLines = 1
                    )
                }
            }
            Text(
                text = reading.pid.pidName,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                color = SwitchbackMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "Min %.1f".format(reading.minValue),
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = SwitchbackMuted
                )
                Text(
                    text = "Max %.1f".format(reading.maxValue),
                    fontSize = 12.sp,
                    lineHeight = 15.sp,
                    color = SwitchbackMuted
                )
            }
        }
    }
}
