package com.example.zoomies.data.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * BLE (GATT) transport for ELM327 clones such as Vgate iCar Pro BLE or Veepeak BLE+.
 *
 * [connect] blocks until the link is fully usable: GATT connected, services discovered,
 * write/notify characteristics chosen, notifications enabled (CCCD written) and MTU
 * negotiated. Commands wait for the write callback and then for the '>' prompt.
 *
 * Callers must serialize [sendAndReceive]; [ObdConnectionManager] does this with a mutex.
 */
class BleTransport(
    private val context: Context,
    private val deviceAddress: String,
    private val bluetoothAdapter: BluetoothAdapter?
) : Elm327Transport {

    override val transportName: String = "Bluetooth Low Energy (BLE)"

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var ready = false
    override val isConnected: Boolean get() = ready

    @Volatile private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var notifyChar: BluetoothGattCharacteristic? = null

    // Step latches for the blocking connect sequence.
    @Volatile private var connectLatch = CountDownLatch(1)
    @Volatile private var servicesLatch = CountDownLatch(1)
    @Volatile private var descriptorLatch = CountDownLatch(1)
    @Volatile private var mtuLatch = CountDownLatch(1)
    @Volatile private var writeLatch: CountDownLatch? = null
    @Volatile private var responseLatch: CountDownLatch? = null
    @Volatile private var servicesOk = false
    @Volatile private var linkLost = false

    private val responseBuffer = StringBuilder()

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connectLatch.countDown()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                // Do not tear down from inside the callback; just mark the link dead and
                // release anyone waiting. The connection manager decides what happens next.
                Log.d(TAG, "GATT disconnected (status=$status)")
                ready = false
                linkLost = true
                connectLatch.countDown()
                servicesLatch.countDown()
                descriptorLatch.countDown()
                mtuLatch.countDown()
                writeLatch?.countDown()
                responseLatch?.countDown()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            servicesOk = status == BluetoothGatt.GATT_SUCCESS
            servicesLatch.countDown()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            descriptorLatch.countDown()
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            mtuLatch.countDown()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            writeLatch?.countDown()
        }

        // API 33+
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            onNotify(value)
        }

        // API < 33
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                onNotify(characteristic.value ?: ByteArray(0))
            }
        }
    }

    private fun onNotify(value: ByteArray) {
        val text = String(value, Charsets.US_ASCII)
        synchronized(responseBuffer) {
            responseBuffer.append(text)
            if (text.contains('>')) responseLatch?.countDown()
        }
    }

    @SuppressLint("MissingPermission")
    override fun connect(): Boolean {
        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled) return false
        disconnect()
        connectLatch = CountDownLatch(1)
        servicesLatch = CountDownLatch(1)
        descriptorLatch = CountDownLatch(1)
        mtuLatch = CountDownLatch(1)
        servicesOk = false
        linkLost = false

        return try {
            try { bluetoothAdapter.cancelDiscovery() } catch (_: Exception) {}
            val device: BluetoothDevice = bluetoothAdapter.getRemoteDevice(deviceAddress)
            val g = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
                ?: return false
            gatt = g

            if (!connectLatch.await(10, TimeUnit.SECONDS) || linkLost) return fail("GATT connect timeout")
            if (!g.discoverServices()) return fail("discoverServices() refused")
            if (!servicesLatch.await(8, TimeUnit.SECONDS) || !servicesOk) return fail("service discovery failed")

            if (!selectCharacteristics(g)) return fail("no ELM327 serial characteristics found")

            // Enable notifications locally and on the peripheral (CCCD).
            val nChar = notifyChar!!
            g.setCharacteristicNotification(nChar, true)
            val cccd = nChar.getDescriptor(CCCD_UUID)
            if (cccd != null) {
                val value = if ((nChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0)
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, value)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = value
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
                descriptorLatch.await(3, TimeUnit.SECONDS)
            }

            // Larger MTU lets multi-frame replies arrive in fewer notifications. Optional.
            if (g.requestMtu(185)) mtuLatch.await(3, TimeUnit.SECONDS)

            ready = gatt != null && !linkLost
            if (!ready) fail("link lost during setup") else true
        } catch (e: Exception) {
            Log.w(TAG, "BLE connect failed", e)
            disconnect()
            false
        }
    }

    private fun fail(reason: String): Boolean {
        Log.w(TAG, "BLE connect failed: $reason")
        disconnect()
        return false
    }

    /**
     * Picks the write + notify characteristics, preferring the well-known ELM327 BLE
     * serial services, then any service offering both on the same characteristic.
     */
    private fun selectCharacteristics(g: BluetoothGatt): Boolean {
        fun BluetoothGattCharacteristic.canWrite() =
            (properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0
        fun BluetoothGattCharacteristic.canNotify() =
            (properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0

        val preferred = KNOWN_SERVICE_UUIDS.mapNotNull { g.getService(it) }
        val others = g.services.filter { s -> s.uuid !in KNOWN_SERVICE_UUIDS && s.uuid !in GENERIC_SERVICE_UUIDS }
        for (service in preferred + others) {
            val w = service.characteristics.firstOrNull { it.canWrite() }
            val n = service.characteristics.firstOrNull { it.canNotify() }
            if (w != null && n != null) {
                writeChar = w
                notifyChar = n
                Log.d(TAG, "Using service ${service.uuid} write=${w.uuid} notify=${n.uuid}")
                return true
            }
        }
        return false
    }

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        ready = false
        val g = gatt
        gatt = null
        writeChar = null
        notifyChar = null
        try {
            g?.disconnect()
            g?.close()
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    override fun sendAndReceive(command: String, timeoutMs: Long): String {
        val targetChar = writeChar ?: return Elm327Protocol.LINK_DOWN
        val localGatt = gatt ?: return Elm327Protocol.LINK_DOWN
        if (!ready) return Elm327Protocol.LINK_DOWN

        synchronized(responseBuffer) { responseBuffer.clear() }
        val respLatch = CountDownLatch(1)
        responseLatch = respLatch
        val wLatch = CountDownLatch(1)
        writeLatch = wLatch

        val payload = (if (command.endsWith("\r")) command else "$command\r").toByteArray(Charsets.US_ASCII)
        val writeType = if ((targetChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE

        val accepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            localGatt.writeCharacteristic(targetChar, payload, writeType) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            targetChar.writeType = writeType
            @Suppress("DEPRECATION")
            targetChar.value = payload
            @Suppress("DEPRECATION")
            localGatt.writeCharacteristic(targetChar)
        }
        if (!accepted) return ""

        try {
            if (writeType == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) wLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
            // Idle-style wait: extend while notifications keep arriving.
            var lastLen = -1
            val hardDeadline = System.currentTimeMillis() + timeoutMs * 4
            while (System.currentTimeMillis() < hardDeadline) {
                if (respLatch.await(timeoutMs, TimeUnit.MILLISECONDS)) break
                val len = synchronized(responseBuffer) { responseBuffer.length }
                if (len == lastLen) break
                lastLen = len
            }
        } catch (_: InterruptedException) {}

        if (!ready) return Elm327Protocol.LINK_DOWN
        val reply = synchronized(responseBuffer) { responseBuffer.toString() }
        return if (reply.contains('>')) reply else ""
    }

    companion object {
        private const val TAG = "BleTransport"
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val KNOWN_SERVICE_UUIDS = listOf(
            UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb"),
            UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb"),
            UUID.fromString("000018f0-0000-1000-8000-00805f9b34fb"),
            UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2")
        )
        private val GENERIC_SERVICE_UUIDS = listOf(
            UUID.fromString("00001800-0000-1000-8000-00805f9b34fb"), // Generic Access
            UUID.fromString("00001801-0000-1000-8000-00805f9b34fb"), // Generic Attribute
            UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")  // Device Information
        )
    }
}
