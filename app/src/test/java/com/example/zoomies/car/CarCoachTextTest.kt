package com.example.zoomies.car

import androidx.compose.ui.graphics.Color
import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachDanger
import com.example.zoomies.data.coach.CoachReason
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.DriveSignal
import com.example.zoomies.data.hypermiling.HypermilingMetrics
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.ui.components.ConnectionLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the cue panel says for everything the coach can come up with. */
class CarCoachTextTest {

    private val now = 1_000_000L

    private fun message(coach: CoachState, status: ConnectionLook? = null): CoachMessage {
        val stamped = if (coach.timestampMs == 0L) coach.copy(timestampMs = now) else coach
        val input = CarGaugeInput(
            readings = emptyMap(), metrics = HypermilingMetrics(), unitSystem = UnitSystem.METRIC,
            connectionState = ConnectionState.CONNECTED, hasSavedAdapter = true, nowMs = now, coach = stamped
        )
        return coachMessage(input, status)
    }

    private val waiting = CoachMessage(null, null, "Waiting for engine", "Start the car to begin")

    @Test
    fun withoutCoachDataTheConnectionSpeaks() {
        val status = ConnectionLook("No car data", "Adapter connected, car is off", Color(0xFF7CC4EA), false)
        assertEquals(
            CoachMessage(null, null, "No car data", "Adapter connected, car is off"),
            message(CoachState(cue = CoachCue.NO_DATA), status)
        )
        assertEquals(waiting, message(CoachState(cue = CoachCue.NO_DATA)))
    }

    @Test
    fun staleCoachSaysNothingWhateverItsCue() {
        assertEquals(waiting, message(CoachState(cue = CoachCue.SHIFT_UP, gear = 6, timestampMs = now - 4_001L)))
        assertEquals(
            waiting,
            message(CoachState(cue = CoachCue.EASE_OFF, danger = CoachDanger.KNOCK, timestampMs = now - 4_001L))
        )
        // Exactly at the window is still fresh.
        assertEquals("Shift up", message(CoachState(cue = CoachCue.SHIFT_UP, gear = 6, timestampMs = now - 4_000L)).headline)
    }

    @Test
    fun stoppedHasNoColour() {
        assertEquals(CoachMessage(null, null, "Stopped"), message(CoachState(cue = CoachCue.STOPPED)))
    }

    @Test
    fun shiftsNameTheGearAndPointTheWay() {
        assertEquals(
            CoachMessage(DriveSignal.UP, CoachBadge("5", CueArrow.UP), "Shift up"),
            message(CoachState(cue = CoachCue.SHIFT_UP, gear = 5, currentGear = 4, savingPercent = 10))
        )
        assertEquals(
            CoachMessage(DriveSignal.DOWN, CoachBadge("3", CueArrow.DOWN), "Shift down"),
            message(CoachState(cue = CoachCue.SHIFT_DOWN, reason = CoachReason.LUGGING, gear = 3, currentGear = 4))
        )
    }

    @Test
    fun everyDangerIsRedAndSaysWhatToDo() {
        assertEquals(
            CoachMessage(DriveSignal.DANGER, CoachBadge("!"), "Ease off"),
            message(CoachState(cue = CoachCue.EASE_OFF, danger = CoachDanger.KNOCK, currentGear = 5))
        )
        assertEquals(
            CoachMessage(DriveSignal.DANGER, CoachBadge("3", CueArrow.DOWN), "Shift down"),
            message(CoachState(cue = CoachCue.SHIFT_DOWN, gear = 3, danger = CoachDanger.LUGGING, currentGear = 5))
        )
        assertEquals(
            CoachMessage(DriveSignal.DANGER, CoachBadge("!"), "Ease off"),
            message(CoachState(cue = CoachCue.EASE_OFF, danger = CoachDanger.LUGGING, currentGear = 2))
        )
        assertEquals(
            CoachMessage(DriveSignal.DANGER, CoachBadge("!"), "Clutch in"),
            message(CoachState(cue = CoachCue.EASE_OFF, danger = CoachDanger.STALL, currentGear = 2))
        )
    }

    @Test
    fun everythingElseIsGoodAsItIs() {
        val quiet = CoachCue.entries - setOf(CoachCue.NO_DATA, CoachCue.STOPPED, CoachCue.SHIFT_UP, CoachCue.SHIFT_DOWN)
        for (cue in quiet) {
            // Whatever the coach would like to add, there is nothing to read.
            val coach = CoachState(cue, gear = 6, targetSpeedKmh = 80f, savingPercent = 9, currentGear = 5)
            assertEquals("$cue", CoachMessage(DriveSignal.GOOD, CoachBadge("5"), "Good"), message(coach))
        }
    }

    @Test
    fun coastingIsNotMistakenForAShiftUnderWay() {
        assertEquals(
            CoachMessage(DriveSignal.GOOD, CoachBadge("N"), "Coasting"),
            message(CoachState(cue = CoachCue.GLIDING, glideInNeutral = true))
        )
        assertEquals(CoachMessage(DriveSignal.GOOD, CoachBadge("–"), "Good"), message(CoachState(cue = CoachCue.DRIVE)))
    }

    @Test
    fun nothingTakesMoreThanTwoWordsWhileMoving() {
        for (scene in demoCoachScenarios.filter { (it.speedKmh ?: 0f) > 0f }) {
            val message = message(scene.coach)
            assertTrue(scene.name, message.headline.split(" ").size <= 2)
            assertEquals(scene.name, "", message.detail)
        }
    }
}
