package com.example.zoomies.ui.alive

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** How much may move right now; see [MotionPolicy]. */
val LocalMotion = compositionLocalOf { MotionLevel.STILL }

/** Shared timing. Everything starts gently, slows down into place and does not bounce. */
object Motion {
    val Arrive = CubicBezierEasing(0.25f, 0.55f, 0.25f, 1f)
    const val QUICK = 160
    const val PAGE = 420
    const val STAGGER = 45

    fun <T> snap(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.92f, stiffness = 340f)
    fun <T> arrive(ms: Int = PAGE, delay: Int = 0): FiniteAnimationSpec<T> = tween(ms, delay, Arrive)

    /** Between pages: slides the way you are going when parked, a fade in place when driving. */
    fun page(level: MotionLevel, forward: Boolean): ContentTransform {
        if (level != MotionLevel.FULL) return fadeIn(tween(QUICK)) togetherWith fadeOut(tween(QUICK / 2))
        val way = if (forward) 1 else -1
        return (slideInHorizontally(arrive()) { it * way / 12 } + fadeIn(arrive(PAGE * 3 / 4))) togetherWith
            (slideOutHorizontally(arrive()) { -it * way / 14 } + fadeOut(tween(QUICK)))
    }

    /** The "remove animations" switch in Android's accessibility settings. */
    fun systemAllows(context: Context): Boolean =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
}

/** When the current page came on screen, so its parts rise once and not again on every scroll. */
val LocalPageEnteredMs = compositionLocalOf { 0L }

/** Parts of a page rise into place one after another. Only parked, only as the page opens. */
fun Modifier.riseIn(order: Int): Modifier = composed {
    val entered = LocalPageEnteredMs.current
    val plays = LocalMotion.current == MotionLevel.FULL && entered > 0L &&
        remember(entered) { android.os.SystemClock.uptimeMillis() - entered < 350L }
    if (!plays) return@composed Modifier
    val shown = remember(entered) { Animatable(0f) }
    LaunchedEffect(entered) { shown.animateTo(1f, Motion.arrive(520, 60 + order.coerceAtMost(8) * Motion.STAGGER)) }
    graphicsLayer {
        alpha = shown.value
        translationY = (1f - shown.value) * 12.dp.toPx()
    }
}

/** A headline that sharpens into focus as it arrives. */
fun Modifier.focusIn(key: Any?): Modifier = composed {
    if (LocalMotion.current != MotionLevel.FULL) return@composed Modifier
    val focus = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { focus.animateTo(1f, Motion.arrive(620)) }
    val most = with(LocalDensity.current) { 7.dp.toPx() }
    graphicsLayer {
        val blur = (1f - focus.value) * most
        alpha = focus.value
        renderEffect = if (blur > 0.6f) BlurEffect(blur, blur, TileMode.Decal) else null
    }
}

/** A value whose digits roll when it changes. While driving it simply changes. */
@Composable
fun RollingText(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current, color: Color = Color.Unspecified) {
    if (LocalMotion.current != MotionLevel.FULL) {
        Text(text, modifier, color = color, style = style, maxLines = 1, softWrap = false)
        return
    }
    Row(modifier.clearAndSetSemantics { contentDescription = text }, verticalAlignment = Alignment.Bottom) {
        text.forEachIndexed { i, char ->
            // Count from the right so 9.8 -> 10.1 keeps its decimals in place.
            androidx.compose.runtime.key(text.length - i) {
                AnimatedContent(
                    char,
                    transitionSpec = {
                        val up = targetState >= initialState
                        (slideInVertically(Motion.arrive(420)) { if (up) it else -it } + fadeIn(tween(200))) togetherWith
                            (slideOutVertically(Motion.arrive(420)) { if (up) -it else it } + fadeOut(tween(140)))
                    },
                    label = "digit"
                ) { Text(it.toString(), color = color, style = style, maxLines = 1, softWrap = false) }
            }
        }
    }
}

/**
 * What every tap feels like: light gathers under the finger and the control gives a little.
 * Installed as the app-wide indication, so plain `clickable` gets it too.
 */
class TouchLight(private val gives: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource, gives)
    override fun equals(other: Any?) = other is TouchLight && other.gives == gives
    override fun hashCode() = gives.hashCode()

    private class Node(private val source: InteractionSource, private val gives: Boolean) : Modifier.Node(), DrawModifierNode {
        private val press = Animatable(0f)
        private var at by mutableStateOf(Offset.Unspecified)

        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect {
                    when (it) {
                        is PressInteraction.Press -> {
                            at = it.pressPosition
                            launch { press.animateTo(1f, tween(90)) }
                        }
                        is PressInteraction.Release, is PressInteraction.Cancel -> launch { press.animateTo(0f, tween(420, easing = Motion.Arrive)) }
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            val p = press.value
            if (p <= 0.001f) return drawContent()
            if (gives) scale(1f - 0.022f * p) { this@draw.drawContent() } else drawContent()
            val spot = if (at.x.isNaN()) Offset(size.width / 2, size.height / 2) else at
            drawRect(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.17f * p), Color.White.copy(alpha = 0.05f * p), Color.Transparent),
                    center = spot, radius = (size.minDimension * 1.1f).coerceIn(90f, 520f)
                )
            )
        }
    }
}
