package com.example.zoomies.coach

import com.example.zoomies.data.audio.CoachSound
import com.example.zoomies.data.audio.CoachSoundDecision
import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachDanger
import com.example.zoomies.data.coach.CoachReason
import com.example.zoomies.data.coach.CoachState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoachSoundDecisionTest {

    private fun decide(
        decision: CoachSoundDecision,
        previous: CoachState?,
        current: CoachState,
        nowMs: Long,
        shiftSounds: Boolean = true,
        alarm: Boolean = true,
        carScreenActive: Boolean = true
    ) = decision.decide(
        previous = previous,
        current = current,
        shiftSoundsEnabled = shiftSounds,
        alarmEnabled = alarm,
        carScreenActive = carScreenActive,
        nowMs = nowMs
    )

    private fun shiftUp(gear: Int = 5) = CoachState(cue = CoachCue.SHIFT_UP, gear = gear)
    private fun shiftDown(gear: Int = 4, reason: CoachReason? = CoachReason.TALLER_GEAR) =
        CoachState(cue = CoachCue.SHIFT_DOWN, gear = gear, reason = reason)
    private fun danger(what: CoachDanger = CoachDanger.KNOCK) = CoachState(cue = CoachCue.EASE_OFF, danger = what)
    private val drive = CoachState(cue = CoachCue.DRIVE)

    @Test
    fun `tick only when the cue just became a shift`() {
        val decision = CoachSoundDecision()
        assertEquals(CoachSound.SHIFT_UP_TICK, decide(decision, drive, shiftUp(), 0L))
        // Still shifting up on the next cycle: nothing new.
        assertNull(decide(decision, shiftUp(), shiftUp(), 10_000L))
        assertEquals(CoachSound.SHIFT_DOWN_TICK, decide(decision, shiftUp(), shiftDown(), 20_000L))
    }

    @Test
    fun `every orange cue sounds the same whatever its reason`() {
        assertEquals(CoachSound.SHIFT_DOWN_TICK, decide(CoachSoundDecision(), drive, shiftDown(reason = CoachReason.LUGGING), 0L))
        assertEquals(CoachSound.SHIFT_DOWN_TICK, decide(CoachSoundDecision(), drive, shiftDown(reason = CoachReason.CLIMB), 0L))
    }

    @Test
    fun `no tick when sounds are off or the car screen is not showing`() {
        val decision = CoachSoundDecision()
        assertNull(decide(decision, drive, shiftDown(), 10_000L, shiftSounds = false))
        assertNull(decide(decision, drive, shiftUp(), 20_000L, carScreenActive = false))
    }

    @Test
    fun `ticks keep four seconds apart and the same gear keeps fifteen`() {
        val decision = CoachSoundDecision()
        assertEquals(CoachSound.SHIFT_UP_TICK, decide(decision, drive, shiftUp(gear = 5), 0L))
        // A different gear 2 s later is inside the general 4 s cooldown.
        assertNull(decide(decision, drive, shiftUp(gear = 6), 2_000L))
        // A different gear after 4 s ticks.
        assertEquals(CoachSound.SHIFT_UP_TICK, decide(decision, drive, shiftUp(gear = 6), 4_000L))
        // Back to gear 5 at 10 s: past 4 s overall, inside gear 5's own 15 s.
        assertNull(decide(decision, drive, shiftUp(gear = 5), 10_000L))
        // Gear 5 again at 16 s ticks.
        assertEquals(CoachSound.SHIFT_UP_TICK, decide(decision, drive, shiftUp(gear = 5), 16_000L))
    }

    @Test
    fun `the alarm sounds once when the screen turns red`() {
        val decision = CoachSoundDecision()
        assertEquals(CoachSound.DANGER_ALARM, decide(decision, drive, danger(), 0L))
        // Still red, for another reason: the driver already knows.
        assertNull(decide(decision, danger(), danger(CoachDanger.LUGGING), 9_000L))
        assertNull(decide(decision, drive, danger(), 4_000L))
        assertEquals(CoachSound.DANGER_ALARM, decide(decision, drive, danger(CoachDanger.STALL), 5_000L))
        assertNull(decide(decision, drive, danger(), 20_000L, alarm = false))
        assertNull(decide(decision, drive, danger(), 30_000L, carScreenActive = false))
    }

    @Test
    fun `white is silent even when the engine is past its limit`() {
        val pastLimit = CoachState(cue = CoachCue.EASE_OFF, reason = CoachReason.PAST_KNOCK_LIMIT)
        assertNull(decide(CoachSoundDecision(), drive, pastLimit, 0L))
        assertNull(decide(CoachSoundDecision(), shiftUp(), CoachState(cue = CoachCue.PULSE, gear = 6), 0L))
        assertEquals(CoachSound.DANGER_ALARM, decide(CoachSoundDecision(), pastLimit, danger(), 2_000L))
    }
}
