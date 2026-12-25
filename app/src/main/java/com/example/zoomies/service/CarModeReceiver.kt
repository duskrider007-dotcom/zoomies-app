package com.example.zoomies.service

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.power.AndroidAutoMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Wakes Zoomies when Android enters Car Mode or Android Auto notifies of a connection update.
 * Kept separate from [CarBluetoothReceiver] so it does not carry `android:permission="BLUETOOTH_CONNECT"`,
 * which would otherwise reject non-Bluetooth system broadcasts.
 */
class CarModeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val shouldCheck = action == UiModeManager.ACTION_ENTER_CAR_MODE ||
            action == AndroidAutoMonitor.ACTION_CAR_CONNECTION_UPDATED
        if (!shouldCheck) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val active = action == UiModeManager.ACTION_ENTER_CAR_MODE ||
                    AndroidAutoMonitor.isConnected(appContext)
                if (!active) return@launch

                Log.d(TAG, "Android Auto / Car Mode active ($action): waking Zoomies")
                val repository = TelemetryRepository.getInstance(appContext)
                repository.onCarConnectionEstablished()
                if (repository.backgroundLoggingEnabled.value) {
                    ZoomiesLoggingService.start(appContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "CarModeReceiver"
    }
}
