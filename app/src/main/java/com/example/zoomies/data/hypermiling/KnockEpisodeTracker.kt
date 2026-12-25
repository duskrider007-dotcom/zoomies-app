package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.KnockEpisode

/**
 * Groups knock-retard samples into episodes.
 *
 * Rule (shared with `KnockMonitor`): the knock PID value is negative when the ECU pulls timing,
 * so retard = −value. An episode starts when retard exceeds the ignore level and ends at the
 * first sample with retard at or below it, a sample without a knock value, or a gap longer
 * than [GAP_MS] between samples.
 *
 * Used live by `TripRecorder` (one call per telemetry sample, so peaks are accurate) and to
 * reconstruct episodes from the ~1 Hz point log of trips recorded before episodes existed.
 */
class KnockEpisodeTracker(
    ignoreDeg: Float = DEFAULT_IGNORE_DEG,
    hardPullFill: Float = DEFAULT_HARD_PULL_FILL,
    private val maxEpisodes: Int = MAX_EPISODES,
    /** True when samples come from the 1 Hz point log, so episodes are marked approximate. */
    private val derivedFromPoints: Boolean = false
) {
    /** Retard at or below this many degrees is ignored (see VehicleProfile.knockIgnoreDeg). */
    @Volatile var ignoreDeg: Float = ignoreDeg
    /** A pull at or above this fill is a hard pull (see VehicleProfile.knockHardPullFill). */
    @Volatile var hardPullFill: Float = hardPullFill

    private class Builder(
        val startMs: Long,
        var lastSampleMs: Long,
        var peakRetardDeg: Float,
        var retardSum: Float,
        var sampleCount: Int,
        var flagged: Boolean,
        var maxFill: Float?,
        var rpmAtPeak: Float?,
        var speedAtPeakKmh: Float?,
        var timingAtPeakDeg: Float?,
        var coolantC: Float?,
        var iatC: Float?
    )

    private val completed = ArrayList<KnockEpisode>()
    private var open: Builder? = null

    /** True when the per-trip cap was reached and later episodes were dropped. */
    var truncated = false
        private set

    /**
     * Feeds one sample. [knockRetard] is the raw PID value (negative = retard); null means the
     * value was not available, which ends any open episode.
     */
    fun add(
        timestampMs: Long,
        knockRetard: Float?,
        fill: Float?,
        flagged: Boolean,
        rpm: Float?,
        speedKmh: Float?,
        timingDeg: Float?,
        coolantC: Float?,
        iatC: Float?
    ) {
        val retard = knockRetard?.let { if (it < 0f) -it else 0f }

        // A long gap is a new episode: the car was not sampled in between, so the previous
        // episode ends at its last sample rather than stretching across the gap.
        open?.let { current ->
            if (timestampMs - current.lastSampleMs > GAP_MS) close(current, current.lastSampleMs)
        }

        val current = open
        if (retard == null || retard <= ignoreDeg) {
            current?.let { close(it, timestampMs) }
            return
        }

        if (current == null) {
            open = Builder(
                startMs = timestampMs,
                lastSampleMs = timestampMs,
                peakRetardDeg = retard,
                retardSum = retard,
                sampleCount = 1,
                flagged = flagged,
                maxFill = fill,
                rpmAtPeak = rpm,
                speedAtPeakKmh = speedKmh,
                timingAtPeakDeg = timingDeg,
                coolantC = coolantC,
                iatC = iatC
            )
        } else {
            current.lastSampleMs = timestampMs
            current.retardSum += retard
            current.sampleCount++
            current.flagged = current.flagged || flagged
            if (fill != null) current.maxFill = maxOf(current.maxFill ?: fill, fill)
            if (retard > current.peakRetardDeg) {
                current.peakRetardDeg = retard
                current.rpmAtPeak = rpm
                current.speedAtPeakKmh = speedKmh
                current.timingAtPeakDeg = timingDeg
                current.coolantC = coolantC
                current.iatC = iatC
            }
        }
    }

    /** Closes an episode still open at the end of the trip, at its last sampled moment. */
    fun finish() {
        open?.let { close(it, it.lastSampleMs) }
    }

    /** Restores episodes recovered from a crash journal, keeping the cap in force. */
    fun seed(episodes: List<KnockEpisode>, wasTruncated: Boolean = false) {
        truncated = truncated || wasTruncated
        for (episode in episodes) {
            if (completed.size >= maxEpisodes) {
                truncated = true
                return
            }
            completed.add(episode)
        }
    }

    fun reset() {
        completed.clear()
        open = null
        truncated = false
    }

    /** A copy: the caller keeps recording while TripSessions capture this list. */
    fun snapshot(): List<KnockEpisode> = ArrayList(completed)

    private fun close(episode: Builder, endMs: Long) {
        open = null
        if (completed.size >= maxEpisodes) {
            truncated = true
            return
        }
        completed.add(
            KnockEpisode(
                startMs = episode.startMs,
                endMs = maxOf(endMs, episode.startMs),
                peakRetardDeg = episode.peakRetardDeg,
                avgRetardDeg = if (episode.sampleCount > 0) episode.retardSum / episode.sampleCount else 0f,
                flagged = episode.flagged,
                maxFill = episode.maxFill,
                rpmAtPeak = episode.rpmAtPeak,
                speedAtPeakKmh = episode.speedAtPeakKmh,
                timingAtPeakDeg = episode.timingAtPeakDeg,
                coolantC = episode.coolantC,
                iatC = episode.iatC,
                hardPull = (episode.maxFill ?: 0f) >= hardPullFill,
                sampleCount = episode.sampleCount,
                derivedFromPoints = derivedFromPoints
            )
        )
    }

    companion object {
        /** Matches VehicleProfile.knockIgnoreDeg. */
        const val DEFAULT_IGNORE_DEG = 0.1f
        /** Matches VehicleProfile.knockHardPullFill. */
        const val DEFAULT_HARD_PULL_FILL = 0.85f
        const val MAX_EPISODES = 1000
        /** Samples more than this far apart (ms) belong to separate episodes. */
        const val GAP_MS = 2000L
    }
}
