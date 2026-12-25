package com.example.zoomies.ui.alive

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zoomies.theme.SwitchbackAlert
import com.example.zoomies.theme.SwitchbackBg2
import com.example.zoomies.theme.SwitchbackInk
import com.example.zoomies.theme.SwitchbackMuted
import com.example.zoomies.theme.SwitchbackOnPine
import com.example.zoomies.theme.SwitchbackPine
import com.example.zoomies.theme.SwitchbackPineDark
import com.example.zoomies.theme.SwitchbackRedBright

/** The control dips under the finger, then settles. Same in every motion level: it follows a touch. */
fun Modifier.dips(source: MutableInteractionSource): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.972f else 1f, if (pressed) tween(90) else Motion.snap(), label = "dip")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** A tappable glass surface. */
fun Modifier.glassButton(
    shape: Shape = PanelShape,
    selected: Boolean = false,
    solid: Boolean = false,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    onClick: () -> Unit
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    dips(source).glass(shape, selected, solid)
        .clickable(source, LocalIndication.current, enabled, onClickLabel, Role.Button, onClick)
}

/** A glass panel with the standard inner padding. Tappable when [onClick] is given. */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(14.dp),
    spacing: Dp = 8.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val surface = if (onClick != null) modifier.glassButton(selected = selected, onClick = onClick) else modifier.glass(selected = selected)
    Column(surface.padding(padding), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
}

enum class PillKind { PRIMARY, QUIET, WARNING }

/**
 * The app's button. PRIMARY is Mazda red and appears once per page: the thing you came to do.
 * QUIET is glass. WARNING is amber-edged, for things that cannot be undone.
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: PillKind = PillKind.PRIMARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    large: Boolean = false
) {
    val source = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    val ink = when {
        !enabled -> SwitchbackMuted.copy(alpha = 0.6f)
        kind == PillKind.PRIMARY -> SwitchbackOnPine
        kind == PillKind.WARNING -> SwitchbackAlert
        else -> SwitchbackInk
    }
    val body = if (kind == PillKind.PRIMARY && enabled) Modifier.redPill() else Modifier.glass(PillShape)
    Row(
        modifier = modifier
            .dips(source)
            .defaultMinSize(minHeight = if (large) 54.dp else 44.dp)
            .then(body)
            .clickable(source, LocalIndication.current, enabled, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                onClick()
            }
            .padding(horizontal = if (large) 26.dp else 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(if (large) 22.dp else 18.dp))
        Text(text, color = ink, fontSize = if (large) 18.sp else 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Soul-red paint: brighter where the light falls, with a soft pool of red under it. */
fun Modifier.redPill(shape: Shape = PillShape): Modifier = this
    .drawBehind {
        // A flattened round glow, so it has no edge anywhere.
        val r = size.width * 0.62f
        val centre = Offset(size.width / 2f, size.height * 0.72f)
        scale(1f, size.height * 1.05f / r, centre) {
            drawCircle(Brush.radialGradient(listOf(SwitchbackPine.copy(alpha = 0.42f), SwitchbackPine.copy(alpha = 0.12f), Color.Transparent), centre, r), r, centre)
        }
    }
    .clip(shape)
    .drawBehind {
        drawRect(Brush.verticalGradient(listOf(Color(0xFFE3303E), SwitchbackPine, SwitchbackPineDark)))
        drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent), endY = size.height * 0.42f))
    }

/** A round glass icon button, 44 dp to see and 48 dp to hit. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = SwitchbackInk,
    enabled: Boolean = true
) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(source, null, enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.dips(source).size(42.dp).glass(CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription, tint = if (enabled) tint else tint.copy(alpha = 0.4f), modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Tabs in a glass trough with a red pill that slides under the chosen one (parked) or simply
 * appears there (driving). [scrolls] sizes each tab to its text and lets the row scroll.
 */
@Composable
fun GlassTabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    scrolls: Boolean = false,
    height: Dp = 46.dp
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val widths = remember(labels.size) { mutableStateListOf<Int>().apply { repeat(labels.size) { add(0) } } }
    val moves = LocalMotion.current == MotionLevel.FULL && widths.all { it > 0 }
    val before = with(density) { widths.take(selected.coerceIn(0, labels.size)).sum().toDp() }
    val wide = with(density) { (widths.getOrNull(selected) ?: 0).toDp() }
    val x by animateDpAsState(before, if (moves) Motion.snap() else snap(), label = "tabX")
    val w by animateDpAsState(wide, if (moves) Motion.snap() else snap(), label = "tabW")
    val scroll = rememberScrollState()
    if (scrolls) {
        LaunchedEffect(selected, widths.toList()) {
            val target = (with(density) { before.roundToPx() - 48.dp.roundToPx() }).coerceAtLeast(0)
            if (moves) scroll.animateScrollTo(target) else scroll.scrollTo(target)
        }
    }
    Box(modifier.height(height).glass(PillShape)) {
        Box((if (scrolls) Modifier.horizontalScroll(scroll) else Modifier.fillMaxWidth()).padding(4.dp)) {
            if (w > 0.dp) Box(Modifier.offset(x = x).width(w).height(height - 8.dp).redPill())
            Row(Modifier.fillMaxHeight()) {
                labels.forEachIndexed { i, label ->
                    val ink by animateColorAsState(if (i == selected) SwitchbackOnPine else SwitchbackMuted, tween(Motion.QUICK), label = "tabInk")
                    Box(
                        (if (scrolls) Modifier else Modifier.weight(1f))
                            .fillMaxHeight()
                            .onSizeChanged { widths[i] = it.width }
                            .clip(PillShape)
                            .selectable(i == selected, role = Role.Tab) {
                                if (i != selected) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                onSelect(i)
                            }
                            .padding(horizontal = if (scrolls) 16.dp else 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(label, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** On/off. The knob rides in a glass slot that fills with red. */
@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val haptics = LocalHapticFeedback.current
    val spec = if (LocalMotion.current == MotionLevel.FULL) Motion.snap<Float>() else tween(Motion.QUICK)
    val at by animateFloatAsState(if (checked) 1f else 0f, spec, label = "switch")
    val toggle = if (onCheckedChange == null) Modifier else Modifier.toggleable(checked, enabled = enabled, role = Role.Switch) {
        haptics.performHapticFeedback(if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        onCheckedChange(it)
    }
    Box(modifier.size(width = 56.dp, height = 48.dp).clip(PillShape).then(toggle), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(width = 52.dp, height = 30.dp).graphicsLayer { alpha = if (enabled) 1f else 0.45f }.drawBehind {
                val r = size.height / 2
                val k = at.coerceIn(0f, 1f)
                drawRoundRect(SwitchbackBg2, cornerRadius = CornerRadius(r, r))
                drawRoundRect(
                    Brush.verticalGradient(listOf(Color(0xFFE3303E), SwitchbackPine, SwitchbackPineDark)),
                    cornerRadius = CornerRadius(r, r), alpha = k
                )
                drawRoundRect(
                    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.20f))),
                    cornerRadius = CornerRadius(r, r), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx())
                )
                val knob = r - 4.dp.toPx()
                val x = r + (size.width - 2 * r) * at
                drawCircle(Color.Black.copy(alpha = 0.35f), knob + 1.dp.toPx(), Offset(x, r + 1.dp.toPx()))
                drawCircle(androidx.compose.ui.graphics.lerp(SwitchbackMuted, Color.White, k), knob, Offset(x, r))
            }
        )
    }
}

/** A small rounded label, such as a filter or a state. */
@Composable
fun GlassChip(text: String, modifier: Modifier = Modifier, dot: Color? = null, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val surface = if (onClick != null) modifier.glassButton(PillShape, selected, onClick = onClick) else modifier.glass(PillShape, selected)
    Row(
        surface.defaultMinSize(minHeight = 40.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (dot != null) LampDot(dot)
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = SwitchbackInk, maxLines = 1)
    }
}

/** A dash lamp: a dot with its own light around it. */
@Composable
fun LampDot(color: Color, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    Spacer(
        modifier.size(size).drawBehind {
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.55f), Color.Transparent), radius = this.size.width * 1.4f), this.size.width * 1.4f)
            drawCircle(color)
        }
    )
}

/** A flat text action inside a panel, in the small-text red. */
@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = SwitchbackRedBright) {
    Box(
        modifier.defaultMinSize(minHeight = 44.dp).clip(PillShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1) }
}

/** Shape and colours for text fields: a recessed glass slot whose edge turns red while typing. */
val FieldShape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)

@Composable
fun glassFieldColors(): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = SwitchbackInk, unfocusedTextColor = SwitchbackInk, disabledTextColor = SwitchbackMuted,
    focusedContainerColor = Color.Black.copy(alpha = 0.32f), unfocusedContainerColor = Color.Black.copy(alpha = 0.24f),
    disabledContainerColor = Color.Black.copy(alpha = 0.12f), errorContainerColor = Color.Black.copy(alpha = 0.32f),
    cursorColor = SwitchbackRedBright, focusedBorderColor = SwitchbackRedBright,
    unfocusedBorderColor = Color.White.copy(alpha = 0.14f), disabledBorderColor = Color.White.copy(alpha = 0.07f),
    errorBorderColor = SwitchbackAlert, errorLabelColor = SwitchbackAlert, errorSupportingTextColor = SwitchbackAlert,
    focusedLabelColor = SwitchbackRedBright, unfocusedLabelColor = SwitchbackMuted,
    focusedPlaceholderColor = SwitchbackMuted, unfocusedPlaceholderColor = SwitchbackMuted
)

/** A slider drawn as a lit slot with a round knob. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null
) {
    val source = remember { MutableInteractionSource() }
    Slider(
        value = value, onValueChange = onValueChange, modifier = modifier, enabled = enabled,
        valueRange = valueRange, steps = steps, onValueChangeFinished = onValueChangeFinished, interactionSource = source,
        thumb = {
            Spacer(
                Modifier.size(26.dp).drawBehind {
                    val r = size.width / 2f
                    drawCircle(Brush.radialGradient(listOf(SwitchbackPine.copy(alpha = 0.55f), Color.Transparent), radius = r * 1.7f), r * 1.7f)
                    drawCircle(if (enabled) Color.White else SwitchbackMuted, r * 0.80f)
                    drawCircle(SwitchbackPine, r * 0.30f)
                }
            )
        },
        track = {
            val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
            val at = ((value - valueRange.start) / span).coerceIn(0f, 1f)
            Spacer(
                Modifier.fillMaxWidth().height(8.dp).drawBehind {
                    val r = CornerRadius(size.height / 2f)
                    drawRoundRect(Color.Black.copy(alpha = 0.40f), cornerRadius = r)
                    drawRoundRect(Color.White.copy(alpha = 0.12f), cornerRadius = r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                    drawRoundRect(
                        Brush.horizontalGradient(listOf(SwitchbackPineDark, SwitchbackPine, SwitchbackRedBright), endX = (size.width * at).coerceAtLeast(1f)),
                        size = size.copy(width = size.width * at), cornerRadius = r, alpha = if (enabled) 1f else 0.4f
                    )
                }
            )
        }
    )
}
