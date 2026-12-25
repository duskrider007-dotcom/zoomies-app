package com.example.zoomies.data.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.example.zoomies.data.hypermiling.LuggingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Hann-windowed PCM tones shared by the lugging alerts and the coach sounds, so there is one
 * place that knows how a tone is built and played. A tone played with
 * [AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE] goes to the car speakers while Android
 * Auto is showing; the sonification usage is the default everywhere else.
 */
internal object SharedTonePlayer {

    const val SAMPLE_RATE = 44100

    fun usageFor(navigationGuidance: Boolean): Int =
        if (navigationGuidance) {
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE
        } else {
            AudioAttributes.USAGE_ASSISTANCE_SONIFICATION
        }

    fun generateSineWaveWithHannWindow(freqHz: Double, durationSec: Double, amplitude: Float): ShortArray {
        val numSamples = (durationSec * SAMPLE_RATE).toInt()
        val buffer = ShortArray(numSamples)
        val maxAmp = (32767 * amplitude.coerceIn(0.05f, 1.0f)).toInt()

        for (i in 0 until numSamples) {
            // Hann window: 0.5 * (1 - cos(2*pi*i / N)) prevents audio clipping and pops
            val window = 0.5 * (1.0 - kotlin.math.cos(2.0 * PI * i / (numSamples - 1)))
            val angle = 2.0 * PI * i * freqHz / SAMPLE_RATE
            val sampleVal = (sin(angle) * maxAmp * window).toInt()
            buffer[i] = sampleVal.coerceIn(-32768, 32767).toShort()
        }
        return buffer
    }

    /** One Hann-windowed tone gliding linearly from [startFreqHz] to [endFreqHz]. */
    fun generateSweepWithHannWindow(
        startFreqHz: Double,
        endFreqHz: Double,
        durationSec: Double,
        amplitude: Float
    ): ShortArray {
        val numSamples = (durationSec * SAMPLE_RATE).toInt().coerceAtLeast(2)
        val buffer = ShortArray(numSamples)
        val maxAmp = (32767 * amplitude.coerceIn(0.05f, 1.0f)).toInt()
        var phase = 0.0
        for (i in 0 until numSamples) {
            val fraction = i.toDouble() / (numSamples - 1)
            val freqHz = startFreqHz + (endFreqHz - startFreqHz) * fraction
            phase += 2.0 * PI * freqHz / SAMPLE_RATE
            val window = 0.5 * (1.0 - kotlin.math.cos(2.0 * PI * i / (numSamples - 1)))
            val sampleVal = (sin(phase) * maxAmp * window).toInt()
            buffer[i] = sampleVal.coerceIn(-32768, 32767).toShort()
        }
        return buffer
    }

    suspend fun playPcmBuffer(pcmData: ShortArray, usage: Int = AudioAttributes.USAGE_ASSISTANCE_SONIFICATION) {
        var track: AudioTrack? = null
        try {
            val bufferSize = pcmData.size * 2 // 16-bit = 2 bytes per sample
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            track.write(pcmData, 0, pcmData.size)
            track.play()

            val durationMs = (pcmData.size * 1000L) / SAMPLE_RATE
            kotlinx.coroutines.delay(durationMs + 30L)
        } catch (e: Exception) {
            Log.e("SharedTonePlayer", "Audio playback failure", e)
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Exception) {}
        }
    }
}

/**
 * On-device acoustic tone synthesizer using pure Android [AudioTrack] PCM generation.
 * Produces smooth, click-free Hann-windowed sine waves without needing any external audio assets.
 */
class LuggingSoundManager(private val scope: CoroutineScope) {

    private var lastAboutToLugTime = 0L
    private var lastLuggingAlertTime = 0L

    companion object {
        private const val SAMPLE_RATE = 44100
        private const val ABOUT_TO_LUG_COOLDOWN_MS = 5000L
        private const val LUGGING_ALERT_COOLDOWN_MS = 2800L
    }

    /**
     * Dispatches audio notifications depending on the active [LuggingState].
     */
    fun onLuggingStateChanged(
        state: LuggingState,
        isEnabled: Boolean,
        volume: Float,
        useNavigationGuidance: Boolean = false
    ) {
        if (!isEnabled) return
        val now = System.currentTimeMillis()

        when (state) {
            LuggingState.LUGGING -> {
                if (now - lastLuggingAlertTime >= LUGGING_ALERT_COOLDOWN_MS) {
                    lastLuggingAlertTime = now
                    scope.launch(Dispatchers.Default) {
                        playLuggingWarningTone(volume, useNavigationGuidance)
                    }
                }
            }
            LuggingState.ABOUT_TO_LUG -> {
                if (now - lastAboutToLugTime >= ABOUT_TO_LUG_COOLDOWN_MS && now - lastLuggingAlertTime >= 3000L) {
                    lastAboutToLugTime = now
                    scope.launch(Dispatchers.Default) {
                        playAboutToLugTone(volume, useNavigationGuidance)
                    }
                }
            }
            LuggingState.NONE -> {
                // No sound
            }
        }
    }

    fun playAboutToLugTestSound(volume: Float = 0.8f, useNavigationGuidance: Boolean = false) {
        scope.launch(Dispatchers.Default) {
            playAboutToLugTone(volume, useNavigationGuidance)
        }
    }

    fun playLuggingWarningTestSound(volume: Float = 0.8f, useNavigationGuidance: Boolean = false) {
        scope.launch(Dispatchers.Default) {
            playLuggingWarningTone(volume, useNavigationGuidance)
        }
    }

    /**
     * Soft ascending double chime: D5 (587 Hz) -> F#5 (740 Hz), 90ms duration each with 25ms gap.
     */
    private suspend fun playAboutToLugTone(volume: Float, useNavigationGuidance: Boolean = false) {
        try {
            val chime1 = SharedTonePlayer.generateSineWaveWithHannWindow(587.33, 0.09, volume * 0.7f)
            val gap = ShortArray((SharedTonePlayer.SAMPLE_RATE * 0.025).toInt())
            val chime2 = SharedTonePlayer.generateSineWaveWithHannWindow(739.99, 0.11, volume * 0.75f)

            val totalPcm = ShortArray(chime1.size + gap.size + chime2.size)
            System.arraycopy(chime1, 0, totalPcm, 0, chime1.size)
            System.arraycopy(gap, 0, totalPcm, chime1.size, gap.size)
            System.arraycopy(chime2, 0, totalPcm, chime1.size + gap.size, chime2.size)

            SharedTonePlayer.playPcmBuffer(totalPcm, SharedTonePlayer.usageFor(useNavigationGuidance))
        } catch (e: Exception) {
            Log.e("LuggingSoundManager", "Error generating About-to-Lug sound", e)
        }
    }

    /**
     * Urgent descending alert pulse: A5 (880 Hz) -> C5 (523 Hz), rapid 100ms bursts.
     */
    private suspend fun playLuggingWarningTone(volume: Float, useNavigationGuidance: Boolean = false) {
        try {
            val pulse1 = SharedTonePlayer.generateSineWaveWithHannWindow(880.0, 0.10, volume * 0.95f)
            val gap1 = ShortArray((SharedTonePlayer.SAMPLE_RATE * 0.035).toInt())
            val pulse2 = SharedTonePlayer.generateSineWaveWithHannWindow(523.25, 0.13, volume * 0.95f)

            val totalPcm = ShortArray(pulse1.size + gap1.size + pulse2.size)
            System.arraycopy(pulse1, 0, totalPcm, 0, pulse1.size)
            System.arraycopy(gap1, 0, totalPcm, pulse1.size, gap1.size)
            System.arraycopy(pulse2, 0, totalPcm, pulse1.size + gap1.size, pulse2.size)

            SharedTonePlayer.playPcmBuffer(totalPcm, SharedTonePlayer.usageFor(useNavigationGuidance))
        } catch (e: Exception) {
            Log.e("LuggingSoundManager", "Error generating Lugging Warning sound", e)
        }
    }
}
