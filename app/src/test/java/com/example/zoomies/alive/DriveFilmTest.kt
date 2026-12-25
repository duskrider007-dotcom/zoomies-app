package com.example.zoomies.alive

import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.ui.alive.DriveFilm
import com.example.zoomies.ui.alive.RoadScene
import com.example.zoomies.ui.alive.RoadView
import com.example.zoomies.ui.alive.RouteArt
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveFilmTest {

    /** A made-up car on a flat map, logged the way the app logs a drive: every 1.25 s, with late readings. */
    class MadeUpDrive(private val gpsErrorM: Double = 1.2) {
        private class Moment(val s: Float, val east: Double, val north: Double, val headingDeg: Float, val speedMs: Float)
        private val moments = ArrayList<Moment>()
        private var s = 0f
        private var east = 0.0
        private var north = 0.0
        private var heading = 0f
        private var speed = 0f
        val seconds get() = s

        /** Drives [forS] seconds, changing speed evenly to [toKmh] and turning evenly by [turnDeg] (right is positive). */
        fun go(forS: Float, toKmh: Float, turnDeg: Float = 0f): MadeUpDrive {
            val steps = (forS / DT).toInt()
            val from = speed
            repeat(steps) { i ->
                speed = from + (toKmh / 3.6f - from) * (i + 1) / steps
                heading += turnDeg / steps
                val angle = heading * PI / 180
                east += sin(angle) * speed * DT
                north += cos(angle) * speed * DT
                s += DT
                moments += Moment(s, east, north, heading, abs(speed))
            }
            return this
        }

        private fun at(second: Float) = moments[(second / DT).toInt().coerceIn(0, moments.size - 1)]
        fun speedKmhAt(second: Float) = at(second).speedMs * 3.6f

        fun points(): List<TripPoint> = (0..(s / 1.25f).toInt()).map { i ->
            val row = i * 1.25f
            val seen = at(row - 0.5f)
            // Fixes are off by a metre or so, as in the real logs.
            val east = seen.east + gpsErrorM * sin(i * 2.4)
            val north = seen.north + gpsErrorM * cos(i * 1.7)
            TripPoint(
                timestamp = 1_700_000_000_000L + (row * 1000).toLong(),
                latitude = 49.0 + north / 111_320.0,
                longitude = -122.0 + east / (111_320.0 * cos(Math.toRadians(49.0))),
                speedKmh = Math.round(at(row - 0.65f).speedMs * 3.6f).toFloat(),
                isDfcoActive = false, gpsAgeMs = 500, obdAgeMs = 650
            )
        }

        fun film(): DriveFilm = points().let { DriveFilm.of(it, RouteArt.of(it)!!)!! }

        private companion object { const val DT = 0.05f }
    }

    private fun town(gpsErrorM: Double = 1.2) = MadeUpDrive(gpsErrorM)
        .go(10f, 0f).go(9f, 50f).go(20f, 50f)
        .go(6f, 20f).go(3f, 20f, turnDeg = 90f).go(9f, 60f) // a right turn at a corner
        .go(40f, 60f).go(10f, 60f, turnDeg = -45f).go(20f, 60f) // a long bend to the left
        .go(8f, 0f).go(45f, 0f).go(9f, 50f).go(15f, 50f) // a red light
        .go(6f, 18f).go(4f, 18f, turnDeg = -90f).go(8f, 50f).go(15f, 50f).go(8f, 0f).go(6f, 0f)

    private fun DriveFilm.momentOf(driveS: Float): Float {
        var s = 0f
        while (s < seconds && driveSecondsAt(s) < driveS) s += 0.05f
        return s
    }

    private fun DriveFilm.headingDegAt(driveS: Float) = headingAt(metresAt(momentOf(driveS))) * 180f / PI.toFloat()

    @Test
    fun `every turn has the angle that was driven`() {
        val film = town().film()
        assertEquals("corner to the right", 90f, film.headingDegAt(60f) - film.headingDegAt(38f), 3f)
        assertEquals("long bend to the left", -45f, film.headingDegAt(120f) - film.headingDegAt(92f), 3f)
        assertEquals("corner to the left", -90f, film.headingDegAt(222f) - film.headingDegAt(196f), 3f)
    }

    @Test
    fun `the road has the speed the car had at that moment`() {
        val drive = town()
        val film = drive.film()
        var s = 1f
        while (s < film.seconds - 1f) {
            assertEquals("film second $s", drive.speedKmhAt(film.driveSecondsAt(s)), film.speedKmhAt(s), 5f)
            s += 0.1f
        }
        assertEquals(0f, film.speedKmhAt(0f), 0f)
        assertEquals(0f, film.speedKmhAt(film.seconds), 0f)
        assertTrue("shorter than the drive", film.seconds < drive.seconds * 0.7f)
    }

    @Test
    fun `nothing swings or lurches`() {
        val film = town().film()
        val dt = 1f / 60f
        var s = 0f
        while (s + dt <= film.seconds) {
            val pull = (film.speedKmhAt(s + dt) - film.speedKmhAt(s)) / 3.6f / dt
            assertTrue("pull $pull at $s", abs(pull) <= DriveFilm.MAX_PULL_MS2 * 1.2f)
            val turn = (RoadView.lookAt(film, film.metresAt(s + dt)) - RoadView.lookAt(film, film.metresAt(s))) / dt
            assertTrue("turn $turn at $s", abs(turn) <= DriveFilm.MAX_TURN_RAD_S * 1.25f)
            // The road under the car moves by its speed and nothing else.
            assertEquals(film.speedKmhAt(s + dt / 2) / 3.6f * dt, film.metresAt(s + dt) - film.metresAt(s), 0.003f)
            s += dt
        }
    }

    @Test
    fun `a red light passes in seconds`() {
        val film = town().film()
        assertTrue(film.momentOf(178f) - film.momentOf(136f) < 6f)
    }

    @Test
    fun `a U-turn turns the view all the way round`() {
        val film = MadeUpDrive().go(6f, 0f).go(8f, 45f).go(15f, 45f).go(8f, 0f).go(3f, 0f)
            .go(2f, 12f).go(5f, 12f, turnDeg = 180f).go(8f, 45f).go(15f, 45f).go(8f, 0f).go(4f, 0f).film()
        assertEquals(180f, film.headingDegAt(63f) - film.headingDegAt(22f), 5f)
    }

    @Test
    fun `a log that starts on the move still pulls away from rest`() {
        val points = town().points().drop(24) // the first 30 seconds are missing
        val film = DriveFilm.of(points, RouteArt.of(points)!!)!!
        assertEquals(0f, film.speedKmhAt(0f), 0f)
        val moving = generateSequence(0f) { it + 0.1f }.first { film.speedKmhAt(it) > 48f }
        assertTrue("$moving", moving < 9f && film.driveSecondsAt(moving) < 3f)
    }

    @Test
    fun `backing out of a spot does not spin the view`() {
        val film = MadeUpDrive().go(6f, 0f).go(3f, -7f).go(5f, -7f).go(2f, 0f).go(5f, 0f)
            .go(9f, 50f).go(20f, 50f).go(9f, 0f).go(4f, 0f).film()
        val first = film.headingAt(0f)
        var m = 0f
        while (m < film.lengthM) {
            assertEquals("at $m m", 0f, film.headingAt(m) - first, 0.45f)
            m += 2f
        }
    }

    @Test
    fun `a film survives being kept`() {
        val film = town().film()
        val bytes = ByteArrayOutputStream().also { film.write(DataOutputStream(it)) }.toByteArray()
        val back = DriveFilm.read(DataInputStream(ByteArrayInputStream(bytes)))
        assertNotNull(back)
        assertEquals(film.seconds, back!!.seconds, 0f)
        assertEquals(film.speedKmhAt(30f), back.speedKmhAt(30f), 0f)
        assertEquals(film.headingAt(300f), back.headingAt(300f), 0f)
        assertEquals(20f, film.secondsAtMetres(film.metresAt(20f)), 0.01f)
    }

    @Test
    fun `a corner leads out of view on its own side, a straight road looks like any other`() {
        val film = town(gpsErrorM = 0.0).film()
        fun view(m: Float) = RoadView(1080f, 2400f, 0.42f, RoadScene(track = film, trackM = m))
        val plain = RoadView(1080f, 2400f, 0.42f, RoadScene())
        val straight = MadeUpDrive(gpsErrorM = 0.0).go(4f, 0f).go(9f, 50f).go(200f, 50f).go(9f, 0f).go(4f, 0f).film()
        assertTrue(straight.isStraightFrom(20f))
        val road = RoadView(1080f, 2400f, 0.42f, RoadScene(track = straight, trackM = 20f))
        for (z in listOf(2f, 10f, 40f, 120f)) assertEquals(plain.x(1.85f, z), road.x(1.85f, z), 1f)

        val corner = film.metresAt(film.momentOf(46.5f)) - 25f
        assertTrue(!film.isStraightFrom(corner))
        assertTrue("right turn", view(corner).x(0f, 34f) > plain.centreX + 100f)
        assertTrue("the next street is not on top of this one", !view(corner).inView(0f, 90f) || view(corner).x(0f, 90f) > 1080f)
        val left = film.metresAt(film.momentOf(210f)) - 25f
        assertTrue("left turn", view(left).x(0f, 34f) < plain.centreX - 100f)
    }
}
