package com.example.zoomies.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.example.zoomies.data.SettingsStore
import com.example.zoomies.data.power.PowerPolicy

/**
 * Inexact AlarmManager "is the engine on?" checks while Zoomies is closed.
 *
 * Only scheduled when an adapter is saved, Android has paired it (Companion Device Manager), and
 * automatic trip recording is on. Cadence comes from [PowerPolicy.backgroundCheckIntervalMs]:
 * every 5 min for the first 2 h since engine activity, then 15 min up to 24 h, then 30 min.
 *
 * These are deliberately `setAndAllowWhileIdle` alarms; no exact-alarm permission is needed.
 * Each check starts the foreground service through the companion-device exemption, connects,
 * waits briefly for one fresh RPM value, and either stays up for the trip or disconnects and
 * stops again within about 30 s.
 */
object BackgroundCheckScheduler {

    const val ACTION_CHECK = "com.example.zoomies.action.BACKGROUND_CHECK"
    private const val REQUEST_CODE = 7301
    private const val TAG = "BackgroundChecks"

    /**
     * @param lastEngineActivityMs wall-clock time of the last engine activity; 0 when unknown.
     */
    fun update(context: Context, enabled: Boolean, lastEngineActivityMs: Long) {
        if (!enabled) {
            cancel(context)
            return
        }
        SettingsStore(context).setBackgroundCheckLastEngineActivityMs(lastEngineActivityMs)
        schedule(context, lastEngineActivityMs)
    }

    /** Boot / package-replaced path: re-reads everything from settings. */
    fun scheduleFromSettings(context: Context) {
        val settings = SettingsStore(context)
        if (!isEnabled(settings)) {
            cancel(context)
            return
        }
        schedule(context, settings.backgroundCheckLastEngineActivityMs())
    }

    fun isEnabled(settings: SettingsStore): Boolean {
        val adapter = settings.loadAdapter() ?: return false
        val association = settings.loadCompanionAssociation() ?: return false
        return PowerPolicy.shouldScheduleBackgroundChecks(
            adapterSaved = true,
            companionAssociated = association.macAddress.equals(adapter.address, ignoreCase = true),
            autoTripRecording = settings.loadProfile().autoTripRecording
        )
    }

    fun cancel(context: Context) {
        try {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            alarmManager.cancel(pendingIntent(context))
        } catch (e: Exception) {
            Log.w(TAG, "Could not cancel background checks", e)
        }
    }

    private fun schedule(context: Context, lastEngineActivityMs: Long) {
        val nowWall = System.currentTimeMillis()
        val since = if (lastEngineActivityMs in 1 until nowWall) nowWall - lastEngineActivityMs else 0L
        val interval = PowerPolicy.backgroundCheckIntervalMs(since)
        try {
            val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + interval,
                pendingIntent(context)
            )
            Log.d(TAG, "Next background check in ${interval / 60_000} min")
        } catch (e: Exception) {
            Log.w(TAG, "Could not schedule background check", e)
        }
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, BackgroundCheckReceiver::class.java).setAction(ACTION_CHECK)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
