package com.example.zoomies.data.model

/**
 * One continuous period where the ECU pulled timing (knock retard outside the ignore level).
 *
 * Recorded live by `TripRecorder` from every telemetry sample, because points are only stored
 * at about 1 Hz and short pulls would otherwise be missed. Legacy trips have no episode list;
 * their episodes are derived from the stored points and marked [derivedFromPoints].
 */
data class KnockEpisode(
    val startMs: Long,
    val endMs: Long,
    val peakRetardDeg: Float,
    val avgRetardDeg: Float,
    /** True when any sample in the episode was flagged by `KnockMonitor`. */
    val flagged: Boolean,
    /** Highest cylinder fill seen during the episode (0-1); null when no load source was available. */
    val maxFill: Float?,
    val rpmAtPeak: Float?,
    val speedAtPeakKmh: Float?,
    val timingAtPeakDeg: Float?,
    val coolantC: Float?,
    val iatC: Float?,
    /** True when the episode reached the hard-pull fill, so the leeway excused it. */
    val hardPull: Boolean = false,
    val sampleCount: Int = 1,
    /** True when the episode was reconstructed from the ~1 Hz point log rather than live samples. */
    val derivedFromPoints: Boolean = false
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}
