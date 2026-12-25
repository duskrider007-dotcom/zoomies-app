package com.example.zoomies.roads

import com.example.zoomies.data.roads.RoadLimit
import com.example.zoomies.data.roads.RoadLimitTracker
import com.example.zoomies.data.roads.SpeedLimitMap
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.cos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoadLimitTest {

    private class Line(val kmh: Int, val flags: Int, vararg val points: Pair<Int, Int>)

    /** A map of one tile, 49.00-49.02 N 122.99-122.96 W; points are metres north and east of 49.01, -122.975. */
    private fun mapOf(vararg lines: Line): SpeedLimitMap {
        val body = ByteBuffer.allocate(4_000)
        for (line in lines) {
            body.put(line.kmh.toByte()).put(line.flags.toByte()).put(line.points.size.toByte())
            for ((north, east) in line.points) {
                body.putShort((1_000 + north / 1.10574).toInt().toShort())
                body.putShort((1_500 + east / (1.1132 * COS)).toInt().toShort())
            }
        }
        val start = 24
        val out = ByteBuffer.allocate(start + body.position())
        out.put("ZRD1".toByteArray()).putInt(20_261_223).putInt(1)
        out.putInt(50 * 20_000 + 567).putInt(start).putInt(start + body.position())
        out.put(body.array(), 0, body.position())
        return SpeedLimitMap(out.array())
    }

    private inner class Drive(map: SpeedLimitMap) {
        val tracker = RoadLimitTracker(map)
        var nowMs = 1_000L

        fun at(north: Double, east: Double, kmh: Float, heading: Float?): RoadLimit? {
            nowMs += 1_000L
            return tracker.update(nowMs, 49.01 + north / 110_574, -122.975 + east / (111_320 * COS), kmh, heading)
        }
    }

    private val street = Line(50, 0, -500 to 0, 500 to 0)

    @Test
    fun `finds the road and how far away it is`() {
        val map = mapOf(street, Line(30, 1, 100 to -300, 100 to 300))
        val near = map.roadsNear(49.01, -122.975 + 12 / (111_320 * COS), headingDeg = 10f)
        assertEquals(1, near.size)
        assertEquals(50, near[0].kmh)
        assertEquals(12f, near[0].distanceM, 1f)
        assertTrue(near[0].alignment > 0.95f)
        assertTrue(map.roadsNear(52.0, -122.975, null).isEmpty())
    }

    @Test
    fun `a road crossing under the car does not count`() {
        val drive = Drive(mapOf(street, Line(100, 0, 0 to -400, 0 to 400)))
        for (north in -60..60 step 12) assertEquals(RoadLimit(50, posted = true), drive.at(north.toDouble(), 5.0, 45f, 0f))
    }

    @Test
    fun `a new limit has to hold for a moment`() {
        val drive = Drive(mapOf(Line(50, 0, -500 to 0, 0 to 0), Line(80, 0, 0 to 0, 500 to 0)))
        assertEquals(50, drive.at(-30.0, 0.0, 60f, 0f)?.kmh)
        assertEquals(50, drive.at(20.0, 0.0, 60f, 0f)?.kmh)
        assertEquals(50, drive.at(37.0, 0.0, 60f, 0f)?.kmh)
        assertEquals(80, drive.at(54.0, 0.0, 60f, 0f)?.kmh)
    }

    @Test
    fun `at highway speed the frontage road next to it is not believed`() {
        val drive = Drive(mapOf(Line(100, 0, -500 to 0, 500 to 0), Line(50, 0, -500 to 25, 500 to 25)))
        for (north in -200..200 step 25) assertEquals(100, drive.at(north.toDouble(), 19.0, 92f, 0f)?.kmh)
    }

    @Test
    fun `an unsigned ramp keeps the last limit, a guess is not posted, and far from roads it is forgotten`() {
        val drive = Drive(mapOf(Line(100, 0, -500 to 0, 0 to 0), Line(0, 2, 0 to 0, 200 to 40), Line(50, 1, 200 to 40, 400 to 40)))
        assertEquals(100, drive.at(-30.0, 0.0, 80f, 0f)?.kmh)
        for (north in 20..180 step 20) assertEquals(100, drive.at(north.toDouble(), north / 5.0, 60f, 11f)?.kmh)
        repeat(4) { drive.at(230.0 + it * 15, 40.0, 50f, 0f) }
        assertEquals(RoadLimit(50, posted = false), drive.at(300.0, 40.0, 50f, 0f))
        assertEquals(50, drive.at(300.0, 300.0, 50f, 0f)?.kmh)
        repeat(16) { drive.at(300.0, 300.0, 50f, 0f) }
        assertNull(drive.at(300.0, 300.0, 50f, 0f))
    }

    @Test
    fun `the map in the app knows Highway 1, its slower stretch and a city street`() {
        val map = SpeedLimitMap(File("src/main/assets/${SpeedLimitMap.ASSET}").readBytes())
        fun limit(latitude: Double, longitude: Double, heading: Float, kmh: Float) =
            RoadLimitTracker(map).update(1_000L, latitude, longitude, kmh, heading)
        assertEquals(RoadLimit(100, posted = true), limit(49.133496, -122.076554, 41f, 92f)) // Abbotsford
        assertEquals(RoadLimit(90, posted = true), limit(49.255313, -122.978476, 142f, 88f)) // Burnaby
        assertEquals(RoadLimit(80, posted = true), limit(49.281902, -123.031743, 177f, 80f)) // Cassiar
        assertEquals(RoadLimit(50, posted = true), limit(49.246388, -123.067800, 305f, 50f)) // Kingsway
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a damaged map is refused`() {
        val good = File("src/main/assets/${SpeedLimitMap.ASSET}").readBytes()
        SpeedLimitMap(good.copyOf(good.size - 10))
    }

    private companion object {
        val COS = cos(Math.toRadians(49.01))
    }
}
