package com.example.zoomies.data.hypermiling

/**
 * When the recorder may start a trip automatically.
 *
 * The owner's rule: "start a trip as soon as it receives engine data whether or not the car is
 * moving. If it's on and receiving live data, it ought to be recording it." Key-on with the
 * engine off (RPM 0) must not start a trip, because the car is not running yet.
 */
object TripStartRules {

    /** Below this the ECU is key-on/engine-off (or cranking), not running. */
    const val ENGINE_RUNNING_RPM = 300f

    fun isEngineRunning(rpm: Float?): Boolean = (rpm ?: 0f) >= ENGINE_RUNNING_RPM

    /**
     * @param hasFreshRpm a fresh RPM reply exists in this polling cycle (the recorder must not
     *   start from a stale or missing value).
     */
    fun shouldAutoStart(autoTripRecording: Boolean, hasFreshRpm: Boolean, rpm: Float?): Boolean =
        autoTripRecording && hasFreshRpm && isEngineRunning(rpm)
}
