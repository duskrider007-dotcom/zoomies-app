package com.example.zoomies.data

import android.content.Context
import android.content.SharedPreferences
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.TireSize
import com.example.zoomies.data.model.VehicleProfile

data class SavedAdapter(val address: String, val isBle: Boolean, val name: String?)

/**
 * The Android Companion Device association that lets a background alarm start the logging
 * service. [id] is only available on API 33+; the MAC is the fallback for older releases.
 */
data class CompanionAssociationRecord(val macAddress: String, val id: Int?)

internal const val PROFILE_VERSION = 2

/**
 * Brings a profile saved by an older app version up to date. Version 1 had wrong gear ratios,
 * which no screen can edit, and earlier lugging limits. A limit the user moved is kept; one still
 * at its old default takes the new default.
 */
internal fun upgradeSavedProfile(saved: VehicleProfile, savedVersion: Int): VehicleProfile {
    if (savedVersion >= PROFILE_VERSION) return saved
    val d = VehicleProfile()
    fun Float.orNew(oldDefault: Float, newDefault: Float) = if (this == oldDefault) newDefault else this
    return saved.copy(
        gearRatios = d.gearRatios,
        finalDriveRatio = d.finalDriveRatio,
        luggingRpm = saved.luggingRpm.orNew(1300f, d.luggingRpm),
        luggingFill = saved.luggingFill.orNew(0.90f, d.luggingFill),
        aboutToLugRpm = saved.aboutToLugRpm.orNew(1400f, d.aboutToLugRpm),
        aboutToLugFill = saved.aboutToLugFill.orNew(0.80f, d.aboutToLugFill)
    )
}

/**
 * Persists user settings across process restarts: the vehicle profile, the OBD adapter
 * the user picked, and which PIDs are enabled.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("zoomies_settings", Context.MODE_PRIVATE)

    fun loadProfile(): VehicleProfile {
        val d = VehicleProfile()
        if (!prefs.contains("profile_saved")) return d
        val saved = d.copy(
            name = prefs.getString("name", d.name) ?: d.name,
            fuelType = enumOr(prefs.getString("fuelType", null), d.fuelType),
            engineDisplacementLiters = prefs.getFloat("engineDisplacementLiters", d.engineDisplacementLiters),
            volumetricEfficiencyPercent = prefs.getFloat("volumetricEfficiencyPercent", d.volumetricEfficiencyPercent),
            speedCorrectionFactor = prefs.getFloat("speedCorrectionFactor", d.speedCorrectionFactor),
            fuelCalibrationFactor = prefs.getFloat("fuelCalibrationFactor", d.fuelCalibrationFactor),
            fuelTankCapacityLiters = prefs.getFloat("fuelTankCapacityLiters", d.fuelTankCapacityLiters),
            fuelCostPerLiter = prefs.getFloat("fuelCostPerLiter", d.fuelCostPerLiter),
            targetLPer100Km = prefs.getFloat("targetLPer100Km", d.targetLPer100Km),
            unitSystem = enumOr(prefs.getString("unitSystem", null), d.unitSystem),
            pollingIntervalMs = prefs.getLong("pollingIntervalMs", d.pollingIntervalMs),
            prioritizeFastPids = prefs.getBoolean("prioritizeFastPids", d.prioritizeFastPids),
            gearRatios = prefs.getString("gearRatios", null)
                ?.split(",")?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == d.gearRatios.size }
                ?: d.gearRatios,
            finalDriveRatio = prefs.getFloat("finalDriveRatio", d.finalDriveRatio),
            stockTire = prefs.getString("stockTire", null)?.let { TireSize.decode(it) } ?: d.stockTire,
            tireSets = prefs.getString("tireSets", null)
                ?.split(";")?.mapNotNull { TireSize.decode(it) }?.takeIf { it.isNotEmpty() }
                ?: d.tireSets,
            activeTireIndex = prefs.getInt("activeTireIndex", d.activeTireIndex),
            tireRolloutOverrideMm = prefs.getFloat("tireRolloutOverrideMm", -1f).takeIf { it > 0f },
            autoTripRecording = prefs.getBoolean("autoTripRecording", d.autoTripRecording),
            luggingAudioAlertsEnabled = prefs.getBoolean("luggingAudioAlertsEnabled", d.luggingAudioAlertsEnabled),
            coachShiftSoundsEnabled = prefs.getBoolean("coachShiftSoundsEnabled", d.coachShiftSoundsEnabled),
            luggingAudioVolume = prefs.getFloat("luggingAudioVolume", d.luggingAudioVolume),
            dfcoMinRpm = prefs.getFloat("dfcoMinRpm", d.dfcoMinRpm),
            luggingRpm = prefs.getFloat("luggingRpm", d.luggingRpm),
            luggingFill = prefs.getFloat("luggingFill", d.luggingFill),
            aboutToLugRpm = prefs.getFloat("aboutToLugRpm", d.aboutToLugRpm),
            aboutToLugFill = prefs.getFloat("aboutToLugFill", d.aboutToLugFill),
            luggingHoldMs = prefs.getLong("luggingHoldMs", d.luggingHoldMs),
            aboutToLugHoldMs = prefs.getLong("aboutToLugHoldMs", d.aboutToLugHoldMs),
            heavyLoadFill = prefs.getFloat("heavyLoadFill", d.heavyLoadFill),
            knockIgnoreDeg = prefs.getFloat("knockIgnoreDeg", d.knockIgnoreDeg),
            knockHardPullFill = prefs.getFloat("knockHardPullFill", d.knockHardPullFill),
            knockHardPullMaxDeg = prefs.getFloat("knockHardPullMaxDeg", d.knockHardPullMaxDeg),
            knockHardPullMaxMs = prefs.getLong("knockHardPullMaxMs", d.knockHardPullMaxMs),
            knockLightLoadHoldMs = prefs.getLong("knockLightLoadHoldMs", d.knockLightLoadHoldMs)
        )
        return upgradeSavedProfile(saved, prefs.getInt("profile_version", 1))
    }

    fun saveProfile(p: VehicleProfile) {
        prefs.edit()
            .putBoolean("profile_saved", true)
            .putInt("profile_version", PROFILE_VERSION)
            .putString("name", p.name)
            .putString("fuelType", p.fuelType.name)
            .putFloat("engineDisplacementLiters", p.engineDisplacementLiters)
            .putFloat("volumetricEfficiencyPercent", p.volumetricEfficiencyPercent)
            .putFloat("speedCorrectionFactor", p.speedCorrectionFactor)
            .putFloat("fuelCalibrationFactor", p.fuelCalibrationFactor)
            .putFloat("fuelTankCapacityLiters", p.fuelTankCapacityLiters)
            .putFloat("fuelCostPerLiter", p.fuelCostPerLiter)
            .putFloat("targetLPer100Km", p.targetLPer100Km)
            .putString("unitSystem", p.unitSystem.name)
            .putLong("pollingIntervalMs", p.pollingIntervalMs)
            .putBoolean("prioritizeFastPids", p.prioritizeFastPids)
            .putString("gearRatios", p.gearRatios.joinToString(","))
            .putFloat("finalDriveRatio", p.finalDriveRatio)
            .putString("stockTire", p.stockTire.encode())
            .putString("tireSets", p.tireSets.joinToString(";") { it.encode() })
            .putInt("activeTireIndex", p.activeTireIndex)
            .putFloat("tireRolloutOverrideMm", p.tireRolloutOverrideMm ?: -1f)
            .putBoolean("autoTripRecording", p.autoTripRecording)
            .putBoolean("luggingAudioAlertsEnabled", p.luggingAudioAlertsEnabled)
            .putBoolean("coachShiftSoundsEnabled", p.coachShiftSoundsEnabled)
            .putFloat("luggingAudioVolume", p.luggingAudioVolume)
            .putFloat("dfcoMinRpm", p.dfcoMinRpm)
            .putFloat("luggingRpm", p.luggingRpm)
            .putFloat("luggingFill", p.luggingFill)
            .putFloat("aboutToLugRpm", p.aboutToLugRpm)
            .putFloat("aboutToLugFill", p.aboutToLugFill)
            .putLong("luggingHoldMs", p.luggingHoldMs)
            .putLong("aboutToLugHoldMs", p.aboutToLugHoldMs)
            .putFloat("heavyLoadFill", p.heavyLoadFill)
            .putFloat("knockIgnoreDeg", p.knockIgnoreDeg)
            .putFloat("knockHardPullFill", p.knockHardPullFill)
            .putFloat("knockHardPullMaxDeg", p.knockHardPullMaxDeg)
            .putLong("knockHardPullMaxMs", p.knockHardPullMaxMs)
            .putLong("knockLightLoadHoldMs", p.knockLightLoadHoldMs)
            .apply()
    }

    fun loadAdapter(): SavedAdapter? {
        val addr = prefs.getString("adapter_address", null) ?: return null
        return SavedAdapter(addr, prefs.getBoolean("adapter_is_ble", false), prefs.getString("adapter_name", null))
    }

    fun saveAdapter(adapter: SavedAdapter) {
        prefs.edit()
            .putString("adapter_address", adapter.address)
            .putBoolean("adapter_is_ble", adapter.isBle)
            .putString("adapter_name", adapter.name)
            .apply()
    }

    fun clearAdapter() {
        prefs.edit().remove("adapter_address").remove("adapter_is_ble").remove("adapter_name").apply()
    }

    /** Returns null when the user never changed the PID selection (use defaults). */
    fun loadEnabledPids(): Set<ObdPid>? {
        val names = prefs.getStringSet("enabled_pids", null) ?: return null
        val saved = names.mapNotNull { n -> ObdPid.entries.firstOrNull { it.name == n } }.toSet()
        // PIDs added in a newer app version were never shown to the user: use their default.
        val known = prefs.getStringSet("known_pids", null)
            ?: ObdPid.entries.map { it.name }.toSet() - PIDS_ADDED_IN_V2
        val added = ObdPid.entries.filter { it.name !in known && it.defaultEnabled }
        return saved + added
    }

    fun saveEnabledPids(pids: Set<ObdPid>) {
        prefs.edit()
            .putStringSet("enabled_pids", pids.map { it.name }.toSet())
            .putStringSet("known_pids", ObdPid.entries.map { it.name }.toSet())
            .apply()
    }

    fun isBackgroundLoggingEnabled(): Boolean = prefs.getBoolean("background_logging", true)
    fun setBackgroundLoggingEnabled(enabled: Boolean) { prefs.edit().putBoolean("background_logging", enabled).apply() }

    fun isKeepScreenOnWhileDriving(): Boolean = prefs.getBoolean("keep_screen_on_driving", true)
    fun setKeepScreenOnWhileDriving(enabled: Boolean) { prefs.edit().putBoolean("keep_screen_on_driving", enabled).apply() }

    /**
     * Attach the day's weather to each trip (one keyless Open-Meteo lookup per drive, sent with
     * the trip's own coordinates). Cold air, rain and headwind explain a lot of fuel-economy
     * variation, so this is on by default; turning it off keeps the coordinates on the phone.
     */
    fun isWeatherLookupEnabled(): Boolean = prefs.getBoolean("weather_lookup", true)

    fun setWeatherLookupEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("weather_lookup", enabled).apply()
    }

    /**
     * Start recording as soon as the phone connects to the car (its hands-free Bluetooth, which
     * is what Android Auto uses). On by default: the owner asked for drives to begin without
     * touching the phone. Still requires the adapter to be set up and auto trip recording on.
     */
    fun isStartRecordingOnCarConnection(): Boolean =
        prefs.getBoolean("start_recording_on_car_connection", true)

    fun setStartRecordingOnCarConnection(enabled: Boolean) {
        prefs.edit().putBoolean("start_recording_on_car_connection", enabled).apply()
    }

    /** The car's hands-free Bluetooth, used only as a "you're in the car" trigger. */
    fun loadCarBluetooth(): SavedAdapter? {
        val addr = prefs.getString("car_bt_address", null) ?: return null
        return SavedAdapter(addr, false, prefs.getString("car_bt_name", null))
    }

    fun saveCarBluetooth(device: SavedAdapter?) {
        val e = prefs.edit()
        if (device == null) e.remove("car_bt_address").remove("car_bt_name")
        else e.putString("car_bt_address", device.address).putString("car_bt_name", device.name)
        e.apply()
    }

    fun isFirstRunCardDismissed(): Boolean = prefs.getBoolean("first_run_card_dismissed", false)

    fun dismissFirstRunCard() {
        prefs.edit().putBoolean("first_run_card_dismissed", true).apply()
    }

    /** The adapter Android has been asked to pair for background starts, if any. */
    fun loadCompanionAssociation(): CompanionAssociationRecord? {
        val mac = prefs.getString("companion_assoc_mac", null)?.takeIf { it.isNotBlank() } ?: return null
        return CompanionAssociationRecord(mac, prefs.getInt("companion_assoc_id", -1).takeIf { it >= 0 })
    }

    fun saveCompanionAssociation(record: CompanionAssociationRecord) {
        prefs.edit()
            .putString("companion_assoc_mac", record.macAddress)
            .putInt("companion_assoc_id", record.id ?: -1)
            .apply()
    }

    fun clearCompanionAssociation() {
        prefs.edit().remove("companion_assoc_mac").remove("companion_assoc_id").apply()
    }

    /** The one-time "record drives while closed" offer card was dismissed. */
    fun isCompanionOfferDismissed(): Boolean = prefs.getBoolean("companion_offer_dismissed", false)

    fun dismissCompanionOffer() {
        prefs.edit().putBoolean("companion_offer_dismissed", true).apply()
    }

    /** Wall-clock time of the last engine activity, used to pick the next background cadence. */
    fun backgroundCheckLastEngineActivityMs(): Long = prefs.getLong("bg_check_last_activity", 0L)

    fun setBackgroundCheckLastEngineActivityMs(ms: Long) {
        prefs.edit().putLong("bg_check_last_activity", ms).apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private companion object {
        val PIDS_ADDED_IN_V2 = setOf("ABSOLUTE_LOAD", "ACCEL_PEDAL_D")
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
