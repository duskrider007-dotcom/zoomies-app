package com.example.zoomies.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.zoomies.data.TelemetryRepository

/**
 * AlarmManager receiver for the background "is the engine on?" check. Not exported: only the
 * app's own PendingIntent can trigger it.
 *
 * Only when the logging service itself is running (the service keeps the process un-frozen) or
 * the app UI is visible (a visible app is not frozen, so the in-process wake is reliable) use
 * the existing in-process connection loop (`wakeNow`) instead of starting a second
 * connection/service. Otherwise — including when a repository instance exists but the process may
 * be cached/frozen and unable to finish connecting after `onReceive` returns — start the logging
 * service with a CHECK action; the companion-device association permits that start.
 */
class BackgroundCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BackgroundCheckScheduler.ACTION_CHECK) return

        val existing = TelemetryRepository.peekInstance()
        if (existing != null && (ZoomiesLoggingService.isRunning || existing.isAppVisible)) {
            Log.d(TAG, "Process alive or app visible: waking the in-process connection loop")
            runCatching { existing.onBackgroundCheckWake() }
                .onFailure { Log.w(TAG, "In-process wake failed", it) }
            BackgroundCheckScheduler.update(
                context,
                existing.isBackgroundChecksEnabled(),
                existing.lastEngineActivityMs
            )
            return
        }

        Log.d(TAG, "Service not running: starting the logging service for a check")
        ZoomiesLoggingService.startCheck(context)
    }

    companion object {
        private const val TAG = "BackgroundCheckRx"
    }
}
