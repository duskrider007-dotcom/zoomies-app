package com.example.zoomies.data.hypermiling

import com.example.zoomies.data.model.VehicleProfile

data class KnockStatus(
    /** Current knock retard in degrees (positive number), 0 when none or advancing. */
    val retardDeg: Float = 0f,
    /** True when the retard is outside the allowed leeway and should be shown as a problem. */
    val flagged: Boolean = false,
    /** True when there is retard but it is excused (hard pull or too small). */
    val excused: Boolean = false
)

/**
 * Decides whether knock retard deserves attention.
 *
 * The ECU pulling a little timing while the engine works hard is normal knock control,
 * not a fault. Retard is judged per *episode* (from when retard first exceeds the ignore
 * level until it drops back), so a pull that starts on tip-in at moderate fill and peaks
 * at full fill is treated as one hard pull, not split into pieces.
 *
 * Rules (thresholds from [VehicleProfile]):
 * - Timing added (positive value) is never flagged.
 * - Retard of [VehicleProfile.knockIgnoreDeg] or less is ignored.
 * - Hard-pull episode (fill reached [VehicleProfile.knockHardPullFill]): retard up to
 *   [VehicleProfile.knockHardPullMaxDeg] is excused; more than that is flagged only once
 *   it has lasted [VehicleProfile.knockHardPullMaxMs] without a break.
 * - Otherwise (light load): flagged once the episode has lasted
 *   [VehicleProfile.knockLightLoadHoldMs].
 */
class KnockMonitor {

    private var episodeSince: Long? = null
    private var episodeMaxFill = 0f
    private var overLimitSince: Long? = null

    fun reset() {
        episodeSince = null
        episodeMaxFill = 0f
        overLimitSince = null
    }

    fun update(timestampMs: Long, knockRetard: Float?, fill: Float?, profile: VehicleProfile): KnockStatus {
        val retard = if (knockRetard != null && knockRetard < 0f) -knockRetard else 0f
        if (retard <= profile.knockIgnoreDeg) {
            reset()
            return KnockStatus(retardDeg = retard)
        }

        val since = episodeSince ?: timestampMs
        episodeSince = since
        if (fill != null) episodeMaxFill = maxOf(episodeMaxFill, fill)
        overLimitSince = if (retard > profile.knockHardPullMaxDeg) (overLimitSince ?: timestampMs) else null

        val hardPull = episodeMaxFill >= profile.knockHardPullFill
        val flagged = if (hardPull) {
            val over = overLimitSince
            over != null && timestampMs - over >= profile.knockHardPullMaxMs
        } else {
            timestampMs - since >= profile.knockLightLoadHoldMs
        }
        return KnockStatus(retardDeg = retard, flagged = flagged, excused = !flagged)
    }
}
