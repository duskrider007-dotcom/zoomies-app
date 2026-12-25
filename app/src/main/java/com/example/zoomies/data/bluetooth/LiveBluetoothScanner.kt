package com.example.zoomies.data.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class DiscoveredBluetoothDevice(
    val name: String,
    val address: String,
    val rssi: Int = -999,
    val isBle: Boolean = false,
    val isBonded: Boolean = false,
    val kind: DeviceKind = DeviceKind.OTHER
) {
    val isLikelyObd: Boolean get() = kind == DeviceKind.LIKELY_OBD

    val signalBars: Int
        get() = when {
            rssi >= -60 -> 4
            rssi >= -75 -> 3
            rssi >= -85 -> 2
            rssi > -999 -> 1
            else -> 0
        }
}

@SuppressLint("MissingPermission")
class LiveBluetoothScanner(
    private val context: Context,
    private val bluetoothAdapter: BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter(),
    private val scope: CoroutineScope
) {
    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredBluetoothDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<DiscoveredBluetoothDevice>> = _discoveredDevices.asStateFlow()

    private val _pairedDevices = MutableStateFlow<List<DiscoveredBluetoothDevice>>(emptyList())
    val pairedDevices: StateFlow<List<DiscoveredBluetoothDevice>> = _pairedDevices.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready to scan")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    /** Address currently being paired in-app, or null. */
    private val _bondingAddress = MutableStateFlow<String?>(null)
    val bondingAddress: StateFlow<String?> = _bondingAddress.asStateFlow()

    /** Result of the last in-app pairing attempt: address to success. */
    private val _lastBondResult = MutableStateFlow<Pair<String, Boolean>?>(null)
    val lastBondResult: StateFlow<Pair<String, Boolean>?> = _lastBondResult.asStateFlow()

    val isBluetoothEnabled: Boolean get() = try { bluetoothAdapter?.isEnabled == true } catch (_: Exception) { false }
    val hasBluetoothHardware: Boolean get() = bluetoothAdapter != null

    private var autoStopJob: Job? = null
    private var isReceiverRegistered = false

    private val classicReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    val rssi: Short = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                    if (device != null) {
                        addOrUpdateDevice(device, rssi.toInt(), isBle = false)
                    }
                }
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> {
                    _isScanning.value = true
                    _statusMessage.value = "Scanning for OBD-II Bluetooth devices..."
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    _statusMessage.value = "Scan complete. Select adapter to connect."
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    val addr = device?.address ?: return
                    if (!addr.equals(_bondingAddress.value, ignoreCase = true)) return
                    when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)) {
                        BluetoothDevice.BOND_BONDED -> {
                            _bondingAddress.value = null
                            _lastBondResult.value = addr to true
                            refreshPairedDevices()
                        }
                        BluetoothDevice.BOND_NONE -> {
                            _bondingAddress.value = null
                            _lastBondResult.value = addr to false
                        }
                    }
                }
            }
        }
    }

    private val bleScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            result?.let {
                val device = it.device
                val rssi = it.rssi
                addOrUpdateDevice(device, rssi, isBle = true)
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            results?.forEach {
                addOrUpdateDevice(it.device, it.rssi, isBle = true)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            _statusMessage.value = "BLE Scan failed code: $errorCode"
        }
    }

    init {
        refreshPairedDevices()
    }

    fun refreshPairedDevices() {
        try {
            val bonded = bluetoothAdapter?.bondedDevices?.map { device ->
                DiscoveredBluetoothDevice(
                    name = device.name ?: "Unnamed device",
                    address = device.address,
                    rssi = -999,
                    isBle = false,
                    isBonded = true,
                    kind = PairingFlow.classify(device.name, majorClassOf(device))
                )
            } ?: emptyList()
            _pairedDevices.value = bonded
        } catch (_: Exception) {
            _pairedDevices.value = emptyList()
        }
    }

    fun startScan() {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) {
            _statusMessage.value = "Bluetooth is disabled on device"
            return
        }

        refreshPairedDevices()
        _discoveredDevices.value = emptyList()
        _isScanning.value = true
        _statusMessage.value = "Scanning for OBD2 Bluetooth & BLE..."

        // Register Classic Discovery Receiver
        ensureReceiver()

        try {
            if (bluetoothAdapter.isDiscovering) {
                bluetoothAdapter.cancelDiscovery()
            }
            bluetoothAdapter.startDiscovery()
        } catch (e: Exception) {
            _statusMessage.value = "Classic discovery error: ${e.localizedMessage}"
        }

        // Start BLE Scan
        try {
            bluetoothAdapter.bluetoothLeScanner?.startScan(bleScanCallback)
        } catch (e: Exception) {
            // BLE scan may fail if permissions not granted yet
        }

        // Auto-stop scan after 15 seconds to save battery and ELM bandwidth
        autoStopJob?.cancel()
        autoStopJob = scope.launch(Dispatchers.Default) {
            delay(15000L)
            stopScan()
        }
    }

    fun stopScan() {
        autoStopJob?.cancel()
        autoStopJob = null

        try {
            if (bluetoothAdapter?.isDiscovering == true) {
                bluetoothAdapter.cancelDiscovery()
            }
        } catch (_: Exception) {}

        try {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(bleScanCallback)
        } catch (_: Exception) {}

        _isScanning.value = false
        _statusMessage.value = "Scan stopped"
    }

    private fun majorClassOf(device: BluetoothDevice): Int? =
        try { device.bluetoothClass?.majorDeviceClass } catch (_: Exception) { null }

    /**
     * Pairs with a Classic adapter from inside the app. Android shows its own PIN prompt;
     * ELM327 adapters almost always use 1234 or 0000. Returns false if pairing could not start.
     */
    fun pair(address: String): Boolean {
        return try {
            val device = bluetoothAdapter?.getRemoteDevice(address) ?: return false
            if (device.bondState == BluetoothDevice.BOND_BONDED) {
                _lastBondResult.value = address to true
                return true
            }
            ensureReceiver()
            bluetoothAdapter.cancelDiscovery()
            _lastBondResult.value = null
            val started = device.createBond()
            _bondingAddress.value = if (started) address else null
            started
        } catch (e: Exception) {
            _bondingAddress.value = null
            false
        }
    }

    private fun ensureReceiver() {
        if (isReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            }
            context.registerReceiver(classicReceiver, filter)
            isReceiverRegistered = true
        } catch (_: Exception) {}
    }

    private fun addOrUpdateDevice(device: BluetoothDevice, rssi: Int, isBle: Boolean) {
        val addr = device.address ?: return
        val rawName = device.name
        val displayName = if (!rawName.isNullOrBlank()) rawName else "Bluetooth Device"
        val isBonded = device.bondState == BluetoothDevice.BOND_BONDED

        val currentList = _discoveredDevices.value.toMutableList()
        val existingIndex = currentList.indexOfFirst { it.address.equals(addr, ignoreCase = true) }

        val updatedItem = DiscoveredBluetoothDevice(
            name = displayName,
            address = addr,
            rssi = if (rssi > -999) rssi else (currentList.getOrNull(existingIndex)?.rssi ?: -80),
            isBle = isBle,
            isBonded = isBonded,
            kind = PairingFlow.classify(rawName, majorClassOf(device))
        )

        if (existingIndex >= 0) {
            currentList[existingIndex] = updatedItem
        } else {
            currentList.add(updatedItem)
        }

        // Sort: adapters with "OBD", "VEEPEAK", "ELM", "LINK" first, then by RSSI
        currentList.sortWith(compareByDescending<DiscoveredBluetoothDevice> {
            val n = it.name.uppercase()
            n.contains("OBD") || n.contains("VEEPEAK") || n.contains("ELM") || n.contains("LINK")
        }.thenByDescending { it.rssi })

        _discoveredDevices.value = currentList
    }

    fun cleanup() {
        stopScan()
        if (isReceiverRegistered) {
            try {
                context.unregisterReceiver(classicReceiver)
            } catch (_: Exception) {}
            isReceiverRegistered = false
        }
    }
}

