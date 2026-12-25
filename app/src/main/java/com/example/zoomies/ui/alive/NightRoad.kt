package com.example.zoomies.ui.alive

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What the road looks like at one instant. */
data class RoadScene(
    /** Metres rolled so far; moves the lane markings and reflectors. */
    val rolledM: Float = 0f,
    /** Road grade, percent. Far road lifts on a climb and drops on a descent. */
    val gradePercent: Float = 0f,
    /** The replayed drive this road belongs to, and how far along it the car is. Null: a straight road. */
    val track: DriveFilm? = null,
    val trackM: Float = 0f,
    /** Which way the car faces; the skyline goes round with it. Radians clockwise. */
    val headingRad: Float = 0f,
    /** 0-1: the lines fade away and back when the road changes to another one. */
    val roadShown: Float = 1f,
    /** Where the viewer looks, -1..1 each way: shifts far lights more than near ones. */
    val lookX: Float = 0f,
    val lookY: Float = 0f,
    /** 0 parking lights, 1 headlights. */
    val lights: Float = 0f,
    /** Glow along the horizon. */
    val glow: Int = 0xFFD0202E.toInt(),
    /** Slow clock for drifting glow and twinkle; hold it still to stop them. */
    val seconds: Float = 0f,
    /** Markings nearer than this are left out. */
    val nearestM: Float = 0f,
    val nearestPostM: Float = 0f,
    /** Strength of everything drawn on the road, 0-1. */
    val strength: Float = 1f
)

/**
 * Flat-road perspective, kept free of Android types so its limits can be tested. A place on the
 * road is how far along it ([y] and [x] take `z`, metres ahead) and how far to the side of the car's
 * own path. On a replayed drive the road ahead turns by exactly the angles that were driven.
 */
class RoadView(val width: Float, val height: Float, horizon: Float, private val scene: RoadScene) {
    private val below = height * (1f - horizon)
    val centreX = width / 2f
    val scale = width.coerceAtMost(height * 1.6f)
    private val focal = scale * 0.95f
    /** Camera height that brings the lane markings out through the lower corners on any screen shape. */
    private val cameraM = (LANE_EDGE_M * below / (width / 2f * 0.92f)).coerceIn(1.2f, 4.6f)
    val horizonY = height * horizon - scene.lookY * scale * 0.012f
    /** How far the skyline has moved over as the car turned. */
    val skylineX = -focal * scene.headingRad
    /** The road ahead every [DriveFilm.GRID_M] metres as right, forward and angle; null when straight. */
    private val bends: FloatArray? = scene.track?.let(::layOut)
    val curved: Boolean get() = bends != null

    fun x(sideM: Float, z: Float): Float {
        val right = if (bends == null) sideM else at(z, 0) + sideM * cos(at(z, 2))
        return centreX + focal * right / depth(sideM, z) - look(z)
    }
    fun y(sideM: Float, z: Float): Float = horizonY + focal * cameraM / depth(sideM, z) - lift(z)
    /** The same for something straight in front of the car, whatever the road does. */
    fun aheadX(sideM: Float, z: Float): Float = centreX + focal * sideM / z - look(z)
    fun aheadY(z: Float): Float = horizonY + focal * cameraM / z - lift(z)
    fun size(metres: Float, depth: Float): Float = focal * metres / depth

    /** Metres in front of the car, straight ahead, of a place on the road. */
    fun depth(sideM: Float, z: Float): Float = if (bends == null) z else at(z, 1) - sideM * sin(at(z, 2))

    /** False where the road has turned out of view or back towards the car. */
    fun inView(sideM: Float, z: Float): Boolean = bends == null || depth(sideM, z) > 1.2f && abs(at(z, 2)) < 1.75f

    private fun look(z: Float): Float = scene.lookX * scale * 0.03f * (0.4f + 0.6f * far(z))

    private fun at(z: Float, what: Int): Float {
        val table = bends!!
        val p = (z / DriveFilm.GRID_M).coerceIn(0f, (table.size / 3 - 1).toFloat())
        val i = p.toInt().coerceAtMost(table.size / 3 - 2)
        return table[i * 3 + what] + (table[i * 3 + 3 + what] - table[i * 3 + what]) * (p - i)
    }

    private fun layOut(track: DriveFilm): FloatArray {
        val facing = lookAt(track, scene.trackM)
        val step = DriveFilm.GRID_M
        val out = FloatArray(((FAR_M + 10f) / step).toInt() * 3)
        var right = 0f
        var forward = 0f
        for (i in 0 until out.size / 3) {
            out[i * 3] = right
            out[i * 3 + 1] = forward
            out[i * 3 + 2] = track.headingAt(scene.trackM + i * step) - facing
            val along = track.headingAt(scene.trackM + (i + 0.5f) * step) - facing
            right += sin(along) * step
            forward += cos(along) * step
        }
        return out
    }

    /** 0 right here, towards 1 at the far end. */
    private fun far(z: Float): Float = (z / FAR_M).coerceIn(0f, 1f).let { it * it }
    private fun lift(z: Float): Float = scene.gradePercent.coerceIn(-8f, 8f) / 8f * scale * 0.05f * far(z)

    /** How fast something [sideM] beside and [z] metres ahead of the car moves on screen, px/s. */
    fun pxPerS(sideM: Float, z: Float, roadKmh: Float): Float =
        focal * hypot(sideM, cameraM) / (z * z) * roadKmh / 3.6f

    /** The fastest thing on this road at [roadKmh] when [scene] leaves out what is too near. */
    fun fastestPxPerS(roadKmh: Float): Float = max(
        pxPerS(LANE_EDGE_M, max(scene.nearestM, 1.4f), roadKmh),
        pxPerS(FAR_POST_M, max(scene.nearestPostM, 4f), roadKmh)
    )

    companion object {
        const val FAR_M = 130f
        const val LANE_EDGE_M = 1.85f
        const val FAR_POST_M = 6.9f
        /** A driver looks a little way into a turn, not along the bonnet. */
        private const val LOOK_AHEAD_M = 4f

        /** Which way the view faces [metres] along a replayed drive. */
        fun lookAt(track: DriveFilm, metres: Float): Float = track.headingAt(metres + LOOK_AHEAD_M)
    }
}

/**
 * The world behind every page and behind the car screen: a two-lane road at night from the
 * driver's seat. Yellow centre line on the left, white edge line on the right, reflector posts,
 * town lights on the horizon. Reuses its paints; not thread-safe.
 */
class NightRoadPainter {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaded = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sprite = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val box = RectF()
    private val surfaceZ = FloatArray(80)
    private val filters = HashMap<Int, PorterDuffColorFilter>()

    private val spot: Bitmap by lazy {
        Bitmap.createBitmap(SPOT, SPOT, Bitmap.Config.ARGB_8888).also { bitmap ->
            val r = SPOT / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = RadialGradient(
                r, r, r, intArrayOf(-1, 0x8CFFFFFF.toInt(), 0x24FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.22f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            Canvas(bitmap).drawCircle(r, r, r, paint)
        }
    }

    private var groundKey = 0L
    private var sky: Shader? = null
    private var ground: Shader? = null

    fun draw(canvas: Canvas, width: Int, height: Int, horizon: Float, scene: RoadScene) {
        if (width <= 0 || height <= 0) return
        val view = RoadView(width.toFloat(), height.toFloat(), horizon, scene)
        val w = width.toFloat()
        val h = height.toFloat()
        prepareGradients(width, height, view.horizonY)

        shaded.shader = sky
        canvas.drawRect(0f, 0f, w, view.horizonY + 1f, shaded)
        drawSkyGlow(canvas, view, scene)
        shaded.shader = ground
        canvas.drawRect(0f, view.horizonY, w, h, shaded)

        drawTreeline(canvas, view, scene)
        // The horizon's glow lies on the damp road: a wide band close to it, a streak towards the car.
        val below = h - view.horizonY
        glow(canvas, scene.glow, 0.30f, view.centreX, view.horizonY + 1f, w * 0.62f, h * 0.07f)
        glow(canvas, scene.glow, 0.20f, view.aheadX(0f, RoadView.FAR_M) * 0.6f + view.centreX * 0.4f, view.horizonY + below * 0.05f, w * 0.20f, below * 0.42f)
        drawTownLights(canvas, view, scene)
        // Its edge needs the edge line on it; without the near lines it would be a stray seam.
        if (scene.nearestM <= 0f) drawSurface(canvas, view, scene)
        drawHeadlights(canvas, view, scene)
        drawMarkings(canvas, view, scene)
        drawReflectors(canvas, view, scene)
    }

    private fun prepareGradients(width: Int, height: Int, horizonY: Float) {
        val key = width.toLong() shl 40 or (height.toLong() shl 20) or horizonY.toLong()
        if (key == groundKey) return
        groundKey = key
        sky = LinearGradient(
            0f, 0f, 0f, horizonY,
            intArrayOf(0xFF08090B.toInt(), 0xFF0C0E10.toInt(), 0xFF17181C.toInt()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        ground = LinearGradient(
            0f, horizonY, 0f, height.toFloat(),
            intArrayOf(FAR_GROUND, 0xFF101215.toInt(), 0xFF0C0D0F.toInt()),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
    }

    private fun drawSkyGlow(canvas: Canvas, view: RoadView, scene: RoadScene) {
        val w = view.width
        val drift = scene.seconds
        val farX = view.aheadX(0f, RoadView.FAR_M)
        // Two wide, slow pools of colour above the road, then the bright line of the horizon itself.
        glow(
            canvas, scene.glow, 0.17f,
            w * (0.24f + 0.10f * sin(drift * 0.11f)), view.horizonY * (0.62f + 0.05f * sin(drift * 0.07f)),
            w * 0.72f, view.horizonY * 0.52f
        )
        glow(
            canvas, COOL, 0.10f,
            w * (0.84f + 0.08f * sin(drift * 0.09f + 2f)), view.horizonY * 0.42f,
            w * 0.62f, view.horizonY * 0.5f
        )
        glow(canvas, scene.glow, 0.46f, farX, view.horizonY, w * 0.80f, view.horizonY * 0.24f)
        glow(canvas, WARM, 0.26f, farX, view.horizonY, w * 0.30f, view.horizonY * 0.07f)
    }

    /** Low trees and roofs, so the horizon is a place and not a ruled line. */
    private fun drawTreeline(canvas: Canvas, view: RoadView, scene: RoadScene) {
        val unit = view.scale / 400f
        val step = unit * 5f
        val shift = (view.aheadX(0f, RoadView.FAR_M) - view.centreX) * 0.8f + view.skylineX
        val first = floor(-shift / step).toInt() - 1
        val last = first + (view.width / step).toInt() + 3
        path.rewind()
        path.moveTo(first * step + shift, view.horizonY + 2f)
        for (i in first..last) {
            val tall = 1.6f + 6f * hash(i.floorDiv(5) * 7 + 200) * (0.35f + 0.65f * hash(i + 500))
            path.lineTo(i * step + shift, view.horizonY - unit * tall)
        }
        path.lineTo(last * step + shift, view.horizonY + 2f)
        path.close()
        fill.color = FAR_GROUND
        canvas.drawPath(path, fill)
    }

    private fun drawSurface(canvas: Canvas, view: RoadView, scene: RoadScene) {
        // On a bend only as far as both edges are in view.
        var count = 0
        var z = 1.5f
        while (z < RoadView.FAR_M && EDGE_LINES.all { view.inView(it, z) }) { surfaceZ[count++] = z; z = next(view, z, 1.25f) }
        if (count < 2) return
        path.rewind()
        for (i in 0 until count) {
            val x = view.x(EDGE_LINES[1], surfaceZ[i])
            val y = view.y(EDGE_LINES[1], surfaceZ[i])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        for (i in count - 1 downTo 0) path.lineTo(view.x(EDGE_LINES[0], surfaceZ[i]), view.y(EDGE_LINES[0], surfaceZ[i]))
        path.close()
        fill.color = 0xFFFFFFFF.toInt()
        fill.alpha = (6 * scene.roadShown).toInt()
        canvas.drawPath(path, fill)
    }

    /** The next place along the road to draw to: further apart with distance, but close enough to round a bend. */
    private fun next(view: RoadView, z: Float, grow: Float): Float = if (view.curved) min(z * grow, z + 3f) else z * grow

    private fun drawTownLights(canvas: Canvas, view: RoadView, scene: RoadScene) {
        val unit = view.scale / 400f
        val shift = view.aheadX(0f, RoadView.FAR_M) - view.centreX
        // One stretch of town fills the view; turning brings the next ones in from the side.
        val stretch = view.width * 1.2f
        val home = -view.skylineX / stretch
        for (part in ceil(home - 0.98f).toInt()..floor(home + 0.98f).toInt()) {
            drawTown(canvas, view, scene, unit, shift, part * TOWN_LIGHTS, part * stretch + view.skylineX)
        }
    }

    private fun drawTown(canvas: Canvas, view: RoadView, scene: RoadScene, unit: Float, shift: Float, from: Int, left: Float) {
        for (i in from until from + TOWN_LIGHTS) {
            val a = hash(i * 3)
            val b = hash(i * 3 + 1)
            val c = hash(i * 3 + 2)
            val x = left + view.width * (a * 1.2f - 0.1f) + shift * (0.7f + 0.3f * b)
            val y = view.horizonY - unit * (1.5f + 11f * b * b)
            val twinkle = 0.85f + 0.15f * sin(scene.seconds * (0.5f + c) + i)
            val colour = if (c < 0.55f) WARM else if (c < 0.82f) 0xFFE9EEF5.toInt() else scene.glow
            val r = unit * (1.6f + 4.2f * c * b)
            glow(canvas, colour, (0.20f + 0.42f * a) * twinkle, x, y, r, r)
        }
    }

    private fun drawHeadlights(canvas: Canvas, view: RoadView, scene: RoadScene) {
        if (scene.lights <= 0.01f) return
        val y = view.aheadY(16f)
        glow(canvas, HEADLIGHT, 0.15f * scene.lights, view.aheadX(0.2f, 16f), y, view.width * 0.60f, (view.height - view.horizonY) * 0.40f)
        glow(canvas, HEADLIGHT, 0.10f * scene.lights, view.aheadX(0.4f, 34f), view.aheadY(34f), view.width * 0.26f, (view.height - view.horizonY) * 0.10f)
    }

    /** How well the lights (or, parked, the glow of the sky) show something [z] metres ahead. */
    private fun lit(z: Float, scene: RoadScene, nearest: Float = scene.nearestM): Float {
        val near = if (nearest <= 0f) 1f else ((z - nearest) / (nearest * 0.6f)).coerceIn(0f, 1f)
        return exp(-z / 46f) * (0.34f + 0.66f * scene.lights) * near * scene.strength * scene.roadShown
    }

    private fun drawMarkings(canvas: Canvas, view: RoadView, scene: RoadScene) {
        // Edge lines: solid, in short pieces so they follow bends and fade with distance.
        for (side in EDGE_LINES) {
            var z = max(1.6f, scene.nearestM)
            while (z < 110f) {
                val z2 = next(view, z, 1.22f)
                strip(canvas, view, side, 0.07f, z, z2, EDGE_WHITE, 0.62f * lit(z, scene))
                z = z2
            }
        }
        // Centre line: 3 m dashes every 9 m, rolling towards the car.
        var z = 9f - scene.rolledM.mod(9f)
        while (z < 120f) {
            val from = max(z, max(1.4f, scene.nearestM))
            if (z + 3f > from) strip(canvas, view, -RoadView.LANE_EDGE_M, 0.075f, from, z + 3f, CENTRE_YELLOW, 0.95f * lit(from, scene))
            z += 9f
        }
    }

    private fun strip(canvas: Canvas, view: RoadView, side: Float, half: Float, z1: Float, z2: Float, colour: Int, alpha: Float) {
        if (alpha < 0.01f || !view.inView(side, z1) || !view.inView(side, z2)) return
        path.rewind()
        path.moveTo(view.x(side - half, z1), view.y(side - half, z1))
        path.lineTo(view.x(side + half, z1), view.y(side + half, z1))
        path.lineTo(view.x(side + half, z2), view.y(side + half, z2))
        path.lineTo(view.x(side - half, z2), view.y(side - half, z2))
        path.close()
        fill.color = colour
        fill.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        canvas.drawPath(path, fill)
    }

    private fun drawReflectors(canvas: Canvas, view: RoadView, scene: RoadScene) {
        var z = 27f - scene.rolledM.mod(27f)
        while (z < 135f) {
            if (z > max(4f, scene.nearestPostM)) {
                val alpha = (lit(z, scene, scene.nearestPostM) * 1.5f).coerceAtMost(0.9f)
                post(canvas, view, 3.6f, z, EDGE_WHITE, alpha)
                post(canvas, view, -RoadView.FAR_POST_M, z, WARM, alpha * 0.8f)
            }
            z += 27f
        }
    }

    private fun post(canvas: Canvas, view: RoadView, side: Float, z: Float, colour: Int, alpha: Float) {
        val depth = view.depth(side, z)
        if (depth < 3f || !view.inView(side, z)) return
        val r = view.size(0.16f, depth) + view.scale / 260f
        glow(canvas, colour, alpha, view.x(side, z), view.y(side, z) - view.size(0.75f, depth), r, r)
    }

    private fun glow(canvas: Canvas, colour: Int, alpha: Float, x: Float, y: Float, rx: Float, ry: Float) {
        if (alpha < 0.004f) return
        if (filters.size > 24) filters.clear()
        sprite.colorFilter = filters.getOrPut(colour) { PorterDuffColorFilter(colour or 0xFF000000.toInt(), PorterDuff.Mode.SRC_IN) }
        sprite.alpha = (min(1f, alpha) * 255).toInt()
        box.set(x - rx, y - ry, x + rx, y + ry)
        canvas.drawBitmap(spot, null, box, sprite)
    }

    private fun hash(i: Int): Float {
        val s = sin(i * 12.9898 + 4.1) * 43758.5453
        return (s - floor(s)).toFloat()
    }

    private companion object {
        const val SPOT = 128
        const val TOWN_LIGHTS = 30
        const val WARM = 0xFFFFC98A.toInt()
        const val COOL = 0xFF5A6E8C.toInt()
        const val HEADLIGHT = 0xFFFFF1DC.toInt()
        const val FAR_GROUND = 0xFF0A0B0D.toInt()
        const val EDGE_WHITE = 0xFFF2F3F5.toInt()
        const val CENTRE_YELLOW = 0xFFF2BE4A.toInt()
        val EDGE_LINES = floatArrayOf(RoadView.LANE_EDGE_M, -5.4f)
    }
}
