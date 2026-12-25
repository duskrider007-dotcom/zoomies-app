package com.example.zoomies.ui.alive

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Where a replay is. [drawn] is how much of the trail exists yet; [at] is the car, or -1. */
@Stable
class ReplayState {
    var drawn by mutableFloatStateOf(1f)
    var at by mutableFloatStateOf(-1f)
    /** What the car's speedometer said at this point of the drive; null when nothing plays. */
    var speedKmh by mutableStateOf<Int?>(null)
        internal set
    internal var runs by mutableIntStateOf(0)
    internal var started = 0
    /** From the start. */
    fun again() { runs++ }
}

/**
 * Parked only: draws the drive in, then follows it once from the driver's seat (see [DriveFilm])
 * while a light goes along the trail. Leaving the page and coming back carries on where it was.
 */
@Composable
fun rememberReplay(tripId: String?, art: RouteArt?, world: NightWorldState = LocalNightWorld.current): ReplayState {
    val state = remember(tripId) { ReplayState() }
    val store = LocalRouteArt.current
    val parked = LocalMotion.current == MotionLevel.FULL
    LaunchedEffect(tripId, art, parked, state.runs) {
        if (tripId == null || art == null || !parked) {
            state.drawn = 1f
            state.at = -1f
            return@LaunchedEffect
        }
        val restart = state.runs != state.started
        state.started = state.runs
        // Its own mark for every run: one that was cancelled may clean up after the next has begun.
        val run = Any()
        world.startReplay(run)
        try {
            val film = coroutineScope {
                val known = world.film?.takeIf { it.first == tripId }?.second
                val loading = async { known ?: store?.film(tripId) }
                if (known == null || restart || world.filmS == 0f) {
                    state.at = -1f
                    Animatable(0f).animateTo(1f, tween(1400, 120, FastOutSlowInEasing)) { state.drawn = value }
                }
                loading.await()
            } ?: return@LaunchedEffect
            if (world.film?.second !== film) { world.film = tripId to film; world.filmS = 0f }
            // Pick up exactly where the road came to rest when the page was left.
            val rest = world.scene
            var s = when {
                restart || world.filmS <= 0f -> 0f
                rest.track === film -> film.secondsAtMetres(rest.trackM)
                else -> world.filmS
            }
            if (s > film.seconds - 3f) s = 0f
            var pace = if (s == 0f) 1f else 0f
            var last = withFrameNanos { it }
            while (s < film.seconds && world.plays(run)) {
                val now = nextFrame(last)
                val dt = ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
                pace = (pace + dt / 1.8f).coerceAtMost(1f)
                val clock = pace * pace * (3f - 2f * pace)
                s += dt * clock
                world.filmS = s
                val speed = film.speedKmhAt(s)
                val at = art.positionAt(film.driveSecondsAt(s))
                state.at = at
                state.speedKmh = speed.roundToInt()
                world.showReplay(run, WorldAim(speedKmh = speed * clock, track = film, trackM = film.metresAt(s), glow = art.glowAt(at), lights = 1f))
            }
            if (s >= film.seconds) world.filmS = 0f
        } finally {
            if (world.endReplay(run)) {
                state.drawn = 1f
                state.at = -1f
                state.speedKmh = null
            }
        }
    }
    return state
}

/**
 * The drive as a line of light. [replay] animates it; without one it is still, as in lists.
 */
@Composable
fun RouteTrail(art: RouteArt, modifier: Modifier = Modifier, stroke: Dp = 3.5.dp, glow: Boolean = true, replay: ReplayState? = null) {
    Spacer(
        modifier.drawWithCache {
            val line = stroke.toPx()
            val room = line * 3f
            val k = min((size.width - 2 * room) / art.width.coerceAtLeast(0.02f), (size.height - 2 * room) / art.height.coerceAtLeast(0.02f)).coerceAtLeast(1f)
            val left = (size.width - art.width * k) / 2f
            val top = (size.height - art.height * k) / 2f
            fun at(i: Int) = Offset(left + art.x[i] * k, top + art.y[i] * k)
            fun between(p: Float) = Offset(left + art.xAt(p) * k, top + art.yAt(p) * k)

            // One path per stretch of one colour, so soft strokes do not pile up at every point.
            val runs = ArrayList<Run>()
            var i = 1
            while (i < art.size) {
                val from = i - 1
                val path = Path().apply { moveTo(at(from).x, at(from).y) }
                val colour = art.colour[i]
                while (i < art.size && art.colour[i] == colour) { path.lineTo(at(i).x, at(i).y); i++ }
                runs += Run(Color(colour), from, i - 1, path)
            }
            val wide = Stroke(line * 4.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val mid = Stroke(line * 2.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val thin = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)

            // The light around the line is one colour, the drive's most common one, so it stays smooth.
            val whole = Path().apply { moveTo(at(0).x, at(0).y); for (n in 1 until art.size) lineTo(at(n).x, at(n).y) }
            val main = Color(art.colour.toList().groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key)
            val halo = Run(main, 0, art.size - 1, whole)

            onDrawBehind {
                val end = (replay?.drawn ?: 1f) * (art.size - 1)
                fun pass(style: Stroke, alpha: Float, over: List<Run>) = over.forEach { run ->
                    when {
                        run.to <= end -> drawPath(run.path, run.colour, alpha, style)
                        run.from < end -> partial(run, end, ::between, style, alpha)
                    }
                }
                if (glow) { pass(wide, 0.10f, listOf(halo)); pass(mid, 0.20f, listOf(halo)) }
                pass(thin, 1f, runs)
                if (art.isRoute && replay != null && end >= 1f) {
                    drawCircle(Color.White, line * 0.95f, at(0))
                }
                val car = replay?.at ?: -1f
                val head = if (car >= 0f) car else if (end < art.size - 1) end else -1f
                if (head >= 0f) {
                    val p = between(head)
                    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.75f), Color(0xFFFFE9C8).copy(alpha = 0.22f), Color.Transparent), p, line * 7f), line * 7f, p)
                    drawCircle(Color.White, line * 1.25f, p)
                }
            }
        }
    )
}

private class Run(val colour: Color, val from: Int, val to: Int, val path: Path)

private fun DrawScope.partial(run: Run, end: Float, at: (Float) -> Offset, style: Stroke, alpha: Float) {
    val path = Path()
    var p = run.from.toFloat()
    path.moveTo(at(p).x, at(p).y)
    while (p < end) {
        p = min(end, p + 1f)
        path.lineTo(at(p).x, at(p).y)
    }
    drawPath(path, run.colour, alpha, style)
}
