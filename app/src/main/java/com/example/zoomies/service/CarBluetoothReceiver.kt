package com.example.zoomies.service

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.zoomies.data.SettingsStore
import com.example.zoomies.data.TelemetryRepository
import com.example.zoomies.data.power.AndroidAutoMonitor
import com.example.zoomies.data.power.CarConnectionRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "The phone just got into the car" — the drive-wake trigger.
 *
 * Listens for Bluetooth links that Android Auto (wired or wireless) brings up:
 * - `BluetoothDevice.ACTION_ACL_CONNECTED`
 * - `BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED` (`STATE_CONNECTED`)
 * - `BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED` (`STATE_CONNECTED`)
 *
 * The receiver only wakes the app and tells [TelemetryRepository.onCarConnectionEstablished] to
 * look for its OBD adapter; recording itself does not start until the adapter is found (and
 * discarded if the engine never runs). Plain headsets/earphones are ignored.
 */
class CarBluetoothReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val appContext = context.applicationContext

        val isConnectedBroadcast = when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ->
                intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == BluetoothProfile.STATE_CONNECTED
            else -> false
        }
        if (!isConnectedBroadcast) return

        val device = extractDevice(intent)
        val address = device?.address ?: return
        val settings = SettingsStore(appContext)
        val savedCar = settings.loadCarBluetooth()
        val savedAdapter = settings.loadAdapter()
        val name = runCatching { device.name }.getOrNull()
        val deviceClass = runCatching { device.bluetoothClass?.deviceClass }.getOrNull()

        val isSavedAdapter = savedAdapter?.address?.equals(address, ignoreCase = true) == true
        val immediateCarMatch = isSavedAdapter ||
            CarConnectionRules.isCarHeadUnit(
                address = address,
                name = name,
                deviceClass = deviceClass,
                savedCarAddress = savedCar?.address
            ) ||
            AndroidAutoMonitor.isConnected(appContext)

        if (immediateCarMatch) {
            wakeForCar(appContext, action)
            return
        }

        // Aftermarket head units (e.g. Sony XAV-AX8100) often report hands-free class 0x0408 and
        // bring up Android Auto projection a second or two after HFP/ACL connects. Check again
        // briefly inside goAsync() before ignoring the device.
        if (!CarConnectionRules.shouldProbeAndroidAutoForDevice(deviceClass, isSavedAdapter)) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                delay(PROJECTION_SETTLE_DELAY_MS)
                if (AndroidAutoMonitor.isConnected(appContext)) {
                    wakeForCar(appContext, "$action+AA")
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun wakeForCar(appContext: Context, reason: String) {
        Log.d(TAG, "Car connection ($reason): waking app to look for adapter")
        val repository = TelemetryRepository.getInstance(appContext)
        repository.onCarConnectionEstablished()
        if (repository.backgroundLoggingEnabled.value) {
            ZoomiesLoggingService.start(appContext)
        }
    }

    private fun extractDevice(intent: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    companion object {
        private const val TAG = "CarBluetoothReceiver"
        private const val PROJECTION_SETTLE_DELAY_MS = 2_500L
    }
}
