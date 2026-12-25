package com.example.zoomies.ui.alive

import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.ui.screens.trips.FuelBand
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/**
 * A drive as a picture: its real route, coloured by fuel use, small enough for a list row.
 * Coordinates run 0-1 on the longer side. A drive without GPS becomes its speed over time instead.
 */
class RouteArt(
    val x: FloatArray,
    val y: FloatArray,
    /** Colour of the stretch that ends at each point. */
    val colour: IntArray,
    val speedKmh: FloatArray,
    /** Seconds since the start, stops included. */
    val atS: FloatArray,
    val width: Float,
    val height: Float,
    val isRoute: Boolean
) {
    val size: Int get() = x.size
    val seconds: Float get() = atS.lastOrNull() ?: 0f

    /** Where the car was at [s] seconds: point index plus a fraction towards the next. */
    fun positionAt(s: Float): Float {
        if (size < 2) return 0f
        var i = atS.binarySearch(s)
        if (i >= 0) return i.toFloat()
        i = (-i - 2).coerceIn(0, size - 2)
        val span = atS[i + 1] - atS[i]
        return i + if (span <= 0f) 0f else ((s - atS[i]) / span).coerceIn(0f, 1f)
    }

    fun xAt(position: Float): Float = lerp(x, position)
    fun yAt(position: Float): Float = lerp(y, position)
    fun speedAt(position: Float): Float = lerp(speedKmh, position)

    /** What the stretch at [position] does to the glow on the horizon. */
    fun glowAt(position: Float): Int = when (colour[position.toInt().coerceIn(0, size - 1)]) {
        CUT, COAST -> WorldGlow.GLIDE
        EXCELLENT, GOOD -> WorldGlow.GOOD
        else -> WorldGlow.RED
    }

    private fun lerp(v: FloatArray, position: Float): Float {
        val i = position.toInt().coerceIn(0, v.size - 1)
        val j = (i + 1).coerceAtMost(v.size - 1)
        return v[i] + (v[j] - v[i]) * (position - i).coerceIn(0f, 1f)
    }

    fun write(out: DataOutputStream) {
        out.writeInt(VERSION)
        out.writeInt(size)
        out.writeFloat(width)
        out.writeFloat(height)
        out.writeBoolean(isRoute)
        for (i in 0 until size) {
            out.writeFloat(x[i]); out.writeFloat(y[i]); out.writeInt(colour[i])
            out.writeFloat(speedKmh[i]); out.writeFloat(atS[i])
        }
    }

    companion object {
        private const val VERSION = 2
        const val MAX_POINTS = 180
        /** Shorter than this across, a "route" is GPS wander in a parking spot. */
        private const val MIN_EXTENT_M = 80.0
        private const val M_PER_DEG = 111_320.0
        private const val CUT = 0xFF4F9BFF.toInt()
        private const val COAST = 0xFF7CC4EA.toInt()
        private const val EXCELLENT = 0xFF35D08A.toInt()
        private const val GOOD = 0xFF8ED65A.toInt()

        fun read(input: DataInputStream): RouteArt? {
            if (input.readInt() != VERSION) return null
            val n = input.readInt()
            if (n !in 2..MAX_POINTS + 1) return null
            val width = input.readFloat()
            val height = input.readFloat()
            val isRoute = input.readBoolean()
            val art = RouteArt(FloatArray(n), FloatArray(n), IntArray(n), FloatArray(n), FloatArray(n), width, height, isRoute)
            for (i in 0 until n) {
                art.x[i] = input.readFloat(); art.y[i] = input.readFloat(); art.colour[i] = input.readInt()
                art.speedKmh[i] = input.readFloat(); art.atS[i] = input.readFloat()
            }
            return art
        }

        /** Null when there is too little to draw. */
        fun of(points: List<TripPoint>): RouteArt? = route(points) ?: speedOverTime(points)

        private fun route(points: List<TripPoint>): RouteArt? {
            val fixes = points.filter { it.latitude != null && it.longitude != null }
            if (fixes.size < 8) return null
            val lat0 = fixes[0].latitude!!
            val lon0 = fixes[0].longitude!!
            val eastM = M_PER_DEG * cos(Math.toRadians(lat0))
            val east = DoubleArray(fixes.size) { (fixes[it].longitude!! - lon0) * eastM }
            val south = DoubleArray(fixes.size) { (lat0 - fixes[it].latitude!!) * M_PER_DEG }
            val wide = east.max() - east.min()
            val tall = south.max() - south.min()
            val extent = max(wide, tall)
            if (extent < MIN_EXTENT_M) return null
            val along = DoubleArray(fixes.size)
            for (i in 1 until fixes.size) along[i] = along[i - 1] + hypot(east[i] - east[i - 1], south[i] - south[i - 1])
            val keep = evenly(along)
            return build(fixes, keep, { ((east[it] - east.min()) / extent).toFloat() }, { ((south[it] - south.min()) / extent).toFloat() },
                (wide / extent).toFloat(), (tall / extent).toFloat(), isRoute = true)
        }

        private fun speedOverTime(points: List<TripPoint>): RouteArt? {
            val moving = points.filter { !it.obdStale }
            val top = moving.maxOfOrNull { it.speedKmh } ?: return null
            val span = moving.last().timestamp - moving.first().timestamp
            if (moving.size < 8 || top < 10f || span <= 0L) return null
            val start = moving.first().timestamp
            val keep = evenly(DoubleArray(moving.size) { (moving[it].timestamp - start).toDouble() })
            return build(moving, keep, { ((moving[it].timestamp - start).toDouble() / span).toFloat() },
                { 0.42f * (1f - moving[it].speedKmh / top) }, 1f, 0.42f, isRoute = false)
        }

        /** Indices spread evenly over a rising measure, first and last included. */
        private fun evenly(along: DoubleArray): IntArray {
            val total = along.last()
            val picks = LinkedHashSet<Int>()
            var i = 0
            for (k in 0 until MAX_POINTS) {
                val want = total * k / (MAX_POINTS - 1)
                while (i < along.size - 1 && along[i] < want) i++
                picks += i
            }
            picks += along.size - 1
            return picks.toIntArray()
        }

        private fun build(
            points: List<TripPoint>, keep: IntArray, x: (Int) -> Float, y: (Int) -> Float,
            width: Float, height: Float, isRoute: Boolean
        ): RouteArt {
            val start = points.first().timestamp
            val raw = Array(keep.size) { k ->
                // The band most of the stretch was driven in, not whatever its last sample happened to be.
                val stretch = if (k == 0) keep[0]..keep[0] else (keep[k - 1] + 1)..keep[k]
                commonest(stretch.map { FuelBand.classify(points[it]) })
            }
            return RouteArt(
                FloatArray(keep.size) { x(keep[it]) }, FloatArray(keep.size) { y(keep[it]) },
                // Neighbours decide together: this is a picture of the drive, the map has the detail.
                IntArray(keep.size) { k -> trailColour(commonest((k - 4..k + 4).mapNotNull(raw::getOrNull))) },
                FloatArray(keep.size) { points[keep[it]].speedKmh },
                FloatArray(keep.size) { (points[keep[it]].timestamp - start) / 1000f },
                width, height, isRoute
            )
        }

        private fun commonest(bands: List<FuelBand>): FuelBand =
            bands.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: FuelBand.NO_DATA

        /** The map's bands, lifted so they glow on black. Red stays out: here it means "yours", not "bad". */
        private fun trailColour(band: FuelBand): Int = when (band) {
            FuelBand.NO_DATA, FuelBand.IDLE -> 0xFF7F8790.toInt()
            FuelBand.FUEL_CUT -> CUT
            FuelBand.COASTING -> COAST
            FuelBand.EXCELLENT -> EXCELLENT
            FuelBand.GOOD -> GOOD
            FuelBand.FAIR -> 0xFFF2C94C.toInt()
            FuelBand.HEAVY -> 0xFFF79A3E.toInt()
            FuelBand.VERY_HEAVY -> 0xFFF2703A.toInt()
        }
    }
}
