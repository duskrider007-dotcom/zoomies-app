package com.example.zoomies.car

import com.example.zoomies.data.coach.CoachCue
import com.example.zoomies.data.coach.CoachDanger
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.DriveSignal
import com.example.zoomies.data.coach.signal
import com.example.zoomies.ui.components.ConnectionLook

/** Which way to shift, so that colour is never the only thing telling up from down. */
enum class CueArrow { NONE, UP, DOWN }

/** The square on the left of the cue: a gear, "N" or "!". */
data class CoachBadge(val text: String, val arrow: CueArrow = CueArrow.NONE)

/** [signal] sets the colour; null when there is nothing to judge (standing still, no data). */
data class CoachMessage(
    val signal: DriveSignal?,
    val badge: CoachBadge?,
    val headline: String,
    val detail: String = ""
)

/** A coach state older than this says nothing; the screen falls back to NO_DATA. */
const val COACH_FRESH_MS = 4_000L

fun coachIsStale(coach: CoachState, nowMs: Long): Boolean =
    nowMs - coach.timestampMs > COACH_FRESH_MS

private const val WARNING_BADGE = "!"

/** Rolling with no gear engaged. While a gear is being changed there is none either, but that is not coasting. */
private val COASTING_CUES = setOf(CoachCue.GLIDING, CoachCue.GLIDE, CoachCue.BACK_IN_GEAR)

/**
 * What the cue panel says: one of four signals, in two words at most. The coach works out more than
 * this (savings, pulses, knock limits), and none of it is worth reading at the wheel.
 *
 * [status] is the connection look from [CarGaugeModel]; it only speaks when there is no coach data.
 */
fun coachMessage(input: CarGaugeInput, status: ConnectionLook?): CoachMessage {
    val coach = input.coach
    if (coach.cue == CoachCue.NO_DATA || coachIsStale(coach, input.nowMs)) {
        return CoachMessage(
            signal = null,
            badge = null,
            headline = status?.label ?: "Waiting for engine",
            detail = status?.detail ?: "Start the car to begin"
        )
    }
    if (coach.cue == CoachCue.STOPPED && coach.danger == null) return CoachMessage(null, null, "Stopped")

    return when (val signal = coach.signal) {
        DriveSignal.UP -> CoachMessage(signal, gearBadge(coach.gear, CueArrow.UP), "Shift up")
        DriveSignal.DOWN -> CoachMessage(signal, gearBadge(coach.gear, CueArrow.DOWN), "Shift down")
        DriveSignal.DANGER -> when {
            coach.danger == CoachDanger.STALL -> CoachMessage(signal, CoachBadge(WARNING_BADGE), "Clutch in")
            coach.danger == CoachDanger.LUGGING && coach.gear != null ->
                CoachMessage(signal, gearBadge(coach.gear, CueArrow.DOWN), "Shift down")
            else -> CoachMessage(signal, CoachBadge(WARNING_BADGE), "Ease off")
        }
        DriveSignal.GOOD -> when {
            coach.currentGear != null -> CoachMessage(signal, CoachBadge(coach.currentGear.toString()), "Good")
            coach.cue in COASTING_CUES -> CoachMessage(signal, CoachBadge("N"), "Coasting")
            else -> CoachMessage(signal, CoachBadge("–"), "Good")
        }
    }
}

private fun gearBadge(gear: Int?, arrow: CueArrow) = CoachBadge(gear?.toString().orEmpty(), arrow)
