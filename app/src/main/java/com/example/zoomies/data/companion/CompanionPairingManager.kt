package com.example.zoomies.data.companion

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.zoomies.data.CompanionAssociationRecord
import com.example.zoomies.data.SavedAdapter

/**
 * Thin wrapper around the Android Companion Device Manager for a Classic Bluetooth SPP adapter.
 *
 * The association is what gives Zoomies the background foreground-service-start exemption on
 * Android 14+. It does not provide background location: that still needs ACCESS_BACKGROUND_LOCATION.
 *
 * The API split is real:
 * - API 33+: associate(request, executor, Callback) → onAssociationPending (launch the
 *   IntentSender) / onAssociationCreated(AssociationInfo) / onFailure.
 * - API ≤ 32: associate(request, Callback, Handler) → onDeviceFound (launch the IntentSender);
 *   the chosen device comes back in the activity result as EXTRA_DEVICE.
 *
 * Presence observation is deliberately not used: it only fires for BLE range or an existing
 * Bluetooth connection, neither of which applies to this Classic adapter.
 */
class CompanionPairingManager(private val context: Context) {

    private val cdm: CompanionDeviceManager? =
        context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager

    fun isSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            cdm != null &&
            context.packageManager.hasSystemFeature(FEATURE_COMPANION_DEVICE_SETUP)

    /** True when the required Bluetooth/location prerequisites look usable. */
    fun hasPrerequisites(): Boolean {
        val bluetoothConnect = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val location = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return bluetoothConnect && location
    }

    /**
     * Starts the system pairing flow for [adapter]. Exactly one of the callbacks runs:
     * [onIntentSender] (then the activity result completes it), [onAssociated] or [onFailure].
     */
    fun startAssociation(
        adapter: SavedAdapter,
        onIntentSender: (IntentSender) -> Unit,
        onAssociated: (CompanionAssociationRecord) -> Unit,
        onFailure: (String) -> Unit
    ) {
        if (!isSupported()) {
            onFailure("This phone does not support Android companion-device pairing.")
            return
        }
        if (!hasPrerequisites()) {
            onFailure("Allow Bluetooth and turn on Location, then make sure the adapter is plugged in.")
            return
        }
        val manager = cdm ?: run {
            onFailure("Companion-device pairing is unavailable.")
            return
        }
        val request: AssociationRequest = try {
            AssociationRequest.Builder()
                .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(adapter.address).build())
                .setSingleDevice(true)
                .build()
        } catch (e: Exception) {
            onFailure(e.message ?: "Could not build the pairing request.")
            return
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                manager.associate(
                    request,
                    context.mainExecutor,
                    object : CompanionDeviceManager.Callback() {
                        override fun onAssociationPending(intentSender: IntentSender) {
                            onIntentSender(intentSender)
                        }

                        override fun onAssociationCreated(associationInfo: AssociationInfo) {
                            onAssociated(
                                CompanionAssociationRecord(
                                    macAddress = adapter.address,
                                    id = associationInfo.id
                                )
                            )
                        }

                        override fun onFailure(error: CharSequence?) {
                            onFailure(error?.toString() ?: "Pairing was not completed.")
                        }
                    }
                )
            } else {
                @Suppress("DEPRECATION")
                manager.associate(
                    request,
                    object : CompanionDeviceManager.Callback() {
                        override fun onDeviceFound(intentSender: IntentSender) {
                            onIntentSender(intentSender)
                        }

                        override fun onFailure(error: CharSequence?) {
                            onFailure(error?.toString() ?: "Pairing was not completed.")
                        }
                    },
                    Handler(Looper.getMainLooper())
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Companion association failed to start", e)
            onFailure("Turn on Location and make sure the adapter is plugged in, then try again.")
        }
    }

    /**
     * API ≤ 32: reads the device chosen in the system dialog. API 33+ gets the AssociationInfo in
     * the callback instead, so this returns null there.
     */
    fun associationFromActivityResult(adapter: SavedAdapter, data: Intent?): CompanionAssociationRecord? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return null
        @Suppress("DEPRECATION")
        val device = data?.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE) as? BluetoothDevice
        val mac = device?.address ?: return null
        if (!mac.equals(adapter.address, ignoreCase = true)) return null
        return CompanionAssociationRecord(macAddress = mac, id = null)
    }

    /**
     * Verifies that the stored association still exists in the system. API 33+ is checked by id;
     * older releases by MAC in the deprecated association list. Returns false when it cannot be
     * determined so the UI can offer pairing again rather than claiming a stale pairing.
     */
    fun isAssociated(record: CompanionAssociationRecord): Boolean {
        val manager = cdm ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && record.id != null) {
                manager.myAssociations.any { it.id == record.id }
            } else {
                @Suppress("DEPRECATION")
                manager.associations.any { it.equals(record.macAddress, ignoreCase = true) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not list companion associations", e)
            false
        }
    }

    fun disassociate(record: CompanionAssociationRecord) {
        val manager = cdm ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && record.id != null) {
                manager.disassociate(record.id)
            } else {
                @Suppress("DEPRECATION")
                manager.disassociate(record.macAddress)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not remove companion association", e)
        }
    }

    companion object {
        private const val TAG = "CompanionPairing"
        const val FEATURE_COMPANION_DEVICE_SETUP = "android.software.companion_device_setup"
    }
}
