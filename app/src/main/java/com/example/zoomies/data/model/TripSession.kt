package com.example.zoomies.data.model

import com.example.zoomies.data.diagnostics.CylinderMisfireSummary
import com.example.zoomies.data.hypermiling.EconomyFormat
import com.example.zoomies.data.hypermiling.KnockEpisodeTracker
import com.example.zoomies.data.motion.MotionFrame
import com.example.zoomies.data.weather.WeatherBrief
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

/**
 * One recorded point.
 *
 * Every PID-derived value is nullable: null means the value was not available (unsupported PID,
 * not read yet, or an OBD-stale row). That is deliberately different from "reads zero" — the old
 * non-null defaults made a missing coolant/knock/lambda look like a real 0 °C / no-knock / λ=1.
 * GPS- and speed-derived values (speed, acceleration, slope, instant economy) stay non-null
 * because the map/CSV always need a distance and colour band for a row.
 *
 * `engineRpm` was made nullable as well so a stale row cannot masquerade as 0 rpm; consumers that
 * need a number for the gear estimator fall back at the call site.
 */
data class TripPoint(
    val timestamp: Long,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val speedKmh: Float,
    val accelerationG: Float = 0f,
    val slopePercent: Float = 0f,
    val instantLPer100Km: Float = 0f,
    val fuelFlowLitersPerHour: Float? = null,
    val engineRpm: Float? = null,
    val engineLoad: Float? = null,
    val relativeThrottlePercent: Float? = null,
    val isDfcoActive: Boolean,
    val ignitionTiming: Float? = null,   // Real polled PID 010E — Timing Advance BTDC
    val coolantTempC: Float? = null,
    val intakeAirTempC: Float? = null,
    val shortTermFuelTrim: Float? = null,
    val longTermFuelTrim: Float? = null,
    val commandedLambda: Float? = null,
    val measuredLambda: Float? = null,
    val mafGPerSec: Float? = null,
    val intakeMapKpa: Float? = null,
    val fuelRailPressureActualBar: Float? = null,  // Real polled PID 0123 (if supported)
    val knockRetard: Float? = null,                // Real polled Mode 22 PID 2203EC — Knock Control Spark Retard (°)
    val isLugging: Boolean = false,
    val isAboutToLug: Boolean = false,
    /** Raw WGS84 ellipsoid height from the GPS; [altitudeMeters] holds height above mean sea level. */
    val altitudeEllipsoidMeters: Double? = null,
    val verticalAccuracyMeters: Float? = null,
    /** Age of the oldest OBD value used for this row, in ms (null when OBD was unavailable). */
    val obdAgeMs: Long? = null,
    /** Age of the GPS fix used for this row, in ms (null when no fix was used). */
    val gpsAgeMs: Long? = null,
    /** True when the row was written without fresh OBD data (GPS-only row). */
    val obdStale: Boolean = false,
    /** Cylinder fill 0-1 used for lugging / knock / heavy-load decisions. */
    val fill: Float? = null,
    /** Which signal [fill] came from: ABS_LOAD, MAP_BARO or CALC_LOAD. */
    val fillSource: String? = null,
    val absoluteLoadPercent: Float? = null,
    val baroKpa: Float? = null,
    val pedalPercent: Float? = null,
    /** Knock retard outside the allowed leeway (see KnockMonitor). */
    val knockFlagged: Boolean = false,
    // Additional polled PIDs (item added later than the original log; all nullable).
    /** Raw bank-1 fuel system status (0103): 1 OL cold, 2 closed loop, 4 OL load/decel, 8 OL fault, 16 CL fault. */
    val fuelSystemStatus: Float? = null,
    /** ECU / module voltage (0142), volts. */
    val controlModuleVoltage: Float? = null,
    /** Fuel tank level (012F), percent. */
    val fuelLevelPercent: Float? = null,
    /** Ambient air temperature (0146), °C. */
    val ambientAirTempC: Float? = null,
    /** Catalyst temperature bank 1 sensor 1 (013C), °C. */
    val catalystTempC: Float? = null,
    /** EVAP commanded purge (012E), percent. */
    val evapPurgePercent: Float? = null,
    /** EVAP system vapour pressure (0132), Pa (signed). */
    val evapVaporPressurePa: Float? = null,
    /** Slope from the phone's motion sensors, null unless trusted. */
    val motionSlopePercent: Float? = null,
    /** Phone sensor averages since the previous point, kept so the slope maths can be checked and tuned against real drives. */
    val motion: MotionFrame? = null
) {
    val throttlePercent: Float? get() = relativeThrottlePercent
    val measuredAfr: Float? get() = measuredLambda?.let { it * 14.7f }
    val commandedAfr: Float? get() = commandedLambda?.let { it * 14.7f }
    val fuelRailPressureActualPsi: Float? get() = fuelRailPressureActualBar?.let { it * 14.5038f }

    // Secondary constructor for backward compatibility with legacy callers
    constructor(
        timestamp: Long,
        latitude: Double? = null,
        longitude: Double? = null,
        speedKmh: Float,
        instantLPer100Km: Float = 0f,
        fuelFlowLitersPerHour: Float? = null,
        engineRpm: Float? = null,
        engineLoad: Float? = null,
        throttlePercent: Float? = null,
        isDfcoActive: Boolean,
        ignitionTiming: Float? = null,
        coolantTempC: Float? = null,
        intakeAirTempC: Float? = null,
        shortTermFuelTrim: Float? = null,
        longTermFuelTrim: Float? = null,
        commandedLambda: Float? = null,
        measuredLambda: Float? = null,
        mafGPerSec: Float? = null,
        intakeMapKpa: Float? = null,
        fuelRailPressureActualBar: Float? = null,
        knockRetard: Float? = null,
        isLugging: Boolean = false,
        isAboutToLug: Boolean = false
    ) : this(
        timestamp = timestamp,
        latitude = latitude,
        longitude = longitude,
        altitudeMeters = null,
        speedKmh = speedKmh,
        accelerationG = 0f,
        slopePercent = 0f,
        instantLPer100Km = instantLPer100Km,
        fuelFlowLitersPerHour = fuelFlowLitersPerHour,
        engineRpm = engineRpm,
        engineLoad = engineLoad,
        relativeThrottlePercent = throttlePercent,
        isDfcoActive = isDfcoActive,
        ignitionTiming = ignitionTiming,
        coolantTempC = coolantTempC,
        intakeAirTempC = intakeAirTempC,
        shortTermFuelTrim = shortTermFuelTrim,
        longTermFuelTrim = longTermFuelTrim,
        commandedLambda = commandedLambda,
        measuredLambda = measuredLambda,
        mafGPerSec = mafGPerSec,
        intakeMapKpa = intakeMapKpa,
        fuelRailPressureActualBar = fuelRailPressureActualBar,
        knockRetard = knockRetard,
        isLugging = isLugging,
        isAboutToLug = isAboutToLug
    )
}

data class TripSession(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String = "Commute Run",
    val startTime: Long = System.currentTimeMillis(),
    val endTime: Long? = null,
    val distanceKm: Float = 0f,
    val fuelConsumedLiters: Float = 0f,
    val idleTimeSeconds: Long = 0L,
    val idleFuelLiters: Float = 0f,
    val dfcoTimeSeconds: Long = 0L,
    val maxSpeedKmh: Float = 0f,
    val ecoScore: Int = 85,
    val unsupportedPids: List<String> = emptyList(),
    val points: List<TripPoint> = emptyList(),
    val isManualTrip: Boolean = false,
    /** Distance from GPS fixes, kept alongside the OBD-speed distance as a cross-check. */
    val gpsDistanceKm: Float = 0f,
    /** Computed when the trip finishes; null when there was not enough good altitude data. */
    val elevationGainMeters: Float? = null,
    /** True when the per-point log hit its size cap (totals are still complete). */
    val pointsTruncated: Boolean = false,
    /**
     * Distance driven while fuel flow was known. Economy is fuel ÷ this distance, so a leg
     * with no OBD data (GPS-only) does not dilute the average. Null for older trips.
     */
    val fuelKnownDistanceKm: Float? = null,
    /** Speed multiplier from tire size applied during this trip (fitted ÷ stock circumference). */
    val tireCorrection: Float = 1f,
    val tireLabel: String? = null,
    /** GPS ÷ corrected OBD speed over steady driving; null when there was not enough data. */
    val speedCheckRatio: Float? = null,
    val speedCheckSamples: Int = 0,
    // Values derived from [points], cached in the summary sidecar (trips/index/<id>.json) so the
    // trip list can be shown without parsing megabytes of point data at startup. Null on files
    // written before the sidecars existed (or on a live in-progress trip), hence nullable.
    val storedPointCount: Int? = null,
    val storedGeoPointCount: Int? = null,
    val storedKnockEventCount: Int? = null,
    val storedObdLostPointCount: Int? = null,
    /** Knock-retard episodes, recorded live or derived from the point log of older trips. */
    val knockEpisodes: List<KnockEpisode> = emptyList(),
    /** True when the per-trip episode cap (1000) was reached. */
    val knockEpisodesTruncated: Boolean = false,
    /** Mode 06 misfire counters read during the trip (start + every 5 minutes). */
    val misfireSnapshots: List<MisfireSnapshot> = emptyList(),
    /** False when the ECU said this link has no misfire Mode 06 MIDs; null when unknown. */
    val misfireSupported: Boolean? = null,
    /** Quiet ECU status reads: one after trip start, then 0101 every 15 minutes. */
    val ecuStatus: List<EcuStatusSnapshot> = emptyList(),
    /** The once-per-day full Mode 06 monitor read taken during this trip. */
    val mode06Monitors: List<Mode06MonitorRecord> = emptyList(),
    /**
     * The day's weather at the trip's start (temperature, rain, wind, pressure). Weather moves
     * fuel economy — cold air, wet roads and headwind all cost fuel — so every trip carries a
     * brief when the lookup succeeded. Null when it did not; nothing is ever invented.
     */
    val weather: WeatherBrief? = null
) {
    val durationSeconds: Long
        get() = ((endTime ?: System.currentTimeMillis()) - startTime) / 1000

    /** The distance the fuel figure covers. */
    val economyDistanceKm: Float
        get() = fuelKnownDistanceKm ?: distanceKm

    val averageLPer100Km: Float
        get() = if (economyDistanceKm > 0.05f) (fuelConsumedLiters * 100f / economyDistanceKm) else 0f

    /** Share of the trip distance that has fuel data, 0-1. */
    val fuelCoverage: Float
        get() = if (distanceKm > 0.05f) (economyDistanceKm / distanceKm).coerceIn(0f, 1f) else 1f

    /** True when economy is based on only part of the distance (e.g. OBD dropped out). */
    val hasPartialFuelCoverage: Boolean
        get() = distanceKm > 0.5f && fuelCoverage < 0.98f

    /**
     * Number of knock episodes outside the allowed leeway. [knockEpisodes] (tracked per sample by
     * `KnockEpisodeTracker`) is the accurate source: the 1 Hz point log can merge or miss
     * transitions, which used to make the trip list disagree with the trip's own episode list.
     * Only a trip with no episode list at all falls back to the point-transition count (or, for a
     * points-free history entry, the cached sidecar value).
     */
    val knockEventCount: Int
        get() = when {
            knockEpisodes.isNotEmpty() -> knockEpisodes.count { it.flagged }
            points.isNotEmpty() -> computeKnockEventCount()
            else -> storedKnockEventCount ?: 0
        }

    private fun computeKnockEventCount(): Int =
        points.zipWithNext().count { (a, b) -> !a.knockFlagged && b.knockFlagged } +
            (if (points.firstOrNull()?.knockFlagged == true) 1 else 0)

    /** Points where OBD data stopped (engine off or link lost) during the trip. */
    val obdLostPoints: List<TripPoint>
        get() = points.zipWithNext().filter { (a, b) -> !a.obdStale && b.obdStale }.map { it.second }

    /** Number of OBD-lost events; cached for history entries that have no points. */
    val obdLostPointCount: Int
        get() = if (points.isNotEmpty()) obdLostPoints.size else storedObdLostPointCount ?: 0

    /** Number of recorded points, without needing to hold them (see [storedPointCount]). */
    val pointCount: Int
        get() = if (points.isNotEmpty()) points.size else storedPointCount ?: 0

    val flaggedKnockEpisodes: List<KnockEpisode>
        get() = knockEpisodes.filter { it.flagged }

    val excusedKnockEpisodes: List<KnockEpisode>
        get() = knockEpisodes.filterNot { it.flagged }

    /** Highest retard among flagged episodes; null when none were flagged. */
    val flaggedKnockPeakDeg: Float?
        get() = flaggedKnockEpisodes.maxOfOrNull { it.peakRetardDeg }

    val lastMisfireSnapshot: MisfireSnapshot?
        get() = misfireSnapshots.lastOrNull()

    /** The newest quiet ECU status read, or null when none succeeded. */
    val latestEcuStatus: EcuStatusSnapshot?
        get() = ecuStatus.maxByOrNull { it.timestampMs }

    /** Seconds of engine run time at the first read, when the app joined a trip already running. */
    val joinedEngineStartSeconds: Long?
        get() = ecuStatus.firstOrNull()?.joinedAfterEngineStartSeconds

    /** True once the ECU counter says the engine had already been running when we joined. */
    val joinedAfterEngineStart: Boolean get() = joinedEngineStartSeconds != null

    /**
     * Per-cylinder misfire change across this trip's reads. The $0C counter is per ignition /
     * drive cycle, so the first read is the baseline: a first read that is already non-zero
     * means misfires happened before the trip's first read. Empty when there were no reads.
     */
    fun misfireChanges(): List<CylinderMisfireChange> {
        if (misfireSnapshots.isEmpty()) return emptyList()
        val first = misfireSnapshots.first()
        val last = misfireSnapshots.last()
        val cylinders = (first.cylinders.map { it.cylinder } + last.cylinders.map { it.cylinder })
            .distinct()
            .sorted()
        return cylinders.map { cylinder ->
            val firstSummary = first.cylinder(cylinder)
            val lastSummary = last.cylinder(cylinder)
            val firstCount = firstSummary?.currentCycleCount
            val lastCount = lastSummary?.currentCycleCount
            CylinderMisfireChange(
                cylinder = cylinder,
                lastCycleCount = lastCount,
                firstCycleCount = firstCount,
                changeDuringTrip = if (firstCount != null && lastCount != null) lastCount - firstCount else null,
                tenCycleAverage = lastSummary?.historyCount,
                firstTenCycleAverage = firstSummary?.historyCount
            )
        }
    }

    val speedCheckNeedsAttention: Boolean
        get() = speedCheckRatio != null && kotlin.math.abs(speedCheckRatio - 1f) > SPEED_CHECK_TOLERANCE

    private fun eventFor(prev: TripPoint?, p: TripPoint): String {
        val events = mutableListOf<String>()
        if (prev != null && !prev.obdStale && p.obdStale) events += "OBD_LOST_ENGINE_OFF"
        if (prev != null && prev.obdStale && !p.obdStale) events += "OBD_RESUMED"
        if (p.knockFlagged && prev?.knockFlagged != true) events += "KNOCK_START"
        if (!p.knockFlagged && prev?.knockFlagged == true) events += "KNOCK_END"
        return events.joinToString(";")
    }

    val geoPoints: List<TripPoint>
        get() = points.filter { it.latitude != null && it.longitude != null }

    /** Geo-tagged point count; cached for history entries that have no points. */
    val geoPointCount: Int
        get() = if (points.isNotEmpty()) geoPoints.size else storedGeoPointCount ?: 0

    val hasGpsRoute: Boolean
        get() = geoPointCount >= 2

    /**
     * This trip without its point log, with the derived values the UI needs cached in the
     * stored* fields. Used for the history list and the per-trip summary sidecar.
     */
    fun toSummary(): TripSession = copy(
        points = emptyList(),
        storedPointCount = storedPointCount ?: points.size,
        storedGeoPointCount = storedGeoPointCount ?: geoPoints.size,
        storedKnockEventCount = storedKnockEventCount ?: knockEventCount,
        storedObdLostPointCount = storedObdLostPointCount ?: obdLostPoints.size
    )

    /** Compact JSON for the sidecar: identical metadata to [toJsonString] but no points. */
    fun toSummaryJsonString(): String = toSummary().toJsonString(includePoints = false)

    fun toCsvString(): String {
        val sb = StringBuilder()
        sb.append("Timestamp,Latitude,Longitude,Altitude_MSL_m,Slope_pct,Speed_kmh,Acceleration_g,Instant_L_100km,Fuel_Flow_Lh,RPM,Engine_Load,Relative_Throttle_pct,DFCO_Active,Ignition_Timing_BTDC,Knock_Retard_deg,Coolant_Temp_C,IAT_C,STFT_pct,LTFT_pct,Commanded_Lambda,Commanded_AFR,Measured_Lambda,Measured_AFR,MAF_gps,MAP_kpa,Rail_Pressure_Actual_bar,Rail_Pressure_Actual_psi,Lugging_State,Altitude_Ellipsoid_m,Vertical_Accuracy_m,OBD_Age_ms,GPS_Age_ms,OBD_Stale,Fill,Fill_Source,Absolute_Load_pct,Baro_kpa,Pedal_pct,Knock_Flag,Tire_Correction,Event,Fuel_System_Status,ECU_Voltage_V,Fuel_Level_pct,Ambient_C,Catalyst_C,Evap_Purge_pct,Evap_Vapor_Pa,Weather,Weather_Temp_C,Weather_Min_C,Weather_Max_C,Weather_Precip_mm,Weather_Wind_kmh,Weather_Wind_Dir_deg,Weather_Humidity_pct,Weather_Pressure_hPa\n")
        val tireStr = String.format(Locale.US, "%.4f", tireCorrection)
        // Each misfire read is attached to the first point at or after its timestamp, so the
        // CSV shows when the counters were sampled without adding extra rows.
        val misfireTokens = misfireTokenByPointIndex()
        var prev: TripPoint? = null
        points.forEachIndexed { index, p ->
            // Locale.US: a comma decimal separator would corrupt the CSV columns.
            val latStr = p.latitude?.let { String.format(Locale.US, "%.6f", it) } ?: ""
            val lonStr = p.longitude?.let { String.format(Locale.US, "%.6f", it) } ?: ""
            val altStr = p.altitudeMeters?.let { String.format(Locale.US, "%.2f", it) } ?: ""
            val slopeStr = if (p.altitudeMeters != null) String.format(Locale.US, "%.2f", p.slopePercent) else ""
            val accelStr = String.format(Locale.US, "%.3f", p.accelerationG)
            val altEllStr = p.altitudeEllipsoidMeters?.let { String.format(Locale.US, "%.2f", it) } ?: ""
            val vAccStr = p.verticalAccuracyMeters?.let { String.format(Locale.US, "%.1f", it) } ?: ""
            val luggingStr = when {
                p.isLugging -> "LUGGING"
                p.isAboutToLug -> "ABOUT_TO_LUG"
                else -> "NORMAL"
            }
            // Rows without OBD data (engine off / link lost) leave engine columns empty rather
            // than writing zeros and a fake lambda of 1.0. A value that was never read on a fresh
            // row is blank for the same reason.
            val obdCols = if (p.obdStale) List(21) { "" }.joinToString(",") else
                listOf(
                    EconomyFormat.csv(p.instantLPer100Km),
                    p.fuelFlowLitersPerHour?.toString() ?: "",
                    p.engineRpm?.toString() ?: "",
                    p.engineLoad?.toString() ?: "",
                    p.relativeThrottlePercent?.toString() ?: "",
                    if (p.isDfcoActive) 1 else 0,
                    p.ignitionTiming?.toString() ?: "",
                    p.knockRetard?.toString() ?: "",
                    p.coolantTempC?.toString() ?: "",
                    p.intakeAirTempC?.toString() ?: "",
                    p.shortTermFuelTrim?.toString() ?: "",
                    p.longTermFuelTrim?.toString() ?: "",
                    p.commandedLambda?.toString() ?: "",
                    p.commandedAfr?.toString() ?: "",
                    p.measuredLambda?.toString() ?: "",
                    p.measuredAfr?.toString() ?: "",
                    p.mafGPerSec?.toString() ?: "",
                    p.intakeMapKpa?.toString() ?: "",
                    p.fuelRailPressureActualBar?.toString() ?: "",
                    p.fuelRailPressureActualPsi?.toString() ?: "",
                    luggingStr
                ).joinToString(",")
            // One weather brief per trip, so the weather columns are filled on the first row only;
            // repeating the same values on every per-second row would just be noise.
            val weatherColumns = if (index == 0) weatherCsvColumns() else EMPTY_WEATHER_COLUMNS
            val events = eventFor(prev, p)
            val misfireToken = misfireTokens[index]
            val eventColumn = when {
                events.isEmpty() -> misfireToken ?: ""
                misfireToken == null -> events
                else -> "$events;$misfireToken"
            }
            sb.append("${p.timestamp},$latStr,$lonStr,$altStr,$slopeStr,${p.speedKmh},$accelStr,$obdCols,$altEllStr,$vAccStr,${p.obdAgeMs ?: ""},${p.gpsAgeMs ?: ""},${if (p.obdStale) 1 else 0},${p.fill?.let { String.format(Locale.US, "%.3f", it) } ?: ""},${p.fillSource ?: ""},${p.absoluteLoadPercent ?: ""},${p.baroKpa ?: ""},${p.pedalPercent ?: ""},${if (p.knockFlagged) 1 else 0},$tireStr,$eventColumn,${p.fuelSystemStatus ?: ""},${p.controlModuleVoltage ?: ""},${p.fuelLevelPercent ?: ""},${p.ambientAirTempC ?: ""},${p.catalystTempC ?: ""},${p.evapPurgePercent ?: ""},${p.evapVaporPressurePa ?: ""},$weatherColumns\n")
            prev = p
        }
        return sb.toString()
    }

    /**
     * The weather columns for the first row of the export: the brief, then the numbers behind it.
     * Empty when the trip has no weather. The brief's "·" separators keep it comma-free; commas
     * are swapped defensively so one stray character can never shift every column after it.
     */
    private fun weatherCsvColumns(): String {
        val w = weather ?: return EMPTY_WEATHER_COLUMNS
        return listOf(
            w.brief.replace(',', ';'),
            w.temperatureC?.toString() ?: "",
            w.minTemperatureC?.toString() ?: "",
            w.maxTemperatureC?.toString() ?: "",
            w.precipitationMm?.toString() ?: "",
            w.windSpeedKmh?.toString() ?: "",
            w.windDirectionDeg?.toString() ?: "",
            w.humidityPercent?.toString() ?: "",
            w.pressureHpa?.toString() ?: ""
        ).joinToString(",")
    }

    /**
     * Point index → MISFIRE_READ event token(s). Multiple reads can land on the same point on
     * a very short trip; they are joined with ';' just like the other event tokens.
     */
    private fun misfireTokenByPointIndex(): Map<Int, String> {
        if (misfireSnapshots.isEmpty() || points.isEmpty()) return emptyMap()
        val byPoint = LinkedHashMap<Int, MutableList<String>>()
        for (snapshot in misfireSnapshots.sortedBy { it.timestampMs }) {
            val index = points.indexOfFirst { it.timestamp >= snapshot.timestampMs }
            if (index < 0) continue // read after the last point: no row to attach it to
            byPoint.getOrPut(index) { mutableListOf() }.add(misfireEventToken(snapshot))
        }
        return byPoint.mapValues { (_, tokens) -> tokens.joinToString(";") }
    }

    /** e.g. "MISFIRE_READ c1=0 c2=30 c3=— c4=— all=30" (no commas: CSV-safe). */
    private fun misfireEventToken(snapshot: MisfireSnapshot): String {
        val byCylinder = snapshot.cylinders.associateBy { it.cylinder }
        val parts = (1..4).map { cylinder ->
            val count = byCylinder[cylinder]?.currentCycleCount
            "c$cylinder=${count ?: "—"}"
        } + "all=${snapshot.allCylindersCurrentCycle ?: "—"}"
        return "MISFIRE_READ ${parts.joinToString(" ")}"
    }

    private fun ecuStatusToJson(): JSONArray {
        val arr = JSONArray()
        ecuStatus.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("t", s.timestampMs)
                    s.engineRunTimeSeconds?.let { put("run_s", it) }
                    s.warmUpsSinceCodesCleared?.let { put("warmups", it) }
                    s.kmSinceCodesCleared?.let { put("km_cleared", it) }
                    s.minutesSinceCodesCleared?.let { put("min_cleared", it) }
                    s.kmWithMilOn?.let { put("km_mil", it) }
                    s.minutesWithMilOn?.let { put("min_mil", it) }
                    s.milOn?.let { put("mil", it) }
                    s.dtcCount?.let { put("dtc_count", it) }
                    if (s.readinessMonitors.isNotEmpty()) {
                        put(
                            "readiness",
                            JSONArray().apply {
                                s.readinessMonitors.forEach { m ->
                                    put(
                                        JSONObject()
                                            .put("name", m.name)
                                            .put("available", m.isAvailable)
                                            .put("complete", m.isComplete)
                                    )
                                }
                            }
                        )
                    }
                }
            )
        }
        return arr
    }

    private fun mode06MonitorsToJson(): JSONArray {
        val arr = JSONArray()
        mode06Monitors.forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("mid", m.mid)
                    put("tid", m.tid)
                    put("name", m.name)
                    put("value", m.value.toDouble())
                    put("min", m.minLimit.toDouble())
                    put("max", m.maxLimit.toDouble())
                    put("unit", m.unit)
                    put("pass", m.passed)
                    m.cylinderNumber?.let { put("cyl", it) }
                }
            )
        }
        return arr
    }

    private fun knockEpisodesToJson(): JSONArray {
        val arr = JSONArray()
        knockEpisodes.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("startMs", e.startMs)
                    put("endMs", e.endMs)
                    put("peak", e.peakRetardDeg.toDouble())
                    put("avg", e.avgRetardDeg.toDouble())
                    put("flagged", e.flagged)
                    e.maxFill?.let { put("maxFill", it.toDouble()) }
                    e.rpmAtPeak?.let { put("rpm", it.toDouble()) }
                    e.speedAtPeakKmh?.let { put("speed", it.toDouble()) }
                    e.timingAtPeakDeg?.let { put("timing", it.toDouble()) }
                    e.coolantC?.let { put("coolant", it.toDouble()) }
                    e.iatC?.let { put("iat", it.toDouble()) }
                    put("hardPull", e.hardPull)
                    put("samples", e.sampleCount)
                    if (e.derivedFromPoints) put("fromPoints", true)
                }
            )
        }
        return arr
    }

    private fun misfireSnapshotsToJson(): JSONArray {
        val arr = JSONArray()
        misfireSnapshots.forEach { snapshot ->
            val snapshotObj = JSONObject()
            snapshotObj.put("t", snapshot.timestampMs)
            snapshot.allCylindersCurrentCycle?.let { snapshotObj.put("all", it) }
            val cylArr = JSONArray()
            snapshot.cylinders.forEach { cyl ->
                cylArr.put(
                    JSONObject().apply {
                        put("cyl", cyl.cylinder)
                        cyl.currentCycleCount?.let { put("cur", it) }
                        cyl.currentCycleLimit?.let { put("curMax", it) }
                        cyl.historyCount?.let { put("hist", it) }
                        cyl.historyLimit?.let { put("histMax", it) }
                        put("pass", cyl.passed)
                    }
                )
            }
            snapshotObj.put("cylinders", cylArr)
            arr.put(snapshotObj)
        }
        return arr
    }

    fun toJsonString(): String = toJsonString(includePoints = true)

    private fun toJsonString(includePoints: Boolean): String {
        val obj = JSONObject()
        obj.put("id", id)
        obj.put("title", title)
        obj.put("startTime", startTime)
        if (endTime != null) obj.put("endTime", endTime)
        obj.put("distanceKm", distanceKm.toDouble())
        obj.put("fuelConsumedLiters", fuelConsumedLiters.toDouble())
        obj.put("idleTimeSeconds", idleTimeSeconds)
        obj.put("idleFuelLiters", idleFuelLiters.toDouble())
        obj.put("dfcoTimeSeconds", dfcoTimeSeconds)
        obj.put("maxSpeedKmh", maxSpeedKmh.toDouble())
        obj.put("ecoScore", ecoScore)
        obj.put("isManualTrip", isManualTrip)
        obj.put("gpsDistanceKm", gpsDistanceKm.toDouble())
        if (elevationGainMeters != null) obj.put("elevationGainMeters", elevationGainMeters.toDouble())
        obj.put("pointsTruncated", pointsTruncated)
        if (fuelKnownDistanceKm != null) obj.put("fuelKnownDistanceKm", fuelKnownDistanceKm.toDouble())
        obj.put("tireCorrection", tireCorrection.toDouble())
        if (tireLabel != null) obj.put("tireLabel", tireLabel)
        if (speedCheckRatio != null) obj.put("speedCheckRatio", speedCheckRatio.toDouble())
        obj.put("speedCheckSamples", speedCheckSamples)
        // Derived-from-points values, so a summary can be used without ever reading the points.
        storedPointCount?.let { obj.put("pointCount", it) }
        storedGeoPointCount?.let { obj.put("geoPointCount", it) }
        storedKnockEventCount?.let { obj.put("knockEventCount", it) }
        storedObdLostPointCount?.let { obj.put("obdLostPointCount", it) }

        // Small enough to live in both the full trip and the summary sidecar, so the trip list
        // can show amounts and misfire counts without loading the point log.
        obj.put("knockEpisodes", knockEpisodesToJson())
        if (knockEpisodesTruncated) obj.put("knockEpisodesTruncated", true)
        obj.put("misfireSnapshots", misfireSnapshotsToJson())
        misfireSupported?.let { obj.put("misfireSupported", it) }
        obj.put("ecuStatus", ecuStatusToJson())
        if (mode06Monitors.isNotEmpty()) obj.put("mode06Monitors", mode06MonitorsToJson())
        weather?.let { obj.put("weather", it.toJson()) }

        val unsuppArr = JSONArray()
        unsupportedPids.forEach { unsuppArr.put(it) }
        obj.put("unsupportedPids", unsuppArr)

        if (!includePoints) return obj.toString()

        val ptsArr = JSONArray()
        points.forEach { p ->
            val pObj = JSONObject()
            pObj.put("t", p.timestamp)
            if (p.latitude != null) pObj.put("lat", p.latitude)
            if (p.longitude != null) pObj.put("lon", p.longitude)
            if (p.altitudeMeters != null) pObj.put("alt", p.altitudeMeters)
            pObj.put("spd", p.speedKmh.toDouble())
            pObj.put("acc", p.accelerationG.toDouble())
            pObj.put("slp", p.slopePercent.toDouble())
            // JSON has no infinity; store the idle ∞ as the string "inf".
            if (p.instantLPer100Km.isInfinite()) pObj.put("l100", "inf") else pObj.put("l100", p.instantLPer100Km.toDouble())
            // Missing PID-derived values are omitted entirely; a reader must not see a fake 0.
            p.fuelFlowLitersPerHour?.let { pObj.put("flow", it.toDouble()) }
            p.engineRpm?.let { pObj.put("rpm", it.toDouble()) }
            p.engineLoad?.let { pObj.put("load", it.toDouble()) }
            p.relativeThrottlePercent?.let { pObj.put("rthr", it.toDouble()) }
            pObj.put("dfco", p.isDfcoActive)
            p.ignitionTiming?.let { pObj.put("ign", it.toDouble()) }
            p.coolantTempC?.let { pObj.put("ect", it.toDouble()) }
            p.intakeAirTempC?.let { pObj.put("iat", it.toDouble()) }
            p.shortTermFuelTrim?.let { pObj.put("stft", it.toDouble()) }
            p.longTermFuelTrim?.let { pObj.put("ltft", it.toDouble()) }
            p.commandedLambda?.let { pObj.put("clam", it.toDouble()) }
            p.measuredLambda?.let { pObj.put("mlam", it.toDouble()) }
            p.mafGPerSec?.let { pObj.put("maf", it.toDouble()) }
            p.intakeMapKpa?.let { pObj.put("map", it.toDouble()) }
            p.fuelRailPressureActualBar?.let { pObj.put("frp_act", it.toDouble()) }
            p.knockRetard?.let { pObj.put("kr", it.toDouble()) }
            pObj.put("lug", p.isLugging)
            pObj.put("atl", p.isAboutToLug)
            if (p.altitudeEllipsoidMeters != null) pObj.put("altE", p.altitudeEllipsoidMeters)
            if (p.verticalAccuracyMeters != null) pObj.put("vacc", p.verticalAccuracyMeters.toDouble())
            if (p.obdAgeMs != null) pObj.put("obdAge", p.obdAgeMs)
            if (p.gpsAgeMs != null) pObj.put("gpsAge", p.gpsAgeMs)
            if (p.obdStale) pObj.put("stale", true)
            if (p.fill != null) pObj.put("fill", p.fill.toDouble())
            if (p.fillSource != null) pObj.put("fillSrc", p.fillSource)
            if (p.absoluteLoadPercent != null) pObj.put("absLoad", p.absoluteLoadPercent.toDouble())
            if (p.baroKpa != null) pObj.put("baro", p.baroKpa.toDouble())
            if (p.pedalPercent != null) pObj.put("pedal", p.pedalPercent.toDouble())
            if (p.knockFlagged) pObj.put("knockFlag", true)
            p.fuelSystemStatus?.let { pObj.put("fss", it.toDouble()) }
            p.controlModuleVoltage?.let { pObj.put("volt", it.toDouble()) }
            p.fuelLevelPercent?.let { pObj.put("fuel_lvl", it.toDouble()) }
            p.ambientAirTempC?.let { pObj.put("amb", it.toDouble()) }
            p.catalystTempC?.let { pObj.put("cat", it.toDouble()) }
            p.evapPurgePercent?.let { pObj.put("purge", it.toDouble()) }
            p.evapVaporPressurePa?.let { pObj.put("evap_pa", it.toDouble()) }
            p.motionSlopePercent?.let { pObj.put("mslp", it.toDouble()) }
            p.motion?.let { motion ->
                // Rounded so a trip point stays small; the reader undoes nothing.
                val imu = JSONArray()
                imu.put(motion.durationMs)
                imu.put((motion.ax * 1000f).roundToInt() / 1000.0)
                imu.put((motion.ay * 1000f).roundToInt() / 1000.0)
                imu.put((motion.az * 1000f).roundToInt() / 1000.0)
                imu.put((motion.gx * 100_000f).roundToInt() / 100_000.0)
                imu.put((motion.gy * 100_000f).roundToInt() / 100_000.0)
                imu.put((motion.gz * 100_000f).roundToInt() / 100_000.0)
                pObj.put("imu", imu)
            }
            ptsArr.put(pObj)
        }
        obj.put("points", ptsArr)
        return obj.toString()
    }

    companion object {
        /** GPS vs OBD speed disagreement above this (2%) suggests the tire setting is off. */
        const val SPEED_CHECK_TOLERANCE = 0.02f

        /**
         * Placeholder for the weather columns on every row but the first (one brief per trip):
         * brief, temp, min, max, precip, wind, wind direction, humidity, pressure.
         */
        private val EMPTY_WEATHER_COLUMNS = List(9) { "" }.joinToString(",")

        /**
         * Version of the summary sidecar format. Bump when a derived field is added, so the
         * startup scan rebuilds old sidecars from their full trip file.
         * v2 added knock episodes and misfire snapshots.
         * v3 defines the flagged knock count as flagged episodes, not 1 Hz flag transitions.
         * v4 adds once-per-trip ECU status reads and the daily Mode 06 monitor records.
         * v5 adds the weather brief taken at the start of the trip.
         */
        const val SUMMARY_VERSION = 5

        private fun parseMisfireSnapshots(obj: JSONObject): List<MisfireSnapshot> {
            val arr = obj.optJSONArray("misfireSnapshots") ?: return emptyList()
            val snapshots = ArrayList<MisfireSnapshot>(arr.length())
            for (i in 0 until arr.length()) {
                val snapshotObj = arr.optJSONObject(i) ?: continue
                val cylinders = mutableListOf<CylinderMisfireSummary>()
                val cylArr = snapshotObj.optJSONArray("cylinders")
                if (cylArr != null) {
                    for (c in 0 until cylArr.length()) {
                        val cylObj = cylArr.optJSONObject(c) ?: continue
                        cylinders.add(
                            CylinderMisfireSummary(
                                cylinder = cylObj.optInt("cyl", 0),
                                currentCycleCount = if (cylObj.has("cur")) cylObj.getInt("cur") else null,
                                currentCycleLimit = if (cylObj.has("curMax")) cylObj.getInt("curMax") else null,
                                historyCount = if (cylObj.has("hist")) cylObj.getInt("hist") else null,
                                historyLimit = if (cylObj.has("histMax")) cylObj.getInt("histMax") else null,
                                passed = cylObj.optBoolean("pass", true)
                            )
                        )
                    }
                }
                snapshots.add(
                    MisfireSnapshot(
                        timestampMs = snapshotObj.optLong("t", 0L),
                        cylinders = cylinders,
                        allCylindersCurrentCycle = if (snapshotObj.has("all")) snapshotObj.getInt("all") else null
                    )
                )
            }
            return snapshots
        }

        private fun parseEcuStatus(obj: JSONObject): List<EcuStatusSnapshot> {
            val arr = obj.optJSONArray("ecuStatus") ?: return emptyList()
            val snapshots = ArrayList<EcuStatusSnapshot>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val readiness = mutableListOf<ReadinessMonitor>()
                s.optJSONArray("readiness")?.let { rArr ->
                    for (r in 0 until rArr.length()) {
                        val rObj = rArr.optJSONObject(r) ?: continue
                        val name = rObj.optString("name")
                        if (name.isNotBlank()) {
                            readiness.add(
                                ReadinessMonitor(
                                    name = name,
                                    isAvailable = rObj.optBoolean("available", false),
                                    isComplete = rObj.optBoolean("complete", false)
                                )
                            )
                        }
                    }
                }
                snapshots.add(
                    EcuStatusSnapshot(
                        timestampMs = s.optLong("t", 0L),
                        engineRunTimeSeconds = if (s.has("run_s")) s.getLong("run_s") else null,
                        warmUpsSinceCodesCleared = if (s.has("warmups")) s.getInt("warmups") else null,
                        kmSinceCodesCleared = if (s.has("km_cleared")) s.getInt("km_cleared") else null,
                        minutesSinceCodesCleared = if (s.has("min_cleared")) s.getInt("min_cleared") else null,
                        kmWithMilOn = if (s.has("km_mil")) s.getInt("km_mil") else null,
                        minutesWithMilOn = if (s.has("min_mil")) s.getInt("min_mil") else null,
                        milOn = if (s.has("mil")) s.getBoolean("mil") else null,
                        dtcCount = if (s.has("dtc_count")) s.getInt("dtc_count") else null,
                        readinessMonitors = readiness
                    )
                )
            }
            return snapshots
        }

        private fun parseMode06Monitors(obj: JSONObject): List<Mode06MonitorRecord> {
            val arr = obj.optJSONArray("mode06Monitors") ?: return emptyList()
            val monitors = ArrayList<Mode06MonitorRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                monitors.add(
                    Mode06MonitorRecord(
                        mid = m.optString("mid"),
                        tid = m.optString("tid"),
                        name = m.optString("name"),
                        value = m.optDouble("value", 0.0).toFloat(),
                        minLimit = m.optDouble("min", 0.0).toFloat(),
                        maxLimit = m.optDouble("max", 0.0).toFloat(),
                        unit = m.optString("unit", ""),
                        passed = m.optBoolean("pass", true),
                        cylinderNumber = if (m.has("cyl")) m.getInt("cyl") else null
                    )
                )
            }
            return monitors
        }

        private fun parseKnockEpisodes(arr: JSONArray): List<KnockEpisode> {
            val episodes = ArrayList<KnockEpisode>(arr.length())
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                episodes.add(
                    KnockEpisode(
                        startMs = e.optLong("startMs", 0L),
                        endMs = e.optLong("endMs", 0L),
                        peakRetardDeg = e.optDouble("peak", 0.0).toFloat(),
                        avgRetardDeg = e.optDouble("avg", 0.0).toFloat(),
                        flagged = e.optBoolean("flagged", false),
                        maxFill = if (e.has("maxFill")) e.getDouble("maxFill").toFloat() else null,
                        rpmAtPeak = if (e.has("rpm")) e.getDouble("rpm").toFloat() else null,
                        speedAtPeakKmh = if (e.has("speed")) e.getDouble("speed").toFloat() else null,
                        timingAtPeakDeg = if (e.has("timing")) e.getDouble("timing").toFloat() else null,
                        coolantC = if (e.has("coolant")) e.getDouble("coolant").toFloat() else null,
                        iatC = if (e.has("iat")) e.getDouble("iat").toFloat() else null,
                        hardPull = e.optBoolean("hardPull", false),
                        sampleCount = e.optInt("samples", 1),
                        derivedFromPoints = e.optBoolean("fromPoints", false)
                    )
                )
            }
            return episodes
        }

        /**
         * Rebuilds episodes from the ~1 Hz point log of a trip recorded before episodes were
         * stored. Points are flag-transition/spacing aware, so the episode boundaries are
         * approximate (hence derivedFromPoints = true). Points without fresh OBD data carry no
         * knock value and end an episode, exactly like live samples.
         */
        fun deriveKnockEpisodes(points: List<TripPoint>): Pair<List<KnockEpisode>, Boolean> {
            val tracker = KnockEpisodeTracker(derivedFromPoints = true)
            points.forEach { p ->
                tracker.add(
                    timestampMs = p.timestamp,
                    knockRetard = if (p.obdStale) null else p.knockRetard,
                    fill = p.fill,
                    flagged = p.knockFlagged,
                    rpm = p.engineRpm,
                    speedKmh = p.speedKmh,
                    timingDeg = p.ignitionTiming,
                    coolantC = p.coolantTempC,
                    iatC = p.intakeAirTempC
                )
            }
            tracker.finish()
            return tracker.snapshot() to tracker.truncated
        }

        fun fromJsonString(jsonStr: String): TripSession? {
            return try {
                val obj = JSONObject(jsonStr)
                val id = obj.optString("id", java.util.UUID.randomUUID().toString())
                val title = obj.optString("title", "Trip")
                val startTime = obj.optLong("startTime", System.currentTimeMillis())
                val endTime = if (obj.has("endTime")) obj.getLong("endTime") else null
                val distanceKm = obj.optDouble("distanceKm", 0.0).toFloat()
                val fuelConsumedLiters = obj.optDouble("fuelConsumedLiters", 0.0).toFloat()
                val idleTimeSeconds = obj.optLong("idleTimeSeconds", 0L)
                val idleFuelLiters = obj.optDouble("idleFuelLiters", 0.0).toFloat()
                val dfcoTimeSeconds = obj.optLong("dfcoTimeSeconds", 0L)
                val maxSpeedKmh = obj.optDouble("maxSpeedKmh", 0.0).toFloat()
                val ecoScore = obj.optInt("ecoScore", 85)
                val isManual = obj.optBoolean("isManualTrip", false)
                val gpsDistanceKm = obj.optDouble("gpsDistanceKm", 0.0).toFloat()
                val elevationGain = if (obj.has("elevationGainMeters")) obj.getDouble("elevationGainMeters").toFloat() else null
                val pointsTruncated = obj.optBoolean("pointsTruncated", false)

                val unsuppList = mutableListOf<String>()
                val unsuppArr = obj.optJSONArray("unsupportedPids")
                if (unsuppArr != null) {
                    for (i in 0 until unsuppArr.length()) {
                        unsuppList.add(unsuppArr.getString(i))
                    }
                }

                val pts = mutableListOf<TripPoint>()
                val ptsArr = obj.optJSONArray("points")
                if (ptsArr != null) {
                    for (i in 0 until ptsArr.length()) {
                        val pObj = ptsArr.getJSONObject(i)
                        val lat = if (pObj.has("lat")) pObj.getDouble("lat") else null
                        val lon = if (pObj.has("lon")) pObj.getDouble("lon") else null
                        val alt = if (pObj.has("alt")) pObj.getDouble("alt") else null
                        val acc = pObj.optDouble("acc", 0.0).toFloat()
                        val slp = pObj.optDouble("slp", 0.0).toFloat()
                        val throttle = when {
                            pObj.has("rthr") -> pObj.getDouble("rthr").toFloat()
                            pObj.has("thr") -> pObj.getDouble("thr").toFloat()
                            else -> null
                        }
                        val instantL100 = if (pObj.has("l100")) {
                            EconomyFormat.parseCsv(pObj.opt("l100")?.toString()) ?: 0f
                        } else {
                            val instantMpg = pObj.optDouble("mpg", 0.0).toFloat()
                            if (instantMpg > 0.1f) 235.214583f / instantMpg else 0f
                        }
                        pts.add(
                            TripPoint(
                                timestamp = pObj.optLong("t", 0L),
                                latitude = lat,
                                longitude = lon,
                                altitudeMeters = alt,
                                speedKmh = pObj.optDouble("spd", 0.0).toFloat(),
                                accelerationG = acc,
                                slopePercent = slp,
                                instantLPer100Km = instantL100,
                                fuelFlowLitersPerHour = pObj.nullableFloat("flow"),
                                engineRpm = pObj.nullableFloat("rpm"),
                                engineLoad = pObj.nullableFloat("load"),
                                relativeThrottlePercent = throttle,
                                isDfcoActive = pObj.optBoolean("dfco", false),
                                ignitionTiming = pObj.nullableFloat("ign"),
                                coolantTempC = pObj.nullableFloat("ect"),
                                intakeAirTempC = pObj.nullableFloat("iat"),
                                shortTermFuelTrim = pObj.nullableFloat("stft"),
                                longTermFuelTrim = pObj.nullableFloat("ltft"),
                                commandedLambda = pObj.nullableFloat("clam"),
                                measuredLambda = pObj.nullableFloat("mlam"),
                                mafGPerSec = pObj.nullableFloat("maf"),
                                intakeMapKpa = pObj.nullableFloat("map"),
                                fuelRailPressureActualBar = pObj.nullableFloat("frp_act"),
                                knockRetard = pObj.nullableFloat("kr"),
                                isLugging = pObj.optBoolean("lug", false),
                                isAboutToLug = pObj.optBoolean("atl", false),
                                altitudeEllipsoidMeters = if (pObj.has("altE")) pObj.getDouble("altE") else null,
                                verticalAccuracyMeters = if (pObj.has("vacc")) pObj.getDouble("vacc").toFloat() else null,
                                obdAgeMs = if (pObj.has("obdAge")) pObj.getLong("obdAge") else null,
                                gpsAgeMs = if (pObj.has("gpsAge")) pObj.getLong("gpsAge") else null,
                                obdStale = pObj.optBoolean("stale", false),
                                fill = if (pObj.has("fill")) pObj.getDouble("fill").toFloat() else null,
                                fillSource = if (pObj.has("fillSrc")) pObj.getString("fillSrc") else null,
                                absoluteLoadPercent = if (pObj.has("absLoad")) pObj.getDouble("absLoad").toFloat() else null,
                                baroKpa = if (pObj.has("baro")) pObj.getDouble("baro").toFloat() else null,
                                pedalPercent = if (pObj.has("pedal")) pObj.getDouble("pedal").toFloat() else null,
                                knockFlagged = pObj.optBoolean("knockFlag", false),
                                fuelSystemStatus = pObj.nullableFloat("fss"),
                                controlModuleVoltage = pObj.nullableFloat("volt"),
                                fuelLevelPercent = pObj.nullableFloat("fuel_lvl"),
                                ambientAirTempC = pObj.nullableFloat("amb"),
                                catalystTempC = pObj.nullableFloat("cat"),
                                evapPurgePercent = pObj.nullableFloat("purge"),
                                evapVaporPressurePa = pObj.nullableFloat("evap_pa"),
                                motionSlopePercent = pObj.nullableFloat("mslp"),
                                motion = pObj.motionOrNull()
                            )
                        )
                    }
                }

                val snapshots = parseMisfireSnapshots(obj)
                val misfireSupported = if (obj.has("misfireSupported")) obj.getBoolean("misfireSupported") else null

                // Files written before episodes existed have no "knockEpisodes" key: rebuild
                // them from the 1 Hz points so the detail/trips screens still show amounts.
                val knockArray = obj.optJSONArray("knockEpisodes")
                val knockEpisodes: List<KnockEpisode>
                val knockTruncated: Boolean
                if (knockArray != null) {
                    knockEpisodes = parseKnockEpisodes(knockArray)
                    knockTruncated = obj.optBoolean("knockEpisodesTruncated", false)
                } else if (pts.isNotEmpty()) {
                    val derived = deriveKnockEpisodes(pts)
                    knockEpisodes = derived.first
                    knockTruncated = derived.second
                } else {
                    knockEpisodes = emptyList()
                    knockTruncated = false
                }

                TripSession(
                    id = id,
                    title = title,
                    startTime = startTime,
                    endTime = endTime,
                    distanceKm = distanceKm,
                    fuelConsumedLiters = fuelConsumedLiters,
                    idleTimeSeconds = idleTimeSeconds,
                    idleFuelLiters = idleFuelLiters,
                    dfcoTimeSeconds = dfcoTimeSeconds,
                    maxSpeedKmh = maxSpeedKmh,
                    ecoScore = ecoScore,
                    unsupportedPids = unsuppList,
                    points = pts,
                    isManualTrip = isManual,
                    gpsDistanceKm = gpsDistanceKm,
                    elevationGainMeters = elevationGain,
                    pointsTruncated = pointsTruncated,
                    fuelKnownDistanceKm = if (obj.has("fuelKnownDistanceKm")) obj.getDouble("fuelKnownDistanceKm").toFloat() else null,
                    tireCorrection = obj.optDouble("tireCorrection", 1.0).toFloat(),
                    tireLabel = if (obj.has("tireLabel")) obj.getString("tireLabel") else null,
                    speedCheckRatio = if (obj.has("speedCheckRatio")) obj.getDouble("speedCheckRatio").toFloat() else null,
                    speedCheckSamples = obj.optInt("speedCheckSamples", 0),
                    // Absent in files written before the summary sidecars existed.
                    storedPointCount = if (obj.has("pointCount")) obj.getInt("pointCount") else null,
                    storedGeoPointCount = if (obj.has("geoPointCount")) obj.getInt("geoPointCount") else null,
                    storedKnockEventCount = if (obj.has("knockEventCount")) obj.getInt("knockEventCount") else null,
                    storedObdLostPointCount = if (obj.has("obdLostPointCount")) obj.getInt("obdLostPointCount") else null,
                    knockEpisodes = knockEpisodes,
                    knockEpisodesTruncated = knockTruncated,
                    misfireSnapshots = snapshots,
                    misfireSupported = misfireSupported,
                    ecuStatus = parseEcuStatus(obj),
                    mode06Monitors = parseMode06Monitors(obj),
                    weather = WeatherBrief.fromJson(obj.optJSONObject("weather"))
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

/** A numeric field that was omitted (or explicitly null) parses as null, never as a fake zero. */
private fun JSONObject.nullableFloat(key: String): Float? =
    if (has(key) && !isNull(key)) getDouble(key).toFloat() else null

/**
 * The "imu" array written by the JSON writer: duration plus accelerometer and
 * gyroscope averages. A missing, short or malformed array is null, never a
 * reason to lose the whole point.
 */
private fun JSONObject.motionOrNull(): MotionFrame? {
    val imu = optJSONArray("imu") ?: return null
    if (imu.length() < 7) return null
    return try {
        MotionFrame(
            durationMs = imu.getLong(0),
            ax = imu.getDouble(1).toFloat(),
            ay = imu.getDouble(2).toFloat(),
            az = imu.getDouble(3).toFloat(),
            gx = imu.getDouble(4).toFloat(),
            gy = imu.getDouble(5).toFloat(),
            gz = imu.getDouble(6).toFloat()
        )
    } catch (_: Exception) {
        null
    }
}
