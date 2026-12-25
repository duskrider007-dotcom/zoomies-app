package com.example.zoomies.data.bluetooth

import com.example.zoomies.data.obd.ConnectionFailure
import com.example.zoomies.data.obd.ConnectionState

enum class DeviceKind { LIKELY_OBD, AUDIO, PHONE_OR_COMPUTER, OTHER }

/** Pure helpers behind the pairing screen, kept free of Android types so they can be unit tested. */
object PairingFlow {

    private val OBD_NAME_HINTS = listOf(
        "OBD", "ELM", "VEEPEAK", "VLINK", "V-LINK", "VGATE", "ICAR", "KONNWEI", "LELINK",
        "OBDLINK", "CARISTA", "BAFX", "SCANTOOL", "KIWI", "CAN-BUS", "CANBUS"
    )

    // android.bluetooth.BluetoothClass.Device.Major values
    private const val MAJOR_COMPUTER = 0x0100
    private const val MAJOR_PHONE = 0x0200
    private const val MAJOR_AUDIO_VIDEO = 0x0400
    private const val MAJOR_WEARABLE = 0x0700

    fun classify(name: String?, majorDeviceClass: Int?): DeviceKind {
        val n = name?.uppercase().orEmpty()
        if (OBD_NAME_HINTS.any { n.contains(it) }) return DeviceKind.LIKELY_OBD
        return when (majorDeviceClass) {
            MAJOR_AUDIO_VIDEO, MAJOR_WEARABLE -> DeviceKind.AUDIO
            MAJOR_PHONE, MAJOR_COMPUTER -> DeviceKind.PHONE_OR_COMPUTER
            else -> DeviceKind.OTHER
        }
    }

    /**
     * One list from paired and discovered devices: each address once, likely adapters first,
     * then paired ones, then by signal. Headphones, stereos, phones and computers are
     * hidden unless [showAll] is set.
     */
    fun mergeDevices(
        paired: List<DiscoveredBluetoothDevice>,
        discovered: List<DiscoveredBluetoothDevice>,
        showAll: Boolean
    ): List<DiscoveredBluetoothDevice> {
        val byAddress = LinkedHashMap<String, DiscoveredBluetoothDevice>()
        paired.forEach { byAddress[it.address.uppercase()] = it.copy(isBonded = true) }
        discovered.forEach { d ->
            val key = d.address.uppercase()
            val existing = byAddress[key]
            byAddress[key] = if (existing == null) d else existing.copy(
                rssi = d.rssi,
                isBle = existing.isBle && d.isBle,
                kind = if (existing.kind == DeviceKind.OTHER) d.kind else existing.kind
            )
        }
        return byAddress.values
            .filter { showAll || it.kind == DeviceKind.LIKELY_OBD || it.kind == DeviceKind.OTHER }
            .sortedWith(
                compareByDescending<DiscoveredBluetoothDevice> { it.kind == DeviceKind.LIKELY_OBD }
                    .thenByDescending { it.isBonded }
                    .thenByDescending { it.rssi }
            )
    }

    /** Count of devices hidden by the default filter (shown as "Show all (N)"). */
    fun hiddenCount(paired: List<DiscoveredBluetoothDevice>, discovered: List<DiscoveredBluetoothDevice>): Int =
        mergeDevices(paired, discovered, showAll = true).size - mergeDevices(paired, discovered, showAll = false).size

    enum class Step(val label: String) {
        CONNECTING("Connecting to adapter"),
        ADAPTER_FOUND("Adapter found"),
        TALKING_TO_CAR("Talking to car"),
        LIVE("Live data")
    }

    data class Progress(
        /** The step in progress, or the one that failed. */
        val step: Step,
        /** True once live data flows; the dialog can close. */
        val done: Boolean,
        /** Set when the current step is stuck or failed. */
        val failure: ConnectionFailure?
    )

    fun progress(state: ConnectionState, failure: ConnectionFailure?): Progress = when (state) {
        ConnectionState.CONNECTING -> Progress(Step.CONNECTING, false, null)
        ConnectionState.INITIALIZING_ELM327 -> Progress(Step.ADAPTER_FOUND, false, null)
        ConnectionState.CONNECTED_NO_DATA -> Progress(Step.TALKING_TO_CAR, false, ConnectionFailure.CAR_OFF)
        ConnectionState.CONNECTED -> Progress(Step.LIVE, true, null)
        ConnectionState.DISCONNECTED, ConnectionState.ERROR -> {
            val step = when (failure) {
                ConnectionFailure.NOT_AN_OBD_ADAPTER -> Step.ADAPTER_FOUND
                ConnectionFailure.CAR_OFF -> Step.TALKING_TO_CAR
                else -> Step.CONNECTING
            }
            Progress(step, false, failure)
        }
    }
}
