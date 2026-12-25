package com.example.zoomies.data.performance

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AccelState {
    STANDBY,       // Waiting for car to come to a complete stop
    ARMED,         // Stopped (0 km/h), ready for launch
    RUNNING,       // Launch detected, timer running
    COMPLETED      // Test run completed
}

data class SplitTime(
    val name: String,
    val targetSpeedKmh: Float,
    val timeMillis: Long? = null,
    val completed: Boolean = false
)

data class PerformanceRun(
    val state: AccelState = AccelState.STANDBY,
    val currentSpeedKmh: Float = 0f,
    val runDurationMillis: Long = 0L,
    val split0to20: Long? = null,
    val split0to30: Long? = null,
    val split0to40: Long? = null,
    val split0to60: Long? = null,
    val split0to80: Long? = null,
    val split0to100: Long? = null,
    val split0to120: Long? = null,
    val split80to120: Long? = null,
    val quarterMileTimeMillis: Long? = null,
    val quarterMileTrapSpeedKmh: Float? = null,
    val best0to100Millis: Long? = null,
    val best0to60Millis: Long? = null
)

class AccelerationTestManager {

    private val _runState = MutableStateFlow(PerformanceRun())
    val runState: StateFlow<PerformanceRun> = _runState.asStateFlow()

    private var launchStartTime: Long = 0L
    private var roll80StartTime: Long = 0L
    private var integratedDistanceMeters: Double = 0.0
    private var lastSpeedUpdateTimestamp: Long = 0L

    fun onSpeedUpdate(speedKmh: Float) {
        val now = System.currentTimeMillis()
        val dtSec = if (lastSpeedUpdateTimestamp > 0L) (now - lastSpeedUpdateTimestamp) / 1000.0 else 0.0
        lastSpeedUpdateTimestamp = now

        val current = _runState.value

        when (current.state) {
            AccelState.STANDBY -> {
                if (speedKmh <= 0.5f) {
                    _runState.value = current.copy(
                        state = AccelState.ARMED,
                        currentSpeedKmh = speedKmh
                    )
                } else {
                    _runState.value = current.copy(currentSpeedKmh = speedKmh)
                }
            }

            AccelState.ARMED -> {
                if (speedKmh > 1.0f) {
                    // Vehicle launch detected!
                    launchStartTime = now
                    integratedDistanceMeters = 0.0
                    _runState.value = current.copy(
                        state = AccelState.RUNNING,
                        currentSpeedKmh = speedKmh,
                        runDurationMillis = 0L
                    )
                } else {
                    _runState.value = current.copy(currentSpeedKmh = speedKmh)
                }
            }

            AccelState.RUNNING -> {
                val elapsed = now - launchStartTime
                integratedDistanceMeters += (speedKmh / 3.6) * dtSec

                var s20 = current.split0to20
                var s30 = current.split0to30
                var s40 = current.split0to40
                var s60 = current.split0to60
                var s80 = current.split0to80
                var s100 = current.split0to100
                var s120 = current.split0to120
                var s80_120 = current.split80to120
                var qmTime = current.quarterMileTimeMillis
                var qmSpeed = current.quarterMileTrapSpeedKmh

                if (s20 == null && speedKmh >= 20f) s20 = elapsed
                if (s30 == null && speedKmh >= 30f) s30 = elapsed
                if (s40 == null && speedKmh >= 40f) s40 = elapsed
                if (s60 == null && speedKmh >= 60f) s60 = elapsed
                if (s80 == null && speedKmh >= 80f) {
                    s80 = elapsed
                    roll80StartTime = now
                }
                if (s100 == null && speedKmh >= 100f) s100 = elapsed
                if (s120 == null && speedKmh >= 120f) {
                    s120 = elapsed
                    if (roll80StartTime > 0L && s80_120 == null) {
                        s80_120 = now - roll80StartTime
                    }
                }

                // 400m / quarter-mile check (402.34m)
                if (qmTime == null && integratedDistanceMeters >= 402.34) {
                    qmTime = elapsed
                    qmSpeed = speedKmh
                }

                val best60 = if (s60 != null) minOf(current.best0to60Millis ?: s60, s60) else current.best0to60Millis
                val best100 = if (s100 != null) minOf(current.best0to100Millis ?: s100, s100) else current.best0to100Millis

                val isDone = s100 != null && (qmTime != null || speedKmh < 50f && elapsed > 20000L)

                _runState.value = current.copy(
                    state = if (isDone) AccelState.COMPLETED else AccelState.RUNNING,
                    currentSpeedKmh = speedKmh,
                    runDurationMillis = elapsed,
                    split0to20 = s20,
                    split0to30 = s30,
                    split0to40 = s40,
                    split0to60 = s60,
                    split0to80 = s80,
                    split0to100 = s100,
                    split0to120 = s120,
                    split80to120 = s80_120,
                    quarterMileTimeMillis = qmTime,
                    quarterMileTrapSpeedKmh = qmSpeed,
                    best0to60Millis = best60,
                    best0to100Millis = best100
                )
            }

            AccelState.COMPLETED -> {
                // If stopped again, arm for another run
                if (speedKmh <= 0.5f) {
                    _runState.value = current.copy(state = AccelState.ARMED, currentSpeedKmh = speedKmh)
                } else {
                    _runState.value = current.copy(currentSpeedKmh = speedKmh)
                }
            }
        }
    }

    fun arm() {
        _runState.value = _runState.value.copy(state = AccelState.ARMED)
    }

    fun disarm() {
        _runState.value = _runState.value.copy(state = AccelState.STANDBY)
    }

    fun reset() {
        launchStartTime = 0L
        roll80StartTime = 0L
        integratedDistanceMeters = 0.0
        val best60 = _runState.value.best0to60Millis
        val best100 = _runState.value.best0to100Millis

        _runState.value = PerformanceRun(
            state = if (_runState.value.currentSpeedKmh <= 0.5f) AccelState.ARMED else AccelState.STANDBY,
            currentSpeedKmh = _runState.value.currentSpeedKmh,
            best0to60Millis = best60,
            best0to100Millis = best100
        )
    }

    companion object {
        fun formatMillis(ms: Long?): String {
            if (ms == null) return "--:--.---"
            val seconds = ms / 1000
            val millis = ms % 1000
            val minutes = seconds / 60
            val remSec = seconds % 60
            return "%02d:%02d.%03d".format(minutes, remSec, millis)
        }
    }
}

