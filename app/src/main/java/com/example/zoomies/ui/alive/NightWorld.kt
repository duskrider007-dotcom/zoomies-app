package com.example.zoomies.ui.alive

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** The world behind the pages. The shell feeds it the car; the page on screen may borrow it for a replay. */
@Stable
class NightWorldState {
    /** The car as it is now; [WorldAim.speedKmh] is 0 when parked or unknown. */
    var car by mutableStateOf(WorldAim())
    /** A past drive being replayed. Ignored unless parked. */
    var replay by mutableStateOf<WorldAim?>(null)
        private set
    /** The replay that has the road; a page sliding away may not pull it back. */
    private var player: Any? = null
    /** The film last played and where it was left, so coming back to a page carries on from there. */
    internal var film: Pair<String, DriveFilm>? = null
    internal var filmS = 0f

    internal fun startReplay(by: Any) { player = by }
    internal fun showReplay(by: Any, aim: WorldAim) { if (player === by) replay = aim }
    /** False when another replay has the road by now. */
    internal fun endReplay(by: Any): Boolean {
        if (player !== by) return false
        player = null
        replay = null
        return true
    }
    internal fun plays(by: Any) = player === by
    /** Which way the page bar has turned the view, -1..1. */
    var pan by mutableStateOf(0f)

    var scene by mutableStateOf(RoadScene())
        internal set
    internal var shownKmh = 0f
    internal var tiltX = 0f
    internal var tiltY = 0f

    internal fun aim(level: MotionLevel): WorldAim {
        val base = replay?.takeIf { level == MotionLevel.FULL && car.speedKmh < MotionPolicy.MOVING_KMH } ?: car
        return base.copy(
            lookX = (base.lookX + pan * 0.7f + tiltX).coerceIn(-1.6f, 1.6f),
            lookY = (base.lookY + tiltY).coerceIn(-1.2f, 1.2f)
        )
    }
}

val LocalNightWorld = staticCompositionLocalOf { NightWorldState() }

private const val REPLAY_FRAME_NS = 10_500_000L
private const val SHARP_FRAME_NS = 24_000_000L
private const val SOFT_FRAME_NS = 60_000_000L

/** The first screen refresh at least [gapNs] after [last]: on a 144 Hz screen every second one, on 60 Hz each. */
internal suspend fun nextFrame(last: Long, gapNs: Long = REPLAY_FRAME_NS): Long {
    while (true) {
        val now = withFrameNanos { it }
        if (now - last >= gapNs) return now
    }
}

/** Height of the horizon on the phone, as a share of the screen. */
const val HORIZON = 0.42f
private const val SOFT_SCALE = 4f

/**
 * Draws the night road behind [content] and lets glass panels see a blurred copy of it.
 * [sharp] pages look out through the windscreen; on the others the road falls out of focus.
 */
@Composable
fun NightWorld(
    world: NightWorldState,
    sharp: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val level = LocalMotion.current
    val currentLevel by rememberUpdatedState(level)
    val currentSharp by rememberUpdatedState(sharp)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val context = LocalContext.current
    val painter = remember { NightRoadPainter() }
    val soft = rememberGraphicsLayer()
    val depth by animateFloatAsState(if (sharp) 0f else 1f, tween(if (level == MotionLevel.FULL) 480 else 220), label = "worldDepth")

    ParallaxSensor(world, active = level == MotionLevel.FULL && sharp)

    LaunchedEffect(world) {
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = withFrameNanos { it }
            while (true) {
                // Whole screen refreshes, evenly spaced: a timer in between would make the road judder.
                val plays = world.replay != null
                val gap = if (currentSharp) { if (plays) REPLAY_FRAME_NS else SHARP_FRAME_NS } else if (plays) SHARP_FRAME_NS else SOFT_FRAME_NS
                val now = nextFrame(last, gap)
                val allowed = if (power.isPowerSaveMode) MotionLevel.STILL else currentLevel
                val aim = world.aim(allowed)
                val (next, kmh) = WorldMath.advance(world.scene, aim, allowed, world.shownKmh, (now - last) / 1e9f)
                last = now
                world.shownKmh = kmh
                world.scene = next // equal scenes do not redraw
                when {
                    allowed == MotionLevel.STILL -> delay(400)
                    !WorldMath.isBusy(next, aim, kmh) -> delay(90) // only the sky drifts
                }
            }
        }
    }

    val blurs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val backdrop = remember(soft, blurs) { if (blurs) Backdrop(soft, SOFT_SCALE) else null }
    Box(modifier.fillMaxSize()) {
        Spacer(
            Modifier.fillMaxSize().drawBehind {
                val scene = world.scene
                val w = size.width.toInt()
                val h = size.height.toInt()
                if (depth < 0.995f || !blurs) {
                    drawIntoCanvas { painter.draw(it.nativeCanvas, w, h, HORIZON, scene) }
                }
                if (blurs) {
                    // A quarter-size copy: cheap to blur, and soft anyway once drawn back up.
                    soft.renderEffect = BlurEffect(9f, 9f, TileMode.Clamp)
                    soft.record(IntSize((w / SOFT_SCALE).toInt() + 1, (h / SOFT_SCALE).toInt() + 1)) {
                        scale(1f / SOFT_SCALE, pivot = Offset.Zero) {
                            drawIntoCanvas { painter.draw(it.nativeCanvas, w, h, HORIZON, scene) }
                        }
                    }
                    if (depth > 0.005f) {
                        soft.alpha = depth
                        scale(SOFT_SCALE, pivot = Offset.Zero) { drawLayer(soft) }
                    }
                    soft.alpha = 1f
                }
                // Panels stand on the near road: let it fall away into the dark under them.
                drawRect(Brush.verticalGradient(0.50f to Color.Transparent, 0.74f to Color.Black.copy(alpha = 0.58f), 1f to Color.Black.copy(alpha = 0.66f)), alpha = 1f - depth)
                drawRect(Color.Black, alpha = (if (blurs) 0.34f else 0.62f) * depth)
            }
        )
        CompositionLocalProvider(LocalBackdrop provides backdrop.takeIf { sharp }) { content() }
    }
}

/** Tilting the phone shifts the view slightly, like leaning in a seat. Parked only. */
@Composable
private fun ParallaxSensor(world: NightWorldState, active: Boolean) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (!active) {
        LaunchedEffect(Unit) { world.tiltX = 0f; world.tiltY = 0f }
        return
    }
    DisposableEffect(lifecycle) {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val gravity = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val listener = object : SensorEventListener {
            private var restX = Float.NaN
            private var restY = 0f
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0] / 9.81f
                val y = event.values[1] / 9.81f
                if (restX.isNaN()) { restX = x; restY = y }
                // However the phone is held becomes "straight ahead" after a few seconds.
                restX += (x - restX) * 0.012f
                restY += (y - restY) * 0.012f
                world.tiltX = ((x - restX) * 1.5f).coerceIn(-0.55f, 0.55f)
                world.tiltY = ((y - restY) * 1.1f).coerceIn(-0.55f, 0.55f)
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (gravity != null) manager.registerListener(listener, gravity, SensorManager.SENSOR_DELAY_UI)
                Lifecycle.Event.ON_PAUSE -> manager.unregisterListener(listener)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            manager.unregisterListener(listener)
        }
    }
}
