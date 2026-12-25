package com.example.zoomies.data.audio

import android.util.Log
import com.example.zoomies.data.coach.CoachState
import com.example.zoomies.data.coach.DriveSignal
import com.example.zoomies.data.coach.signal
import com.example.zoomies.data.model.VehicleProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** One sound per colour: a rising tick for green, a falling one for orange, an alarm for red. White is silent. */
enum class CoachSound {
    SHIFT_UP_TICK,
    SHIFT_DOWN_TICK,
    DANGER_ALARM
}

/**
 * Decides whether the signal just became something worth a sound, and enforces the cooldowns:
 * shift ticks at least 4 s apart, the same target gear never ticking again within 15 s, and the
 * alarm at most once every 5 s. Pure apart from those remembered times: the caller passes the
 * previous state and the current time, so the rules are testable without Android.
 */
class CoachSoundDecision {

    private var lastTickMs: Long? = null
    private val lastTickByGearMs = HashMap<Int?, Long>()
    private var lastAlarmMs: Long? = null

    fun decide(
        previous: CoachState?,
        current: CoachState,
        shiftSoundsEnabled: Boolean,
        alarmEnabled: Boolean,
        carScreenActive: Boolean,
        nowMs: Long
    ): CoachSound? {
        if (!carScreenActive) return null
        val signal = current.signal
        if (previous != null && previous.signal == signal && (signal == DriveSignal.DANGER || previous.gear == current.gear)) return null

        fun rested(last: Long?, cooldownMs: Long) = last == null || nowMs - last >= cooldownMs
        return when (signal) {
            DriveSignal.GOOD -> null
            DriveSignal.DANGER -> {
                if (!alarmEnabled || !rested(lastAlarmMs, ALARM_COOLDOWN_MS)) return null
                lastAlarmMs = nowMs
                CoachSound.DANGER_ALARM
            }
            DriveSignal.UP, DriveSignal.DOWN -> {
                if (!shiftSoundsEnabled || !rested(lastTickMs, TICK_COOLDOWN_MS) ||
                    !rested(lastTickByGearMs[current.gear], SAME_GEAR_TICK_COOLDOWN_MS)
                ) return null
                lastTickMs = nowMs
                lastTickByGearMs[current.gear] = nowMs
                if (signal == DriveSignal.UP) CoachSound.SHIFT_UP_TICK else CoachSound.SHIFT_DOWN_TICK
            }
        }
    }

    companion object {
        const val TICK_COOLDOWN_MS = 4_000L
        const val SAME_GEAR_TICK_COOLDOWN_MS = 15_000L
        const val ALARM_COOLDOWN_MS = 5_000L
    }
}

/**
 * Plays the coach's sounds while the car screen is showing: a short soft tick for a gear change
 * and three quick pulses for danger. The ticks are at half the lugging volume and the alarm at all
 * of it, so the warning stays louder than the suggestions. Sounds use the
 * navigation-guidance usage while the car screen is active, which is where Android Auto sends
 * them to the car speakers.
 */
class CoachSoundPlayer(private val scope: CoroutineScope) {

    private val decision = CoachSoundDecision()
    private var previousState: CoachState? = null

    @Synchronized
    fun onCoachState(state: CoachState, profile: VehicleProfile, carScreenActive: Boolean) {
        val sound = decision.decide(
            previous = previousState,
            current = state,
            shiftSoundsEnabled = profile.coachShiftSoundsEnabled,
            alarmEnabled = profile.luggingAudioAlertsEnabled,
            carScreenActive = carScreenActive,
            nowMs = System.currentTimeMillis()
        )
        previousState = state
        if (sound == null) return
        val volume = profile.luggingAudioVolume
        scope.launch(Dispatchers.Default) {
            try {
                when (sound) {
                    CoachSound.SHIFT_UP_TICK -> playTick(volume * 0.5f, up = true, navigationGuidance = true)
                    CoachSound.SHIFT_DOWN_TICK -> playTick(volume * 0.5f, up = false, navigationGuidance = true)
                    CoachSound.DANGER_ALARM -> playAlarm(volume)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error playing coach sound", e)
            }
        }
    }

    /** A test tick (rising, like a shift-up) at [volume], on the phone speakers. */
    fun playTestTick(volume: Float) {
        scope.launch(Dispatchers.Default) {
            try {
                playTick(volume, up = true, navigationGuidance = false)
            } catch (e: Exception) {
                Log.e(TAG, "Error playing test tick", e)
            }
        }
    }

    private suspend fun playTick(volume: Float, up: Boolean, navigationGuidance: Boolean) {
        val pcm = SharedTonePlayer.generateSweepWithHannWindow(
            startFreqHz = if (up) 660.0 else 880.0,
            endFreqHz = if (up) 880.0 else 660.0,
            durationSec = 0.06,
            amplitude = volume
        )
        SharedTonePlayer.playPcmBuffer(pcm, SharedTonePlayer.usageFor(navigationGuidance))
    }

    private suspend fun playAlarm(volume: Float) {
        val pulse = SharedTonePlayer.generateSineWaveWithHannWindow(990.0, 0.08, volume)
        val gap = ShortArray((SharedTonePlayer.SAMPLE_RATE * 0.04).toInt())
        SharedTonePlayer.playPcmBuffer(pulse + gap + pulse + gap + pulse, SharedTonePlayer.usageFor(navigationGuidance = true))
    }

    private companion object {
        const val TAG = "CoachSoundPlayer"
    }
}
