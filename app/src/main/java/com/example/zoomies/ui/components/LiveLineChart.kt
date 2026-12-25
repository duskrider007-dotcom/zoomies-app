package com.example.zoomies.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.theme.EcoGreen
import com.example.zoomies.theme.SpeedCyan
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SweetSpotAmber
import com.example.zoomies.ui.alive.PanelShape
import com.example.zoomies.ui.alive.glass

@Composable
fun LiveLineChart(
    speedPoints: List<Float>,
    economyPoints: List<Float>,
    loadPoints: List<Float>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .glass(PanelShape)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Real-time telemetry graph",
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = SwitchbackMuted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LegendItem("Instant L/100km", EcoGreen)
                LegendItem("Speed", SpeedCyan)
                LegendItem("Load %", SweetSpotAmber)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // One faint midline; the traces carry the chart.
                drawLine(
                    color = Color.White.copy(alpha = 0.07f),
                    start = Offset(0f, h * 0.5f),
                    end = Offset(w, h * 0.5f),
                    strokeWidth = 1f
                )

                if (economyPoints.size > 1) {
                    drawSeries(economyPoints, EcoGreen, maxVal = 25f, w = w, h = h)
                }
                if (speedPoints.size > 1) {
                    drawSeries(speedPoints, SpeedCyan, maxVal = 120f, w = w, h = h)
                }
                if (loadPoints.size > 1) {
                    drawSeries(loadPoints, SweetSpotAmber, maxVal = 100f, w = w, h = h)
                }
            }
        }
    }
}

private fun DrawScope.drawSeries(
    points: List<Float>,
    color: Color,
    maxVal: Float,
    w: Float,
    h: Float
) {
    val path = Path()
    val dx = w / (points.size - 1).coerceAtLeast(1)
    var lastPoint = Offset.Zero

    points.forEachIndexed { index, value ->
        val normY = 1f - (value / maxVal).coerceIn(0f, 1f)
        val x = index * dx
        val y = normY * (h - 8.dp.toPx()) + 4.dp.toPx()
        lastPoint = Offset(x, y)
        if (index == 0) {
            path.moveTo(x, y)
        } else {
            path.lineTo(x, y)
        }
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
        brush = Brush.verticalGradient(
            listOf(color.copy(alpha = 0.25f), color.copy(alpha = 0f)),
            startY = 0f,
            endY = h
        )
    )
    drawPath(
        path = path,
        color = color,
        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
    )
    // Brighter last point.
    drawCircle(color = color.copy(alpha = 0.35f), radius = 7.dp.toPx(), center = lastPoint)
    drawCircle(color = Color.White, radius = 3.dp.toPx(), center = lastPoint)
}

@Composable
private fun LegendItem(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(text = label, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

@Composable
fun LiveLineChart(
    points: List<Float>,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // One faint midline; the trace carries the chart.
            drawLine(
                color = Color.White.copy(alpha = 0.07f),
                start = Offset(0f, h * 0.5f),
                end = Offset(w, h * 0.5f),
                strokeWidth = 1f
            )

            if (points.size > 1) {
                val max = points.maxOrNull()?.coerceAtLeast(10f) ?: 100f
                drawSeries(points, lineColor, maxVal = max, w = w, h = h)
            }
        }
    }
}
