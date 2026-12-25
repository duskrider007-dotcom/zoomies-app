package com.example.zoomies.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.Manifest
import android.app.Service
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.zoomies.MainActivity
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.hypermiling.EconomyFormat
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.UnitSystem
import com.example.zoomies.data.obd.ConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.example.zoomies.data.power.PowerMode
import com.example.zoomies.data.power.PowerPolicy

/**
 * Foreground service that keeps logging alive with the screen off.
 *
 * Battery rules (see [PowerPolicy]):
 * - It is started by the repository when the adapter connects or a trip starts, not at app launch.
 * - A [PowerManager.PARTIAL_WAKE_LOCK] is held only while driving, with a short timeout that
 *   is refreshed, so it can never be left held.
 * - The notification is re-posted only when its text changes, at most every 10 s.
 * - Once nothing is connected and no trip is recording for [PowerPolicy.SERVICE_LINGER_MS],
 *   the service stops itself.
 */
class ZoomiesLoggingService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var notificationUpdateJob: Job? = null
    private var backgroundCheckJob: Job? = null
    /** Set when this service lifetime began from an AlarmManager check. */
    @Volatile private var startedFromBackgroundCheck = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = buildNotification("Starting Zoomies Telemetry...")

        if (!enterForeground(notification)) {
            // Android refused the foreground service (missing permission, or a background
            // restart that may not use the location type). Stop cleanly instead of crashing.
            Log.w(TAG, "Could not enter foreground; stopping service.")
            isStarting = false
            stopSelf()
            return
        }

        isRunning = true
        isStarting = false
        TelemetryRepository.getInstance(applicationContext).start()
        startNotificationTicker()
        startPowerWatcher()
    }

    /**
     * Declares only the foreground service types whose permissions are granted. On Android 14+
     * declaring connectedDevice without BLUETOOTH_CONNECT, or location without a location
     * permission, throws SecurityException.
     */
    private fun enterForeground(notification: Notification): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return try { startForeground(NOTIFICATION_ID, notification); true } catch (e: Exception) { false }
        }
        val types = foregroundTypes(this)
        if (types == 0) return false
        val btGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val btType = if (btGranted) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0

        // Try with everything allowed, then without location (not permitted from background), then give up.
        for (candidate in listOf(types, btType).distinct()) {
            if (candidate == 0) continue
            try {
                startForeground(NOTIFICATION_ID, notification, candidate)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "startForeground(types=$candidate) refused: ${e.message}")
            }
        }
        return false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            Log.d(TAG, "Stop action requested from notification.")
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_CHECK) {
            startedFromBackgroundCheck = true
            runBackgroundCheck()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.d(TAG, "ZoomiesLoggingService destroying. Releasing wake lock...")
        isRunning = false
        isStarting = false
        notificationUpdateJob?.cancel()
        backgroundCheckJob?.cancel()
        serviceScope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    /**
     * One background check: wake the connection loop (`onBackgroundCheckWake`, which also clears
     * a parked sleep), wait briefly for a fresh RPM reply, then either stay up for the trip (the
     * normal auto-start rule sees RPM ≥ 300) or park the link — dropping it while keeping the
     * reconnect target and supervisor, so the next wake reconnects — re-arm the next alarm and
     * stop. Bounded to ~30 s so a check cannot burn battery.
     */
    private fun runBackgroundCheck() {
        if (backgroundCheckJob?.isActive == true) return
        backgroundCheckJob = serviceScope.launch {
            val repository = TelemetryRepository.getInstance(applicationContext)
            repository.onBackgroundCheckWake()
            val deadline = SystemClock.elapsedRealtime() + BG_CHECK_TIMEOUT_MS
            var rpm: Float? = null
            while (isActive && SystemClock.elapsedRealtime() < deadline) {
                val reading = repository.sensorReadings.value[ObdPid.ENGINE_RPM]
                val age = reading?.let { System.currentTimeMillis() - it.timestamp }
                if (reading != null && age != null && age in 0..BG_CHECK_FRESH_MS) {
                    rpm = reading.rawValue
                    break
                }
                delay(500L)
            }
            if (PowerPolicy.shouldKeepServiceAfterBackgroundCheck(rpm)) {
                Log.d(TAG, "Background check: engine running (${rpm?.toInt()} rpm); staying up for the trip")
                return@launch
            }
            if (repository.isAppVisible) {
                Log.d(TAG, "Background check: no engine data, but the app is open; leaving the link up")
            } else {
                Log.d(TAG, "Background check: no engine data; parking the link and re-arming")
                runCatching {
                    repository.connectionManager.sleepWhileParked("No engine at the background check: disconnected so the adapter can sleep")
                }
            }
            BackgroundCheckScheduler.update(
                applicationContext,
                repository.isBackgroundChecksEnabled(),
                repository.lastEngineActivityMs
            )
            stopSelf()
        }
    }

    /** Holds the CPU awake only while driving; stops the service after it has been idle a while. */
    private fun startPowerWatcher() {
        serviceScope.launch {
            val repository = TelemetryRepository.getInstance(applicationContext)
            var idleSince: Long? = null
            while (isActive) {
                val mode = repository.powerMode.value
                if (PowerPolicy.wakeLockWanted(mode)) refreshWakeLock() else releaseWakeLock()

                val now = System.currentTimeMillis()
                idleSince = if (mode == PowerMode.AWAY) (idleSince ?: now) else null
                if (idleSince != null && now - idleSince >= PowerPolicy.SERVICE_LINGER_MS) {
                    Log.d(TAG, "Idle for ${PowerPolicy.SERVICE_LINGER_MS / 1000}s: stopping service")
                    stopSelf()
                    return@launch
                }
                // Re-evaluate on the next mode change, or in 1 min at the latest.
                withTimeoutOrNull(60_000L) { repository.powerMode.first { it != mode } }
            }
        }
    }

    /** (Re)takes the wake lock with a short timeout, so a missed release cannot drain the battery. */
    private fun refreshWakeLock() {
        try {
            val lock = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Zoomies:DrivingWakeLock")
                .apply { setReferenceCounted(false) }
                .also { wakeLock = it; Log.d(TAG, "Wake lock taken (driving)") }
            lock.acquire(PowerPolicy.WAKE_LOCK_REFRESH_MS)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to acquire wake lock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let {
                if (it.isHeld) {
                    it.release()
                    Log.d(TAG, "Partial WakeLock released.")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing WakeLock", e)
        } finally {
            wakeLock = null
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Zoomies Persistent Telemetry",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps OBD-II logging and GPS active while screen is off"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ZoomiesLoggingService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Zoomies: 2012 Mazda 3 GS-SKY")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun startNotificationTicker() {
        notificationUpdateJob = serviceScope.launch {
            val repository = TelemetryRepository.getInstance(applicationContext)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            var lastText: String? = null

            while (isActive) {
                val connState = repository.connectionManager.connectionState.value
                val isConn = connState == ConnectionState.CONNECTED
                val currentTrip = repository.tripRecorder.currentTrip.value
                val isTripActive = currentTrip != null
                val tripPrefix = if (startedFromBackgroundCheck) "Recording trip — started automatically" else "Recording trip"
                val tripKm = currentTrip?.let { "%.1f".format(it.distanceKm) } ?: "0.0"
                val tripAvg = currentTrip?.let {
                    if (it.economyDistanceKm > 0.05f) EconomyFormat.lPer100(it.averageLPer100Km, zeroText = "—") else "—"
                } ?: "—"

                // A trip without GPS has no map: say so where it can be seen with the app closed.
                val gpsWarning = when (repository.gpsTracker.availability.value) {
                    com.example.zoomies.data.location.GpsAvailability.LOCATION_OFF -> "⚠ Location is off: no route map"
                    com.example.zoomies.data.location.GpsAvailability.NO_PERMISSION -> "⚠ Location not allowed: no route map"
                    com.example.zoomies.data.location.GpsAvailability.NO_FIX -> "⚠ No GPS fix"
                    com.example.zoomies.data.location.GpsAvailability.OK -> null
                }

                val text = when {
                    isTripActive && gpsWarning != null -> "$tripPrefix • $gpsWarning"
                    isTripActive && isConn -> "$tripPrefix • $tripKm km • $tripAvg L/100 avg"
                    isConn -> "Connected • engine data live"
                    connState == ConnectionState.CONNECTED_NO_DATA -> "Adapter connected • car is off"
                    connState == ConnectionState.CONNECTING || connState == ConnectionState.INITIALIZING_ELM327 -> "Connecting to the OBD adapter…"
                    isTripActive -> "$tripPrefix • $tripKm km • GPS only (engine off)"
                    else -> "Waiting for the OBD adapter (stops automatically when idle)"
                }

                // Re-posting a notification wakes the system UI: only do it when the text changed.
                if (text != lastText) {
                    lastText = text
                    try {
                        nm.notify(NOTIFICATION_ID, buildNotification(text))
                    } catch (_: Exception) {}
                }

                // Connection changes show at once; trip text refreshes every 10 s at most.
                withTimeoutOrNull(10_000L) { repository.connectionManager.connectionState.first { it != connState } }
            }
        }
    }

    companion object {
        private const val TAG = "ZoomiesService"
        const val CHANNEL_ID = "zoomies_telemetry_channel"
        const val NOTIFICATION_ID = 4040
        const val ACTION_STOP_SERVICE = "com.example.zoomies.STOP_LOGGING_SERVICE"
        const val ACTION_CHECK = "com.example.zoomies.action.BACKGROUND_CHECK"
        private const val BG_CHECK_TIMEOUT_MS = 25_000L
        private const val BG_CHECK_FRESH_MS = 3_000L

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var isStarting: Boolean = false

        /**
         * Foreground service types this process may declare right now. Mirrors
         * [ZoomiesLoggingService.enterForeground]: starting the service without one of these
         * makes Android kill the app with "did not then call Service.startForeground()".
         */
        private fun foregroundTypes(context: Context): Int {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                return FALLBACK_SERVICE_TYPE
            }
            val btGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val locGranted =
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

            val btType = if (btGranted) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
            val locType = if (locGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
            return btType or locType
        }

        /** Pre-Q there are no foreground service types; any non-zero sentinel means "allowed". */
        private const val FALLBACK_SERVICE_TYPE = 1

        fun start(context: Context) {
            if (isRunning || isStarting) return
            if (foregroundTypes(context) == 0) {
                // Neither connectedDevice (BLUETOOTH_CONNECT) nor location can be declared, so
                // onCreate would have to stopSelf() and Android would crash the app.
                Log.w(TAG, "Not starting logging service: no foreground service permission granted")
                return
            }
            try {
                isStarting = true
                val intent = Intent(context, ZoomiesLoggingService::class.java)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                // ForegroundServiceStartNotAllowedException (Android 12+) when started from background.
                isStarting = false
                Log.w(TAG, "Could not start logging service: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ZoomiesLoggingService::class.java)
            context.stopService(intent)
        }

        /**
         * Starts the service for one background vehicle check. Only used by the alarm receiver
         * when the process is not alive; the companion-device association makes this background
         * start legal. Any refusal is swallowed: the next alarm will try again.
         */
        fun startCheck(context: Context) {
            if (isRunning || isStarting) return
            try {
                isStarting = true
                val intent = Intent(context, ZoomiesLoggingService::class.java).setAction(ACTION_CHECK)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: Exception) {
                isStarting = false
                Log.w(TAG, "Could not start background check service: ${e.message}")
            }
        }
    }
}
