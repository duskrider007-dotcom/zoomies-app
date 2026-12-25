package com.example.zoomies.coach

import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachEngine
import com.example.zoomies.data.coach.CoachModel
import com.example.zoomies.data.coach.CoachReason
import com.example.zoomies.data.coach.CoachSample
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.model.VehicleProfile
import com.example.zoomies.motion.HILL_START_S
import com.example.zoomies.motion.PhoneInCar
import com.example.zoomies.motion.sampleDrive
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same drive coached with and without the phone's motion sensors. */
class CoachHillStartTest {

    private val profile = VehicleProfile()
    private val model = CoachModel()

    private fun coached(phone: PhoneInCar?): List<Pair<Double, CoachState>> {
        val engine = CoachEngine()
        var gps = 0.0
        return sampleDrive().map { m ->
            val speed = m.speedKmh.toFloat()
            val gear = if (speed < 5f) null else (6 downTo 1).first { it == 1 || model.rpmAt(speed, it, profile) >= 1_400f }
            val rpm = gear?.let { model.rpmAt(speed, it, profile) } ?: 780f
            val effort = (m.accelMs2 / 9.80665 * 100 + m.slope).toFloat()
            val flow = if (gear == null) model.idleLph else model.flowLph(speed, rpm, effort)
            val cut = gear != null && flow < 0.3f
            // GPS slope: 50 m of road, then smoothed.
            gps += (m.slope - gps) * 0.13
            val state = engine.update(
                CoachSample(
                    timestampMs = m.atMs, speedKmh = speed.roundToInt().toFloat(), rpm = rpm, gear = gear, neutral = gear == null,
                    fuelCut = cut, fill = if (gear == null) 0.3f else model.fillFor(flow, rpm).coerceIn(0.1f, 1f),
                    flowLph = if (cut) 0f else flow, coolantC = 88f, gpsSlopePercent = gps.toFloat(),
                    motion = phone?.frame(650L, m.accelMs2, m.slope, m.yaw, m.speedKmh / 3.6)
                ),
                profile, model
            )
            (m.atMs - 1_000_000L) / 1000.0 to state
        }
    }

    private fun List<Pair<Double, CoachState>>.hillAdvice() =
        first { it.first >= HILL_START_S && it.second.reason == CoachReason.CLIMB && it.second.cue == CoachCue.SHIFT_DOWN }

    @Test
    fun `the phone's tilt brings the downshift for a hill forward`() {
        val without = coached(null).hillAdvice()
        for (seed in 1L..30L) {
            val with = coached(PhoneInCar(seed)).hillAdvice()
            assertEquals(without.second.gear, with.second.gear)
            println("seed $seed: hill advice after %.1f s with tilt, %.1f s without".format(with.first - HILL_START_S, without.first - HILL_START_S))
            assertTrue("seed $seed: ${with.first} vs ${without.first}", with.first <= without.first - 1.0)
        }
    }

    @Test
    fun `tilt does not add flicker`() {
        fun changes(states: List<Pair<Double, CoachState>>) =
            states.map { it.second.cue to it.second.gear }.zipWithNext().count { (a, b) -> a != b }
        val without = changes(coached(null))
        for (seed in 1L..10L) assertTrue("seed $seed", changes(coached(PhoneInCar(seed))) <= without + 6)
    }
}
