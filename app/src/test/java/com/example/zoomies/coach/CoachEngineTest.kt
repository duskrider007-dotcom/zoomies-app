package com.example.zoomies.coach

import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachDanger
import com.example.zoomies.data.coach.CoachEngine
import com.example.zoomies.data.coach.CoachModel
import com.example.zoomies.data.coach.CoachReason
import com.example.zoomies.data.coach.CoachSample
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.DriveSignal
import com.example.zoomies.data.coach.signal
import com.example.zoomies.data.hypermiling.LuggingState
import com.example.zoomies.data.model.VehicleProfile
import com.example.zoomies.data.roads.RoadLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Drives [CoachEngine] with a simulated car whose fuel flow and load come from [CoachModel]. */
class CoachEngineTest {

    private val profile = VehicleProfile()
    private val model = CoachModel()

    private inner class Car(var speed: Float, var gear: Int?, var gradePercent: Float = 0f) {
        val engine = CoachEngine()
        var nowMs = 1_000_000L
        var coolantC = 85f
        val states = mutableListOf<CoachState>()

        fun step(
            accelKmhPerS: Float = 0f,
            fuelCut: Boolean = false,
            fill: Float? = null,
            knockDeg: Float = 0f,
            knockFlagged: Boolean = false,
            lugging: LuggingState = LuggingState.NONE,
            downshift: Int? = null,
            gpsSlope: Float? = gradePercent,
            rpm: Float? = null,
            limit: RoadLimit? = null
        ): CoachState {
            speed += accelKmhPerS * STEP_MS / 1000f
            nowMs += STEP_MS
            val neutral = gear == null
            val revs = rpm ?: gear?.let { model.rpmAt(speed, it, profile) } ?: 780f
            val effort = accelKmhPerS / CoachModel.GRAVITY_KMH_PER_S * 100f + gradePercent
            val flow = when {
                fuelCut -> 0f
                neutral -> model.idleLph
                else -> model.flowLph(speed, revs, effort)
            }
            return engine.update(
                CoachSample(
                    timestampMs = nowMs, speedKmh = speed, rpm = revs, gear = gear, neutral = neutral,
                    fuelCut = fuelCut, fill = fill ?: if (neutral) 0.3f else model.fillFor(flow, revs),
                    flowLph = flow, coolantC = coolantC, knockRetardDeg = knockDeg, knockFlagged = knockFlagged,
                    lugging = lugging, downshiftGear = downshift, gpsSlopePercent = gpsSlope,
                    roadLimit = limit
                ),
                profile, model
            ).also { states += it }
        }

        fun drive(seconds: Float, each: Car.() -> CoachState = { step() }): CoachState {
            var last: CoachState? = null
            repeat((seconds * 1000 / STEP_MS).toInt()) { last = each() }
            return last!!
        }

        /** Rolls in neutral, slowing as the road load says, until [toKmh] or a time limit. */
        fun glideTo(toKmh: Float): CoachState {
            gear = null
            var last: CoachState? = null
            repeat(200) {
                if (speed > toKmh) {
                    last = step(-(model.roadLoadPercent(speed) + gradePercent) / 100f * CoachModel.GRAVITY_KMH_PER_S)
                }
            }
            return last!!
        }
    }

    @Test
    fun `cruising in fifth at 70 asks for sixth with an honest saving`() {
        val state = Car(70f, 5).drive(6f)
        assertEquals(CoachCue.SHIFT_UP, state.cue)
        assertEquals(6, state.gear)
        assertTrue("saving ${state.savingPercent}", state.savingPercent!! in 8..12)
    }

    @Test
    fun `no shift up when the taller gear would labour`() {
        assertFalse(Car(52f, 5).apply { drive(8f) }.states.any { it.cue == CoachCue.SHIFT_UP })
        // 70 in fifth on a 5% climb: sixth would need more load than knock allows.
        assertFalse(Car(70f, 5, gradePercent = 5f).apply { drive(8f) }.states.any { it.cue == CoachCue.SHIFT_UP })
    }

    @Test
    fun `pulling through third asks for fourth in time to use it`() {
        val car = Car(30f, 3)
        car.drive(8f) { step(3f) }
        val at = car.states.indexOfFirst { it.cue == CoachCue.SHIFT_UP }
        assertEquals(4, car.states[at].gear)
        val speed = 30f + 3f * (at + 1) * STEP_MS / 1000f
        assertTrue("asked at $speed", speed in 38f..50f)
    }

    @Test
    fun `the shift cue goes away as soon as the gear changes`() {
        val car = Car(70f, 5)
        car.drive(6f)
        car.gear = 6
        assertFalse(car.step().cue == CoachCue.SHIFT_UP)
    }

    @Test
    fun `knock and lugging show at once`() {
        // 1,980 rpm: a gear down would not cure it, less throttle does.
        val knock = Car(78f, 6).apply { drive(4f) }.step(knockDeg = 1.7f, knockFlagged = true)
        assertEquals(CoachCue.EASE_OFF, knock.cue)
        assertEquals(CoachReason.KNOCK, knock.reason)
        assertEquals(1.7f, knock.knockRetardDeg!!, 0.001f)

        val lug = Car(50f, 6).apply { drive(4f) }.step(lugging = LuggingState.LUGGING, downshift = 4)
        assertEquals(CoachCue.SHIFT_DOWN, lug.cue)
        assertEquals(CoachReason.LUGGING, lug.reason)
        assertEquals(4, lug.gear)
    }

    @Test
    fun `load past the knock limit asks for a lower gear at low revs and less pedal at high revs`() {
        val low = Car(62f, 6).drive(4f) { step(0.5f, fill = 0.92f) }
        assertEquals(CoachReason.PAST_KNOCK_LIMIT, low.reason)
        val high = Car(100f, 5).drive(4f) { step(0f, fill = 0.90f, gpsSlope = 4f).also { gradePercent = 4f } }
        assertEquals(CoachCue.EASE_OFF, high.cue)
        assertEquals(0.70f, high.fillLimit!!, 0.001f)
    }

    @Test
    fun `holding 105 asks for 95 and stops asking once there`() {
        val car = Car(105f, 6)
        val state = car.drive(9f)
        assertEquals(CoachCue.SLOW_DOWN, state.cue)
        assertEquals(95f, state.targetSpeedKmh!!, 0.01f)
        car.speed = 95f
        assertFalse(car.drive(3f).cue == CoachCue.SLOW_DOWN)
    }

    @Test
    fun `slowing from 115 keeps asking for the same speed until it is reached`() {
        val car = Car(115f, 6)
        assertEquals(105f, car.drive(9f).targetSpeedKmh!!, 0.01f)
        val start = car.states.size
        while (car.speed > 106.5f) car.step(-0.5f)
        val asked = car.states.drop(start)
        assertTrue(asked.all { it.cue == CoachCue.SLOW_DOWN && it.targetSpeedKmh == 105f })
    }

    @Test
    fun `the best gear and speed change with the grade`() {
        fun plan(pace: Float, grade: Float) = model.climbPlan(pace, grade, profile)!!
        assertEquals(listOf(6, 6, 5, 4), listOf(0f, 1.5f, 3f, 4f).map { plan(75f, it).gear })
        assertEquals(75f, plan(75f, 0f).speedKmh, 0.01f)
        assertEquals(74f, plan(75f, 3f).speedKmh, 1.01f)
        for (pace in 40..95) for (grade in listOf(0f, 1f, 2f, 3f, 4f, 5f, 6f)) {
            val p = model.climbPlan(pace.toFloat(), grade, profile) ?: continue
            assertTrue("$p", p.speedKmh <= pace && p.speedKmh >= pace - 20f)
            assertTrue("$p", model.rpmAt(p.speedKmh, p.gear, profile) in 1_300f..CoachModel.MAX_CLIMB_RPM)
            assertTrue("$p", p.speedKmh in p.zone)
        }
    }

    @Test
    fun `sixth up a three percent climb asks for fifth and then confirms it`() {
        val car = Car(80f, 6, gradePercent = 3f)
        val ask = car.drive(8f)
        assertEquals(CoachCue.SHIFT_DOWN, ask.cue)
        assertEquals(CoachReason.CLIMB, ask.reason)
        assertEquals(5, ask.gear)
        val target = ask.targetSpeedKmh!!
        assertTrue("target $target", target in 70f..80f)
        assertEquals(3f, ask.gradePercent!!, 0.5f)

        car.gear = null
        car.step(-1f)
        car.gear = 5
        car.drive(12f) { if (speed > target) step(-0.8f) else step() }
        val hold = car.states.last()
        assertEquals("$hold", CoachCue.CLIMB, hold.cue)
        assertEquals(5, hold.gear)
        assertTrue("${car.speed} km/h, target $target, $hold", car.speed in hold.zone!!)
        // Never back up to sixth on the same hill.
        assertFalse(car.states.any { it.cue == CoachCue.SHIFT_UP })
    }

    @Test
    fun `an easy climb keeps sixth and a headwind on the flat is not a climb`() {
        val easy = Car(80f, 6, gradePercent = 1.6f).drive(10f)
        assertEquals(CoachCue.CLIMB, easy.cue)
        assertEquals(6, easy.gear)
        val windy = Car(85f, 6, gradePercent = 1.7f)
        windy.drive(20f) { step(gpsSlope = 0f) }
        assertFalse(windy.states.any { it.reason == CoachReason.CLIMB })
    }

    @Test
    fun `a steep climb with nothing better says so instead of calling the load right`() {
        val state = Car(60f, 4, gradePercent = 5f).drive(12f)
        assertEquals("$state", CoachCue.CLIMB, state.cue)
        assertEquals(CoachReason.PAST_KNOCK_LIMIT, state.reason)
        assertEquals(4, state.gear)
    }

    @Test
    fun `climb advice ends with the hill`() {
        val car = Car(70f, 5, gradePercent = 3f)
        car.drive(10f)
        assertEquals(CoachReason.CLIMB, car.states.last().reason)
        car.gradePercent = 0f
        assertFalse(car.drive(14f).reason == CoachReason.CLIMB)
    }

    @Test
    fun `a held pace becomes a pulse and glide cycle that never exceeds it`() {
        val car = Car(80f, 6)
        val offer = car.drive(30f)
        assertEquals(CoachCue.GLIDE, offer.cue)
        assertTrue(offer.glideInNeutral)
        val bottom = offer.targetSpeedKmh!!
        assertTrue("bottom $bottom", bottom in 70f..74f)

        assertEquals(CoachCue.GLIDING, car.glideTo(bottom + 2f).cue)
        car.glideTo(bottom - 0.5f)
        val pulse = car.drive(1.5f) { step(0f) }
        assertEquals(CoachCue.PULSE, pulse.cue)
        assertEquals(80f, pulse.targetSpeedKmh!!, 0.01f)
        assertTrue(pulse.targetFill!! <= 0.80f)

        car.gear = pulse.gear
        car.drive(12f) { if (speed < 80f) step(1.4f) else step() }
        assertEquals(CoachCue.GLIDE, car.states.last().cue)
        assertTrue(car.states.mapNotNull { it.targetSpeedKmh }.all { it <= 80f })
    }

    @Test
    fun `glides stay within ten of the pace at any speed`() {
        for (top in 48..95) {
            val plan = model.pulsePlan(top.toFloat(), profile) ?: continue
            assertTrue("$plan", plan.topKmh - plan.bottomKmh <= 10f)
            assertTrue("$plan", model.rpmAt(plan.bottomKmh, plan.gear, profile) >= 1_450f)
        }
    }

    @Test
    fun `an ignored glide offer goes quiet`() {
        val car = Car(80f, 6)
        car.drive(60f)
        val after = car.states.size
        car.drive(120f)
        assertFalse(car.states.drop(after).any { it.cue == CoachCue.GLIDE || it.cue == CoachCue.PULSE })
        assertEquals(CoachCue.GOOD, car.states.last().cue)
    }

    @Test
    fun `downhill glides stay in gear and neutral downhill asks for a gear`() {
        val car = Car(80f, 6, gradePercent = -1.5f)
        val offer = car.drive(30f)
        assertEquals(CoachCue.GLIDE, offer.cue)
        assertFalse(offer.glideInNeutral)

        car.gear = null
        val rolling = car.drive(6f) { step(-0.3f) }
        assertEquals(CoachCue.BACK_IN_GEAR, rolling.cue)
        assertEquals(6, rolling.gear)
    }

    @Test
    fun `downhill is felt without GPS`() {
        val car = Car(80f, null, gradePercent = -3f)
        val state = car.drive(12f) { step(0.2f, gpsSlope = null) }
        assertEquals(CoachCue.BACK_IN_GEAR, state.cue)
    }

    @Test
    fun `a cold engine gets no pulse and glide`() {
        val car = Car(80f, 6).apply { coolantC = 50f }
        car.drive(60f)
        assertFalse(car.states.any { it.cue == CoachCue.GLIDE || it.cue == CoachCue.PULSE })
        assertEquals(CoachCue.WARMING_UP, car.states.last().cue)
    }

    @Test
    fun `no data and a stopped car say so without numbers`() {
        val engine = CoachEngine()
        val none = engine.update(CoachSample(1_000L, null, null, null), profile, model)
        assertEquals(CoachCue.NO_DATA, none.cue)
        assertNull(none.zone)
        assertNull(none.fillLimit)
        val stopped = engine.update(CoachSample(2_000L, 0f, 780f, null), profile, model)
        assertEquals(CoachCue.STOPPED, stopped.cue)
    }

    @Test
    fun `a gap in the data forgets the old pace`() {
        val car = Car(80f, 6)
        car.drive(30f)
        car.nowMs += 60_000L
        assertFalse(car.step().cue == CoachCue.GLIDE)
    }

    @Test
    fun `light knock at low revs asks for a lower gear`() {
        val state = Car(60f, 6).apply { drive(4f) }.step(knockDeg = 1.2f, knockFlagged = true)
        assertEquals(DriveSignal.DOWN, state.signal)
        assertEquals(5, state.gear)
    }

    @Test
    fun `heavy knock turns red at once and stays long enough to read`() {
        val car = Car(78f, 6).apply { drive(4f) }
        assertEquals(CoachDanger.KNOCK, car.step(knockDeg = 3.2f).danger)
        assertEquals(DriveSignal.DANGER, car.step().signal)
        assertEquals(DriveSignal.GOOD, car.drive(3f).signal)

        // 2 degrees has to last a second.
        val lighter = Car(78f, 6).apply { drive(4f) }
        assertNull(lighter.step(knockDeg = 2.2f).danger)
        assertEquals(CoachDanger.KNOCK, lighter.drive(1.5f) { step(knockDeg = 2.2f) }.danger)
    }

    @Test
    fun `full load near idle turns red and names a gear that cures it`() {
        val car = Car(50f, 6).apply { drive(4f) }
        val state = car.drive(2f) { step(fill = 0.95f) }
        assertEquals(CoachDanger.LUGGING, state.danger)
        assertEquals(CoachCue.SHIFT_DOWN, state.cue)
        assertEquals(4, state.gear)
        // In 2nd there is no better gear on the move.
        val second = Car(16f, 2).apply { drive(3f) }.drive(2f) { step(fill = 0.95f) }
        assertEquals(CoachDanger.LUGGING, second.danger)
        assertNull(second.gear)
    }

    @Test
    fun `revs under idle while rolling are a stall, idling in neutral is not`() {
        val car = Car(12f, null).apply { drive(3f) }
        assertEquals(DriveSignal.GOOD, car.step().signal)
        assertEquals(CoachDanger.STALL, car.step(rpm = 560f).danger)
        // Standing still, the revs dip on every start and stop of the engine.
        assertNull(Car(0f, null).apply { drive(3f) }.step(rpm = 560f).danger)
    }

    @Test
    fun `cues that are not about gears or danger stay white`() {
        val gears = setOf(CoachCue.SHIFT_UP, CoachCue.SHIFT_DOWN)
        for (cue in CoachCue.entries - gears) assertEquals(DriveSignal.GOOD, CoachState(cue).signal)
    }

    @Test
    fun `a posted limit sets the middle of the speed bar`() {
        val car = Car(88f, 6)
        val state = car.drive(5f) { step(limit = RoadLimit(100, posted = true)) }
        assertEquals(RoadLimit(100, posted = true), state.road)
        assertEquals(6, state.currentGear)
        assertEquals(85f, state.best!!.lowKmh, 0.001f)
        assertEquals(95f, state.best!!.highKmh, 0.001f)
    }

    @Test
    fun `where no limit is posted the last one stands until the pace says otherwise`() {
        val car = Car(58f, 5)
        car.drive(5f) { step(limit = RoadLimit(60, posted = true)) }
        assertEquals(RoadLimit(60, posted = false), car.drive(5f).road)
        car.speed = 88f
        car.gear = 6
        assertEquals(RoadLimit(90, posted = false), car.drive(30f).road)
        // A guess from the map that does not fit the pace is not believed.
        assertEquals(90, car.drive(10f) { step(limit = RoadLimit(50, posted = false)) }.road!!.kmh)
    }

    @Test
    fun `the best speeds never drag a highway down and never pass the limit`() {
        for (limit in 20..120 step 10) for (gear in listOf(null, 1, 2, 3, 4, 5, 6)) for (grade in -4..8) {
            val best = model.bestSpeeds(gear, limit, grade.toFloat(), profile)
            val what = "limit $limit gear $gear grade $grade: ${best.lowKmh}-${best.highKmh}"
            assertTrue(what, best.highKmh <= limit && best.lowKmh >= limit - 15)
            assertTrue(what, best.highKmh - best.lowKmh in 3f..10f)
        }
        // Fifth labours under 51, so on a 60 road its range starts there; fourth can use all of it.
        assertTrue(model.bestSpeeds(5, 60, 0f, profile).lowKmh > model.bestSpeeds(4, 60, 0f, profile).lowKmh)
        // Third on a highway: the range is sixth's, where the driver is heading.
        assertEquals(model.bestSpeeds(6, 100, 0f, profile), model.bestSpeeds(3, 100, 0f, profile))
    }

    @Test
    fun `no gear the coach picks would set off the lugging warning`() {
        fun check(what: String, speed: Float, gear: Int, fill: Float) {
            val rpm = model.rpmAt(speed, gear, profile)
            assertFalse("$what: gear $gear at $speed km/h is $rpm rpm, fill $fill",
                rpm < profile.aboutToLugRpm && fill >= profile.aboutToLugFill)
        }
        for (speed in 20..110) {
            val v = speed.toFloat()
            val cruise = model.bestCruiseGear(v, profile)
            check("cruise", v, cruise, model.fillOnGrade(v, cruise, 0f, profile))
            model.pulsePlan(v, profile)?.let { check("pulse", it.bottomKmh, it.gear, it.fill) }
            for (halfPercent in 2..20) {
                val grade = halfPercent / 2f
                val plan = model.climbPlan(v, grade, profile) ?: continue
                check("$grade% climb", plan.speedKmh, plan.gear, model.fillOnGrade(plan.speedKmh, plan.gear, grade, profile))
            }
        }
    }

    @Test
    fun `cues do not flicker when the load hovers at the limit`() {
        val car = Car(88f, 6)
        var high = false
        car.drive(60f) { high = !high; step(fill = if (high) 0.90f else 0.82f) }
        val changes = car.states.zipWithNext().count { (a, b) -> a.cue != b.cue }
        assertTrue("changes $changes", changes <= 6)
    }

    private companion object {
        const val STEP_MS = 650L
    }
}
