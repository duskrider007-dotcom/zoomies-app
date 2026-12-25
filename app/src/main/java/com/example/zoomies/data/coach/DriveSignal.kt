package com.example.zoomies.data.coach

/** What the driver has to know at a glance. One colour each, on the car screen and the horizon. */
enum class DriveSignal {
    /** Green: a taller gear. */
    UP,
    /** White: good as it is, nothing to do. */
    GOOD,
    /** Orange: a lower gear. */
    DOWN,
    /** Red: the engine is being hurt or is about to stall. See [CoachState.danger]. */
    DANGER
}

/** What is wrong when the signal is red. Rare on purpose: about 1.5 times per hour of driving on this car's logs. */
enum class CoachDanger {
    /** The ECU is pulling a lot of timing. */
    KNOCK,
    /** Full load at revs where the engine shakes itself. */
    LUGGING,
    /** Revs under idle with the car moving. */
    STALL
}

/**
 * The four signals from everything the coach works out. Only changing gear and danger are worth a
 * driver's attention; every other cue ("glide", "slow down", "past the knock limit") is
 * [DriveSignal.GOOD] here, and the speed bar says the rest.
 */
val CoachState.signal: DriveSignal
    get() = when {
        danger != null -> DriveSignal.DANGER
        cue == CoachCue.SHIFT_UP -> DriveSignal.UP
        cue == CoachCue.SHIFT_DOWN -> DriveSignal.DOWN
        else -> DriveSignal.GOOD
    }
