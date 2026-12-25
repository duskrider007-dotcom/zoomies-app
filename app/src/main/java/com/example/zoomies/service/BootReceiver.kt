package com.example.zoomies.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Re-arms the background check after a reboot or an app update. Android clears alarms on reboot,
 * so without this the "record while closed" feature would silently stop until the app is opened.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Log.d(TAG, "Re-arming background checks after ${intent.action}")
                runCatching { BackgroundCheckScheduler.scheduleFromSettings(context) }
                    .onFailure { Log.w(TAG, "Could not re-arm background checks", it) }
            }
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
