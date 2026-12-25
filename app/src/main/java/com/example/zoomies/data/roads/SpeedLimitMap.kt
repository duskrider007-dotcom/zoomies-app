package com.example.zoomies.data.roads

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * BC's roads and their speed limits, from OpenStreetMap, carried inside the app: it works without
 * signal and the car's position never leaves the phone. `tools/speed_limits/build_road_limits.py`
 * makes the file and describes its format.
 */
class SpeedLimitMap(bytes: ByteArray) {

    /** A stretch of road close to the car. */
    class Road(
        /** 0 when the map does not know. */
        val kmh: Int,
        val guessed: Boolean,
        val distanceM: Float,
        /** 1 when it runs the way the car is heading (either direction), 0 when it crosses. */
        val alignment: Float
    )

    private val data: ByteBuffer = ByteBuffer.wrap(bytes)
    private val tiles: Int

    init {
        require(bytes.size >= 16 && String(bytes, 0, 4, Charsets.US_ASCII) == "ZRD1") { "Not a road map" }
        tiles = data.getInt(8)
        require(tiles >= 0 && data.getInt(INDEX_START + tiles * 8) == bytes.size) { "Road map is cut short" }
    }

    /** Every road within [withinM] of this position; empty outside the map. */
    fun roadsNear(latitude: Double, longitude: Double, headingDeg: Float?, withinM: Float = 35f): List<Road> {
        val metresPerUnitNorth = 110_574 * UNIT
        val metresPerUnitEast = 111_320 * cos(Math.toRadians(latitude)) * UNIT
        val heading = headingDeg?.let { Math.toRadians(it.toDouble()) }
        val marginNorth = withinM / 110_574
        val marginEast = withinM / (111_320 * cos(Math.toRadians(latitude)))
        val found = ArrayList<Road>()
        for (row in floor((latitude - marginNorth - LAT0) / DLAT).toInt()..floor((latitude + marginNorth - LAT0) / DLAT).toInt()) {
            for (col in floor((longitude - marginEast - LON0) / DLON).toInt()..floor((longitude + marginEast - LON0) / DLON).toInt()) {
                val tile = tileIndex(row * 20_000 + col)
                if (tile < 0) continue
                val carNorth = (latitude - LAT0 - row * DLAT) / UNIT
                val carEast = (longitude - LON0 - col * DLON) / UNIT
                var at = data.getInt(INDEX_START + tile * 8 + 4)
                val end = data.getInt(INDEX_START + tile * 8 + if (tile == tiles - 1) 8 else 12)
                while (at < end) {
                    val limit = data.get(at).toInt() and 0xFF
                    val flags = data.get(at + 1).toInt()
                    val points = data.get(at + 2).toInt() and 0xFF
                    at += 3
                    var nearest = Double.MAX_VALUE
                    var alignment = 1.0
                    var north = 0.0
                    var east = 0.0
                    for (i in 0 until points) {
                        val nextNorth = (data.getShort(at) - carNorth) * metresPerUnitNorth
                        val nextEast = (data.getShort(at + 2) - carEast) * metresPerUnitEast
                        at += 4
                        if (i > 0) {
                            val dn = nextNorth - north
                            val de = nextEast - east
                            val length = hypot(dn, de)
                            if (length > 0.0) {
                                val along = (-(north * dn + east * de) / (length * length)).coerceIn(0.0, 1.0)
                                val distance = hypot(north + along * dn, east + along * de)
                                if (distance < nearest) {
                                    nearest = distance
                                    if (heading != null) alignment = abs(dn * cos(heading) + de * sin(heading)) / length
                                }
                            }
                        }
                        north = nextNorth
                        east = nextEast
                    }
                    if (nearest <= withinM) {
                        found += Road(limit, flags and 1 != 0, nearest.toFloat(), alignment.toFloat())
                    }
                }
            }
        }
        return found
    }

    private fun tileIndex(key: Int): Int {
        var low = 0
        var high = tiles - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val here = data.getInt(INDEX_START + middle * 8)
            when {
                here < key -> low = middle + 1
                here > key -> high = middle - 1
                else -> return middle
            }
        }
        return -1
    }

    companion object {
        const val ASSET = "roads/bc.bin"
        private const val INDEX_START = 12
        private const val LAT0 = 48.0
        private const val LON0 = -140.0
        private const val DLAT = 0.02
        private const val DLON = 0.03
        private const val UNIT = 1e-5
    }
}
