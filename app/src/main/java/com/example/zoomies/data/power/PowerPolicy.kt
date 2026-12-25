package com.example.zoomies.data.power

import com.example.zoomies.data.obd.ConnectionState

/**
 * What the app is doing, from a battery point of view.
 *
 * - DRIVING: live engine data, or a trip is recording (including a GPS-only stretch after
 *   the engine stopped, until the trip auto-finishes). Everything runs at full rate.
 * - PARKED: the adapter answers but the car is off. No GPS, no wake lock, slow probing,
 *   and after [PowerPolicy.PARKED_DISCONNECT_MS] the link is dropped so the adapter can sleep.
 * - AWAY: no adapter link. Nothing runs in the background; reconnects back off.
 *
 * When the app is frozen/closed and an adapter has been paired with Android, an inexact
 * AlarmManager check ([backgroundCheckIntervalMs]) wakes the service for a few seconds to see
 * whether the engine is running. Each check either stays up for the trip or disconnects.
 */
enum class PowerMode { DRIVING, PARKED, AWAY }

/** Pure rules for battery use, kept free of Android types so they can be unit tested. */
object PowerPolicy {

    /** Probe the silent bus every 3 s for the first 2 minutes after the engine stops... */
    const val FAST_PROBE_MS = 3_000L
    const val FAST_PROBE_WINDOW_MS = 2 * 60_000L
    /** ...then every 30 s. */
    const val SLOW_PROBE_MS = 30_000L
    /** Car off this long: disconnect so the adapter (and the car's 12 V battery) can rest. */
    const val PARKED_DISCONNECT_MS = 10 * 60_000L
    /** After a parking disconnect, look in on the car this often (connect, one probe, leave). */
    const val PARKED_RECHECK_MS = 5 * 60_000L
    /** After a trip ends and nothing is connected, the foreground service stays this long. */
    const val SERVICE_LINGER_MS = 3 * 60_000L
    /** Wake lock is taken with this timeout and refreshed while driving, so it can never leak. */
    const val WAKE_LOCK_REFRESH_MS = 10 * 60_000L

    // Background "is the car on?" checks while the app is closed/frozen. These are inexact
    // AlarmManager alarms: 5 min for the first 2 h, then 15 min up to 24 h, then every 30 min.
    const val BG_CHECK_FAST_MS = 5 * 60_000L
    const val BG_CHECK_MEDIUM_MS = 15 * 60_000L
    const val BG_CHECK_SLOW_MS = 30 * 60_000L
    const val BG_CHECK_FAST_WINDOW_MS = 2 * 60 * 60_000L
    const val BG_CHECK_MEDIUM_WINDOW_MS = 24 * 60 * 60_000L
    /** Engine-running threshold; a background check that sees this stays up for the trip. */
    const val BG_CHECK_ENGINE_RPM = 300f

    /** Adapter not found: after the quick retries, wait 1 min; after 30 min away, 5 min. */
    const val AWAY_RETRY_MS = 60_000L
    const val AWAY_LONG_RETRY_MS = 5 * 60_000L
    const val AWAY_LONG_AFTER_MS = 30 * 60_000L
    private val QUICK_BACKOFF_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L)

    fun mode(connection: ConnectionState, tripActive: Boolean): PowerMode = when {
        tripActive || connection == ConnectionState.CONNECTED -> PowerMode.DRIVING
        connection == ConnectionState.CONNECTED_NO_DATA -> PowerMode.PARKED
        else -> PowerMode.AWAY
    }

    fun gpsWanted(mode: PowerMode): Boolean = mode == PowerMode.DRIVING
    fun wakeLockWanted(mode: PowerMode): Boolean = mode == PowerMode.DRIVING
    fun keepScreenOn(mode: PowerMode, settingEnabled: Boolean): Boolean = settingEnabled && mode == PowerMode.DRIVING

    /** Interval between "is the car on?" probes, given how long the bus has been silent. */
    fun probeIntervalMs(silentForMs: Long): Long =
        if (silentForMs < FAST_PROBE_WINDOW_MS) FAST_PROBE_MS else SLOW_PROBE_MS

    fun shouldDisconnectParked(silentForMs: Long): Boolean = silentForMs >= PARKED_DISCONNECT_MS

    /**
     * Wait before the next connection attempt.
     * @param failedAttempts consecutive failures so far (1 after the first failure)
     * @param awayForMs time since the first failure of this streak
     */
    fun reconnectDelayMs(failedAttempts: Int, awayForMs: Long): Long = when {
        failedAttempts <= QUICK_BACKOFF_MS.size -> QUICK_BACKOFF_MS[maxOf(0, failedAttempts - 1)]
        awayForMs >= AWAY_LONG_AFTER_MS -> AWAY_LONG_RETRY_MS
        else -> AWAY_RETRY_MS
    }

    /** After the quick retries, try only the socket type that worked before (one radio page, not three). */
    fun useQuickConnect(failedAttempts: Int): Boolean = failedAttempts >= QUICK_BACKOFF_MS.size

    /**
     * How often to have Android wake the app for a "is the engine on?" check, given how long it
     * has been since the last engine activity. Inexact alarms only; no exact-alarm permission.
     */
    fun backgroundCheckIntervalMs(sinceLastEngineActivityMs: Long): Long = when {
        sinceLastEngineActivityMs < BG_CHECK_FAST_WINDOW_MS -> BG_CHECK_FAST_MS
        sinceLastEngineActivityMs < BG_CHECK_MEDIUM_WINDOW_MS -> BG_CHECK_MEDIUM_MS
        else -> BG_CHECK_SLOW_MS
    }

    /**
     * The background check's start/stop decision: if one fresh probe shows the engine running,
     * stay up and let the normal flow start the trip; otherwise disconnect and stop.
     */
    fun shouldKeepServiceAfterBackgroundCheck(rpm: Float?): Boolean =
        (rpm ?: 0f) >= BG_CHECK_ENGINE_RPM

    /**
     * Alarms are only useful when there is an adapter to connect to, Android has paired it, and
     * automatic trip recording is on.
     */
    fun shouldScheduleBackgroundChecks(
        adapterSaved: Boolean,
        companionAssociated: Boolean,
        autoTripRecording: Boolean
    ): Boolean = adapterSaved && companionAssociated && autoTripRecording
}
