package com.example.zoomies.ui.alive

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackPine
import com.example.zoomies.theme.SwitchbackRedBright

/** A blurred copy of the world, recorded [scale] times smaller than the screen. */
class Backdrop(val layer: GraphicsLayer, val scale: Float)

/** What glass shows through itself; null on pages whose world is already out of focus. */
val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

val PanelShape = RoundedCornerShape(18.dp)
val PillShape = RoundedCornerShape(percent = 50)

private val Smoke = Color(0xFF1A1D20)

/**
 * Smoked glass lit from the top left. [selected] is the one thing chosen on this page: red rim
 * and a red glow inside. [warning] lights the rim amber instead, for a reading that needs a look.
 * [solid] is for surfaces that float over other content.
 */
fun Modifier.glass(
    shape: Shape = PanelShape,
    selected: Boolean = false,
    solid: Boolean = false,
    warning: Boolean = false
): Modifier = composed {
    val backdrop = LocalBackdrop.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val cover = when {
        solid -> 0.93f
        backdrop != null -> 0.58f
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> 0.62f
        else -> 0.90f
    }
    (if (backdrop != null) onGloballyPositioned { origin = it.positionInRoot() } else this)
        .clip(shape)
        .drawWithCache {
            val outline = shape.createOutline(size, layoutDirection, this)
            val body = Brush.verticalGradient(listOf(Smoke.copy(alpha = cover - 0.06f), Smoke.copy(alpha = (cover + 0.08f).coerceAtMost(0.97f))))
            val sheen = Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.075f), Color.Transparent),
                start = Offset.Zero, end = Offset(size.width * 0.45f, size.height.coerceAtMost(size.width))
            )
            val lit = selected || warning
            val rim = if (warning) {
                Brush.linearGradient(listOf(SwitchbackAlert, SwitchbackAlert.copy(alpha = 0.45f)), Offset.Zero, Offset(size.width, size.height))
            } else if (selected) {
                Brush.linearGradient(listOf(SwitchbackRedBright, SwitchbackPine), Offset.Zero, Offset(size.width, size.height))
            } else {
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.26f), 0.35f to Color.White.copy(alpha = 0.07f),
                    0.75f to Color.White.copy(alpha = 0.05f), 1f to Color.White.copy(alpha = 0.13f),
                    start = Offset.Zero, end = Offset(size.width, size.height)
                )
            }
            val warmth = Brush.radialGradient(
                listOf(if (warning) SwitchbackAlert.copy(alpha = 0.14f) else SwitchbackPine.copy(alpha = 0.30f), Color.Transparent),
                center = Offset(size.width * 0.5f, size.height), radius = size.maxDimension * 0.7f
            )
            val stroke = Stroke((if (lit) 1.6.dp else 1.dp).toPx() * 2f) // the outer half is clipped away
            onDrawBehind {
                if (backdrop != null) translate(-origin.x, -origin.y) {
                    scale(backdrop.scale, pivot = Offset.Zero) { drawLayer(backdrop.layer) }
                }
                drawRect(body)
                drawRect(sheen)
                if (lit) drawRect(warmth)
                drawOutline(outline, rim, style = stroke)
            }
        }
}
