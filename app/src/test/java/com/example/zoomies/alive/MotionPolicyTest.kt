package com.example.zoomies.alive

import androidx.compose.ui.graphics.toArgb
import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachDanger
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.theme.SignalDanger
import com.example.zoomies.ui.alive.MotionLevel
import com.example.zoomies.ui.alive.MotionPolicy
import com.example.zoomies.ui.alive.NightWorldState
import com.example.zoomies.ui.alive.RoadScene
import com.example.zoomies.ui.alive.RoadView
import com.example.zoomies.ui.alive.WorldAim
import com.example.zoomies.ui.alive.WorldGlow
import com.example.zoomies.ui.alive.WorldMath
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionPolicyTest {
    private val film = DriveFilmTest.MadeUpDrive()
        .go(4f, 0f).go(9f, 60f).go(10f, 60f).go(5f, 20f).go(3f, 20f, turnDeg = 90f).go(9f, 60f).go(10f, 60f).go(8f, 0f).go(4f, 0f)
        .film()
    /** Metres of film where the road ahead bends most. */
    private val corner = generateSequence(0f) { it + 2f }.takeWhile { it < film.lengthM }
        .maxByOrNull { abs(film.headingAt(it + 15f) - film.headingAt(it - 5f)) }!!

    @Test
    fun `driving is calm, and a red light is still driving`() {
        val policy = MotionPolicy()
        assertEquals(MotionLevel.FULL, policy.level(1_000L, null, allowed = true))
        assertEquals(MotionLevel.FULL, policy.level(2_000L, 0f, allowed = true))
        assertEquals(MotionLevel.CALM, policy.level(3_000L, 5f, allowed = true))
        assertEquals(MotionLevel.CALM, policy.level(93_000L, 0f, allowed = true))
        // The adapter dropping out mid-drive must not wake the screen up either.
        assertEquals(MotionLevel.CALM, policy.level(100_000L, null, allowed = true))
        assertEquals(MotionLevel.FULL, policy.level(3_000L + MotionPolicy.STAYS_CALM_MS, 0f, allowed = true))
    }

    @Test
    fun `turned off means still at any speed`() {
        val policy = MotionPolicy()
        assertEquals(MotionLevel.STILL, policy.level(1_000L, 90f, allowed = false))
        assertEquals(0f, MotionPolicy.roadKmh(MotionLevel.STILL, 90f), 0f)
    }

    @Test
    fun `nothing in the background moves fast while driving`() {
        val screens = listOf(800f to 480f, 1280f to 720f, 1920f to 720f, 442f to 342f, 480f to 800f, 1116f to 2480f, 2480f to 1116f)
        for ((w, h) in screens) for (horizon in listOf(0.30f, 0.42f, 0.60f)) {
            // Straight from parked, headlights on, to 120 km/h and back to a red light.
            // with a replay caught in the middle of a corner.
            var scene = RoadScene(track = film, trackM = corner)
            var shown = 100f // the road may have been rolling fast in a replay
            for (second in 0 until 40) for (frame in 0 until 16) {
                val aim = WorldAim(speedKmh = if (second < 30) 120f else 0f, gradePercent = if (second % 10 < 5) 7f else -7f, track = film, trackM = corner + second, lights = 1f)
                val before = scene
                val (next, kmh) = WorldMath.advance(scene, aim, MotionLevel.CALM, shown, 1f / 16f)
                scene = next
                shown = kmh
                val view = RoadView(w, h, horizon, scene)
                val old = RoadView(w, h, horizon, before)
                // How far any point still drawn really moved: rolling, tilting and bending together.
                var most = view.fastestPxPerS(kmh)
                if (scene.roadShown > 0f) for (z in listOf(10f, 18f, 40f, 80f, 130f)) for (side in listOf(-6.9f, -1.85f, 1.85f)) {
                    if (!view.inView(side, z) || !old.inView(side, z)) continue
                    most = maxOf(most, hypot(view.x(side, z) - old.x(side, z), view.y(side, z) - old.y(side, z)) * 16f)
                }
                assertEquals("the skyline holds still", before.headingRad, scene.headingRad, 0f)
                val share = most / maxOf(w, h)
                assertTrue("$w x $h at $horizon, second $second: $share of the screen per second", share <= MotionPolicy.CALM_MAX_SHARE_PER_S)
            }
            assertNull(scene.track)
            assertEquals(1f, scene.roadShown, 0f)
            assertEquals(0f, scene.lookX, 0f)
        }
    }

    @Test
    fun `switched off, nothing on the road ever changes by itself`() {
        val aim = WorldAim(speedKmh = 90f, gradePercent = 5f, track = film, trackM = corner, lookX = 1f, lights = 1f)
        val (first, _) = WorldMath.advance(RoadScene(track = film, trackM = corner), aim, MotionLevel.STILL, 90f, 0.1f)
        val (later, kmh) = WorldMath.advance(first, aim, MotionLevel.STILL, 90f, 0.1f)
        assertEquals(first, later)
        assertEquals(0f, kmh, 0f)
    }

    @Test
    fun `a replay moves the road by its own speed and leaves it to roll to rest`() {
        var scene = RoadScene()
        var shown = 0f
        var s = 0f
        repeat(600) {
            s += 1f / 60f
            val before = scene
            val (next, kmh) = WorldMath.advance(scene, WorldAim(film.speedKmhAt(s), track = film, trackM = film.metresAt(s)), MotionLevel.FULL, shown, 1f / 60f)
            scene = next
            shown = kmh
            if (before.track == null) return@repeat
            assertEquals(film.metresAt(s) - film.metresAt(s - 1f / 60f), scene.trackM - before.trackM, 0.001f)
            assertEquals(film.speedKmhAt(s), kmh, 0f)
        }
        val left = scene.trackM
        repeat(600) {
            val before = scene.trackM
            val (next, kmh) = WorldMath.advance(scene, WorldAim(), MotionLevel.FULL, shown, 1f / 60f)
            assertTrue("never faster than before", kmh <= shown)
            assertTrue(next.trackM >= before)
            scene = next
            shown = kmh
        }
        assertEquals(0f, shown, 0f)
        assertTrue(scene.track === film)
        assertTrue(scene.trackM - left < 25f)
    }

    @Test
    fun `a cancelled replay does not stop the one that took over`() {
        val world = NightWorldState()
        val first = Any()
        val second = Any()
        world.startReplay(first)
        world.showReplay(first, WorldAim(speedKmh = 40f))
        world.startReplay(second)
        world.showReplay(first, WorldAim(speedKmh = 50f))
        assertEquals(40f, world.replay!!.speedKmh, 0f)
        world.showReplay(second, WorldAim(speedKmh = 10f))
        assertTrue(!world.endReplay(first))
        assertTrue(world.plays(second))
        assertEquals(10f, world.replay!!.speedKmh, 0f)
        assertTrue(world.endReplay(second))
        assertNull(world.replay)
    }

    @Test
    fun `the horizon is red only for danger once the car is moving`() {
        val resting = 0xFF123456.toInt()
        assertEquals(resting, WorldGlow.forCoach(CoachState(CoachCue.NO_DATA), resting))
        assertEquals(resting, WorldGlow.forCoach(CoachState(CoachCue.STOPPED), resting))
        assertEquals(WorldGlow.CALM, WorldGlow.forCoach(CoachState(CoachCue.SLOW_DOWN), resting))
        val danger = CoachState(CoachCue.SHIFT_DOWN, gear = 4, danger = CoachDanger.LUGGING)
        val colours = listOf(danger, CoachState(CoachCue.SHIFT_DOWN), CoachState(CoachCue.SHIFT_UP), CoachState(CoachCue.GOOD))
            .map { WorldGlow.forCoach(it, resting) }
        assertEquals(4, colours.toSet().size)
        assertEquals(SignalDanger.toArgb(), colours[0])
    }

    @Test
    fun `the glow reaches its colour and stays there`() {
        var scene = RoadScene(glow = WorldGlow.RED)
        repeat(60) { scene = WorldMath.advance(scene, WorldAim(glow = WorldGlow.GOOD), MotionLevel.CALM, 0f, 0.06f).first }
        assertEquals(WorldGlow.GOOD, scene.glow)
    }
}
