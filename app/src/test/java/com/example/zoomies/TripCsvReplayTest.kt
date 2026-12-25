package com.example.zoomies

import com.example.zoomies.data.hypermiling.HypermilingCalculator
import com.example.zoomies.data.hypermiling.LuggingState
import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripMath
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.model.TireSize
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.model.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Replays an exported trip (app/src/test/resources/zoomies_trip.csv; engine data is real, its
 * coordinates and dates are made up) through the
 * recorder, calculator, lugging detector and knock leeway. Skipped when the file is absent.
 *
 * The trip has two legs:
 * - Leg 1 (~27.6 min): live OBD.
 * - Leg 2 (~22.5 min): the engine was switched off at a stop and OBD never
 *   came back. The old app kept writing RPM 689.25 with GPS speed; those rows are replayed
 *   here as GPS-only samples, as the fixed app records them.
 *
 * The CSV speed column is the raw OBD speed, which assumes the factory 205/55R16 tire.
 * The car runs 215/60R16 (×1.0514), which is why OBD read about 5% below GPS.
 */
class TripCsvReplayTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private data class Row(val cols: Map<String, String>) {
        fun f(name: String): Float? = cols[name]?.toFloatOrNull()
        fun d(name: String): Double? = cols[name]?.toDoubleOrNull()
        fun l(name: String): Long? = cols[name]?.toLongOrNull()
    }

    private fun loadRows(): List<Row>? {
        val stream = javaClass.classLoader?.getResourceAsStream("zoomies_trip.csv") ?: return null
        val lines = stream.bufferedReader().readLines().filter { it.isNotBlank() }
        val header = lines.first().split(",")
        return lines.drop(1).map { line ->
            val parts = line.split(",")
            Row(header.indices.associate { i -> header[i] to (parts.getOrNull(i) ?: "") })
        }
    }

    /** Index of the first row of the final frozen-RPM run (the old app's stale tail), or rows.size. */
    private fun obdEndIndex(rows: List<Row>): Int {
        var start = rows.size - 1
        while (start > 0 && rows[start - 1].cols["RPM"] == rows.last().cols["RPM"]) start--
        return if (rows.size - start >= 60) start else rows.size
    }

    private class Result(
        val trip: TripSession,
        val luggingEvents: Int,
        val flaggedKnockEpisodes: Int,
        val rawKnockRows: Int,
        val elevationGain: Float?
    )

    private fun replay(rows: List<Row>, profile: VehicleProfile): Result {
        val split = obdEndIndex(rows)
        val recorder = TripRecorder(tmp.newFolder(), tmp.newFolder())
        recorder.setTireInfo(profile.totalSpeedCorrection, profile.activeTire.displayName())
        recorder.setKnockThresholds(profile.knockIgnoreDeg, profile.knockHardPullFill)
        val calc = HypermilingCalculator()
        recorder.startTrip()

        var luggingEvents = 0
        var prevLug = false
        var knockEpisodes = 0
        var prevKnock = false
        var rawKnockRows = 0
        val altPoints = mutableListOf<TripPoint>()

        for ((i, r) in rows.withIndex()) {
            val t = r.l("Timestamp") ?: continue
            val rawSpeed = r.f("Speed_kmh") ?: continue
            val lat = r.d("Latitude")
            val lon = r.d("Longitude")

            if (i < split) {
                val speed = rawSpeed * profile.totalSpeedCorrection
                val knock = r.f("Knock_Retard_deg")
                if (knock != null && knock < 0f) rawKnockRows++
                val m = calc.calculate(
                    speedKmh = speed,
                    engineRpm = r.f("RPM") ?: 0f,
                    mafGPerSec = r.f("MAF_gps"),
                    throttlePosition = r.f("Relative_Throttle_pct") ?: 0f,
                    engineLoad = r.f("Engine_Load") ?: 0f,
                    coolantTempC = r.f("Coolant_Temp_C") ?: 85f,
                    mapKpa = r.f("MAP_kpa"),
                    intakeTempC = r.f("IAT_C"),
                    profile = profile,
                    commandedLambda = r.f("Commanded_Lambda"),
                    measuredLambda = r.f("Measured_Lambda"),
                    knockRetard = knock,
                    // Barometric pressure was not logged; the route is near sea level.
                    baroKpa = 101.3f,
                    timestampMs = t
                )
                val lug = m.luggingState == LuggingState.LUGGING
                if (lug && !prevLug) luggingEvents++
                prevLug = lug
                if (m.knock.flagged && !prevKnock) knockEpisodes++
                prevKnock = m.knock.flagged

                recorder.recordSample(
                    TelemetrySample(
                        timestampMs = t,
                        obdSpeedKmh = speed,
                        // Logged fuel flow, so results compare with the app's own totals.
                        fuelFlowLph = r.f("Fuel_Flow_Lh"),
                        rpm = r.f("RPM"),
                        latitude = lat,
                        longitude = lon,
                        horizontalAccuracyM = if (lat != null) 5f else null,
                        knockRetard = knock,
                        knockFlagged = m.knock.flagged,
                        fill = m.fill
                    )
                )
            } else {
                // Engine off: only GPS is live. The logged speed here was the GPS fallback.
                recorder.recordSample(
                    TelemetrySample(
                        timestampMs = t,
                        obdSpeedKmh = null,
                        gpsSpeedKmh = rawSpeed,
                        fuelFlowLph = null,
                        latitude = lat,
                        longitude = lon,
                        horizontalAccuracyM = if (lat != null) 5f else null
                    )
                )
            }

            val alt = r.d("Altitude_MSL_m") ?: r.d("Altitude_GPS_m")
            if (alt != null) {
                altPoints.add(TripPoint(timestamp = t, altitudeMeters = alt, speedKmh = rawSpeed, engineRpm = 0f, engineLoad = 0f, isDfcoActive = false))
            }
        }
        val trip = recorder.finishTrip()!!
        recorder.flushPendingWrites()
        return Result(trip, luggingEvents, knockEpisodes, rawKnockRows, TripMath.elevationGainMeters(altPoints))
    }

    /** Leg 1 is exactly the part with fuel data, so the recorder's fuel-known distance is leg 1. */
    private val Result.leg1DistanceKm: Float get() = trip.economyDistanceKm
    private val Result.leg1FuelL: Float get() = trip.fuelConsumedLiters

    private fun describe(label: String, r: Result) =
        "$label: leg1=${r.leg1DistanceKm} km / ${r.leg1FuelL} L, total=${r.trip.distanceKm} km, " +
            "economyDistance=${r.trip.economyDistanceKm} km, avg=${r.trip.averageLPer100Km} L/100km, " +
            "coverage=${r.trip.fuelCoverage}, lugging=${r.luggingEvents}, knockRows=${r.rawKnockRows}, " +
            "flaggedKnock=${r.flaggedKnockEpisodes}, gain=${r.elevationGain} m, obdLost=${r.trip.obdLostPoints.size}"

    @Test
    fun replayWithFactoryTireMatchesWhatTheAppLogged() {
        val rows = loadRows()
        assumeNotNull(rows)
        val r = replay(rows!!, VehicleProfile(tireSets = listOf(TireSize.MAZDA3_STOCK)))
        println(describe("Factory tire", r))

        assertEquals("Leg 1 distance by raw OBD speed", 26.6f, r.leg1DistanceKm, 0.4f)
        assertEquals("Leg 1 fuel", 1.30f, r.leg1FuelL, 0.05f)
        assertEquals("Total incl. the GPS-only leg matches the app's 43.7 km", 43.7f, r.trip.distanceKm, 0.8f)
        // Economy covers only the kilometres with fuel data, not the GPS-only leg
        // (the old app divided 1.30 L by all 43.7 km and showed ~3 L/100 km).
        assertEquals(1.30f / 26.6f * 100f, r.trip.averageLPer100Km, 0.25f)
        assertEquals(26.6f / 43.7f, r.trip.fuelCoverage, 0.03f)
        assertTrue("Partial coverage must be reported", r.trip.hasPartialFuelCoverage)
        assertEquals("One engine-off stop", 1, r.trip.obdLostPoints.size)
    }

    @Test
    fun replayWithFittedTiresCorrectsDistanceAndExcusesKnock() {
        val rows = loadRows()
        assumeNotNull(rows)
        val profile = VehicleProfile() // 215/60R16 fitted
        assertEquals(1.0514f, profile.tireSpeedCorrection, 0.0005f)
        val r = replay(rows!!, profile)
        println(describe("215/60R16", r))

        assertEquals("Leg 1 distance, tire-corrected", 26.6f * 1.0514f, r.leg1DistanceKm, 0.45f)
        assertEquals("Fuel does not depend on tire size", 1.30f, r.leg1FuelL, 0.05f)
        assertEquals(r.leg1FuelL / r.leg1DistanceKm * 100f, r.trip.averageLPer100Km, 0.01f)
        assertEquals("Both logged lugging events were clutch-in artifacts", 0, r.luggingEvents)
        assertTrue("The log does contain knock retard", r.rawKnockRows > 0)
        assertEquals("All knock was ≤0.5° during hard pulls, inside the leeway", 0, r.flaggedKnockEpisodes)
        assertTrue("The 1 Hz log still produces knock episodes", r.trip.knockEpisodes.isNotEmpty())
        assertEquals(
            "Every derived episode is excused (the raw log has 48 retard rows)",
            0,
            r.trip.knockEpisodes.count { it.flagged }
        )
        // Old CSV: raw ellipsoid altitude, no accuracy data. The route includes a high
        // bridge (~59 m climb), so real gain is well above zero; the old app said +238 m.
        val gain = r.elevationGain!!
        assertTrue("Elevation gain $gain m should include the bridge but not the old +238 m", gain in 55f..200f)
    }
}
