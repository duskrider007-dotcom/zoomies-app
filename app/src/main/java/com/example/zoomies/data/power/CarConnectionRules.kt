package com.example.zoomies.data.power

/**
 * Rules for "the phone just connected to the car", which is the signal Android Auto gives a
 * normal app. Android has no public "Android Auto is projected" API for apps that are not
 * Car App Library apps, but every head unit — wired or wireless — connects the phone's
 * Bluetooth hands-free when projection starts, so the Bluetooth connection is what we listen to.
 *
 * Kept free of Android types so the matching and the provisional-trip decision can be unit
 * tested; the receiver only feeds in the raw `BluetoothDevice` fields.
 */
object CarConnectionRules {

    /** `BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO`; a head unit that declares itself car audio. */
    const val DEVICE_CLASS_CAR_AUDIO = 0x0420

    /** `BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE`; many aftermarket/AA head units report this. */
    const val DEVICE_CLASS_HANDSFREE = 0x0408

    /**
     * Name fragments head units and Android Auto receivers commonly advertise. Only used when
     * the phone has no saved car Bluetooth yet, so a plain hands-free headset cannot match.
     */
    private val CAR_NAME_HINTS = listOf(
        "android auto",
        "car multimedia",
        "car audio",
        "head unit",
        "mazda",
        "aawireless",
        "carlinkit",
        "carsifi",
        "autokit",
        "motorola ma1"
    )

    /**
     * True when a Bluetooth connection looks like the car (and therefore Android Auto).
     *
     * @param savedCarAddress the device the owner picked in Settings — always a match, and the
     *   only reliable signal for generic names, because head units often report the same class as
     *   a plain hands-free kit.
     */
    fun isCarHeadUnit(
        address: String?,
        name: String?,
        deviceClass: Int?,
        savedCarAddress: String?
    ): Boolean {
        if (address.isNullOrBlank()) return false
        if (!savedCarAddress.isNullOrBlank() && address.equals(savedCarAddress, ignoreCase = true)) return true
        if (deviceClass == DEVICE_CLASS_CAR_AUDIO) return true
        val normalized = name?.trim()?.lowercase() ?: return false
        return CAR_NAME_HINTS.any { normalized.contains(it) }
    }

    /**
     * True when an unknown Bluetooth device could plausibly be a car head unit whose projection
     * state is worth checking after a short delay (e.g. an aftermarket Sony/Kenwood unit that
     * advertises `0x0408` hands-free and launches Android Auto projection 1–2 s later).
     */
    fun shouldProbeAndroidAutoForDevice(deviceClass: Int?, isSavedAdapter: Boolean): Boolean {
        if (isSavedAdapter) return false
        return deviceClass == null || deviceClass == DEVICE_CLASS_CAR_AUDIO || deviceClass == DEVICE_CLASS_HANDSFREE
    }

    /**
     * How long a car-connection wake waits for the OBD adapter to connect before going back to sleep.
     */
    const val ADAPTER_SEARCH_WINDOW_MS = 3 * 60_000L

    /**
     * Whether a car connection should start recording once its OBD adapter connects.
     *
     * @param enabled the owner's "record when Android Auto connects" switch
     * @param autoTripRecording the vehicle-wide automatic recording switch
     * @param hasAdapter a saved OBD adapter exists — without one the app cannot find an adapter
     */
    fun shouldStartTripOnConnection(
        enabled: Boolean,
        autoTripRecording: Boolean,
        hasAdapter: Boolean
    ): Boolean = enabled && autoTripRecording && hasAdapter

    /**
     * Whether finding the OBD adapter (transitioning to `CONNECTED`) should immediately start
     * recording a trip from a pending Android Auto / car wake.
     */
    fun shouldStartTripWhenAdapterFound(
        wakeStartedAtMs: Long,
        nowMs: Long,
        enabled: Boolean,
        autoTripRecording: Boolean,
        hasAdapter: Boolean
    ): Boolean =
        wakeStartedAtMs > 0L &&
            nowMs >= wakeStartedAtMs &&
            nowMs - wakeStartedAtMs <= ADAPTER_SEARCH_WINDOW_MS &&
            shouldStartTripOnConnection(enabled, autoTripRecording, hasAdapter)

    /**
     * A trip started from the car connection is provisional: it is only a real drive once the
     * car sends engine data. Sitting in the driveway with the head unit on (or just charging
     * with Android Auto up) must not leave a 0 km trip in the log, so it is discarded when
     * nothing arrived within this window.
     */
    const val PROVISIONAL_TRIP_GRACE_MS = 3 * 60_000L

    /**
     * @param engineActiveAtMs last moment the car sent engine activity (`0` when never), as
     *   recorded by `TripRecorder.lastActiveTimeMs`.
     */
    fun shouldDiscardProvisionalTrip(startedAtMs: Long, nowMs: Long, engineActiveAtMs: Long): Boolean =
        engineActiveAtMs <= startedAtMs && nowMs - startedAtMs >= PROVISIONAL_TRIP_GRACE_MS
}
