package com.example.zoomies.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.altitude.AltitudeConverterCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/** A GPS fix with altitude converted to height above mean sea level. */
data class GpsFix(
    val location: Location,
    /** Height above mean sea level (orthometric), or null if it could not be derived. */
    val altitudeMslM: Double?,
    /** Raw WGS84 ellipsoid height as reported by the GNSS chip. */
    val altitudeEllipsoidM: Double?,
    val verticalAccuracyM: Float?
) {
    /** Age of this fix in ms, based on the monotonic clock (immune to wall-clock changes). */
    fun ageMs(): Long = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L
}

/** Why trips may be missing a route; shown as a banner so a whole trip is not lost silently. */
enum class GpsAvailability {
    OK,
    /** The phone's Location setting is off. */
    LOCATION_OFF,
    /** Location permission is not granted. */
    NO_PERMISSION,
    /** Listening while driving but no fix for [GpsTracker.NO_FIX_WARN_MS] (blocked in background, or no sky). */
    NO_FIX
}

class GpsTracker(private val context: Context) : LocationListener {

    private val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val altitudeExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "GpsAltitude").apply { isDaemon = true } }

    private val _currentLocation = MutableStateFlow<Location?>(null)
    val currentLocation: StateFlow<Location?> = _currentLocation.asStateFlow()

    private val _currentFix = MutableStateFlow<GpsFix?>(null)
    val currentFix: StateFlow<GpsFix?> = _currentFix.asStateFlow()

    private val _isGpsEnabled = MutableStateFlow(false)
    val isGpsEnabled: StateFlow<Boolean> = _isGpsEnabled.asStateFlow()

    private val _availability = MutableStateFlow(GpsAvailability.OK)
    val availability: StateFlow<GpsAvailability> = _availability.asStateFlow()

    @Volatile private var isListening = false
    @Volatile private var listeningSinceMs = 0L

    // Location can be switched on or off at any time, including mid-trip.
    private val providersReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = onProvidersChanged()
    }

    init {
        ContextCompat.registerReceiver(
            context, providersReceiver,
            IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        refreshAvailability()
    }

    private fun providersOn(): Boolean =
        locationManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true ||
            locationManager?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true

    /** Re-reads the permission and Location setting (call when the app returns to the foreground). */
    fun refreshAvailability() {
        val on = providersOn()
        _isGpsEnabled.value = on
        _availability.value = when {
            !hasLocationPermission() -> GpsAvailability.NO_PERMISSION
            !on -> GpsAvailability.LOCATION_OFF
            isListening && _availability.value == GpsAvailability.NO_FIX && freshFix(NO_FIX_WARN_MS) == null -> GpsAvailability.NO_FIX
            else -> GpsAvailability.OK
        }
    }

    /** Called about once a second while driving: flags a listener that never gets a fix. */
    fun checkForMissingFix() {
        if (!isListening || _availability.value != GpsAvailability.OK && _availability.value != GpsAvailability.NO_FIX) return
        val sinceStart = SystemClock.elapsedRealtime() - listeningSinceMs
        val noFix = sinceStart >= NO_FIX_WARN_MS && freshFix(NO_FIX_WARN_MS) == null
        _availability.value = if (noFix) GpsAvailability.NO_FIX else GpsAvailability.OK
    }

    private fun onProvidersChanged() {
        refreshAvailability()
        if (isListening) registerForProviders()
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    /** Returns the latest fix only if it is younger than [maxAgeMs]. */
    fun freshFix(maxAgeMs: Long = 3000L): GpsFix? = _currentFix.value?.takeIf { it.ageMs() in 0..maxAgeMs }

    @SuppressLint("MissingPermission")
    fun start() {
        refreshAvailability()
        if (!hasLocationPermission()) {
            Log.w(TAG, "Location permissions not granted.")
            return
        }
        if (isListening) return
        isListening = true
        listeningSinceMs = SystemClock.elapsedRealtime()

        try {
            // Seed the map position only. Old fixes are never used for trip data because
            // freshFix() rejects them by age.
            val lastGps = locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            val lastNet = locationManager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            val bestLast = listOfNotNull(lastGps, lastNet).maxByOrNull { it.elapsedRealtimeNanos }
            if (bestLast != null) _currentLocation.value = bestLast
        } catch (e: Exception) {
            Log.w(TAG, "No last known location", e)
        }
        registerForProviders()
        Log.d(TAG, "Location updates started (driving).")
    }

    /**
     * (Re)subscribes to the best enabled provider. With Location off nothing is requested, but
     * [providersReceiver] calls this again as soon as it is switched on, so the trip picks up GPS.
     */
    @SuppressLint("MissingPermission")
    private fun registerForProviders() {
        try {
            locationManager?.removeUpdates(this)
            val isGpsOn = locationManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
            val isNetOn = locationManager?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true
            // minDistance = 0: keep receiving fixes while stopped, otherwise the last moving
            // fix (and its speed) stays "current" indefinitely.
            // Network location only as a fallback: while GPS is available it adds work and
            // its fixes are rejected anyway.
            when {
                isGpsOn -> locationManager?.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
                isNetOn -> locationManager?.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 0f, this, Looper.getMainLooper())
                else -> Log.w(TAG, "Location is off; waiting for it to be switched on.")
            }
            if (isGpsOn || isNetOn) listeningSinceMs = SystemClock.elapsedRealtime()
        } catch (e: SecurityException) {
            Log.e(TAG, "Location permission refused", e)
            _availability.value = GpsAvailability.NO_PERMISSION
        } catch (e: Exception) {
            Log.e(TAG, "Error starting GPS listener", e)
        }
    }

    fun stop() {
        if (!isListening) return
        try {
            locationManager?.removeUpdates(this)
            isListening = false
            if (_availability.value == GpsAvailability.NO_FIX) _availability.value = GpsAvailability.OK
            Log.d(TAG, "Location updates stopped (not driving).")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping GPS listener", e)
        }
    }

    override fun onLocationChanged(location: Location) {
        if (location.accuracy > 65f) return

        val curr = _currentLocation.value
        if (curr != null) {
            val isFromGps = location.provider == LocationManager.GPS_PROVIDER
            val currIsFromGps = curr.provider == LocationManager.GPS_PROVIDER
            val currAgeMs = (SystemClock.elapsedRealtimeNanos() - curr.elapsedRealtimeNanos) / 1_000_000L
            // Do not let a coarse network fix replace a fresh, accurate GPS fix.
            if (!isFromGps && currIsFromGps && currAgeMs < 5000L && curr.accuracy < 30f) return
            val isNewer = location.elapsedRealtimeNanos >= curr.elapsedRealtimeNanos
            if (!isNewer && location.accuracy >= curr.accuracy * 0.75f) return
        }
        _currentLocation.value = location

        // Geoid conversion may read model data from disk: never on the main thread.
        // An exception escaping this Runnable would reach the thread's uncaught handler and
        // crash the app, so contain it here.
        altitudeExecutor.execute {
            try {
                publishFix(location)
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to publish GPS fix", e)
            }
        }
    }

    private fun publishFix(location: Location) {
        val ellipsoid = if (location.hasAltitude()) location.altitude else null
        var msl: Double? = null
        if (ellipsoid != null) {
            if (!LocationCompat.hasMslAltitude(location)) {
                try {
                    AltitudeConverterCompat.addMslAltitudeToLocation(context, location)
                } catch (e: Exception) {
                    Log.w(TAG, "MSL altitude conversion failed", e)
                }
            }
            if (LocationCompat.hasMslAltitude(location)) msl = LocationCompat.getMslAltitudeMeters(location)
        }
        val vAcc = if (LocationCompat.hasVerticalAccuracy(location)) LocationCompat.getVerticalAccuracyMeters(location) else null
        _currentFix.value = GpsFix(location, msl, ellipsoid, vAcc)
    }

    override fun onProviderEnabled(provider: String) = onProvidersChanged()

    override fun onProviderDisabled(provider: String) = onProvidersChanged()

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    companion object {
        private const val TAG = "GpsTracker"
        const val NO_FIX_WARN_MS = 60_000L
    }
}
