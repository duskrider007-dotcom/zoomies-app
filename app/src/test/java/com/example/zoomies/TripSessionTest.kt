package com.example.zoomies

import com.example.zoomies.data.diagnostics.CylinderMisfireSummary
import com.example.zoomies.data.hypermiling.LuggingState
import com.example.zoomies.data.hypermiling.MazdaGearEstimator
import com.example.zoomies.data.model.FuelType
import com.example.zoomies.data.model.EcuStatusSnapshot
import com.example.zoomies.data.model.KnockEpisode
import com.example.zoomies.data.model.MisfireSnapshot
import com.example.zoomies.data.model.Mode06MonitorRecord
import com.example.zoomies.data.model.ObdPid
import com.example.zoomies.data.model.ReadinessMonitor
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.model.VehicleProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripSessionTest {

    @Test
    fun testGpsPointsAndJsonRoundTrip() {
        val p1 = TripPoint(
            timestamp = 1000L,
            latitude = 45.4215,
            longitude = -75.6972,
            altitudeMeters = 105.5,
            speedKmh = 60f,
            accelerationG = 0.25f,
            slopePercent = 2.1f,
            instantLPer100Km = 5.2f,
            fuelFlowLitersPerHour = 3.12f,
            engineRpm = 1800f,
            engineLoad = 42f,
            relativeThrottlePercent = 20f,
            isDfcoActive = false,
            ignitionTiming = 20.0f,
            coolantTempC = 88f,
            intakeAirTempC = 22f,
            shortTermFuelTrim = 1.5f,
            longTermFuelTrim = -2.0f,
            commandedLambda = 1.0f,
            measuredLambda = 0.99f,
            mafGPerSec = 14.5f,
            intakeMapKpa = 45f,
            fuelRailPressureActualBar = 120.5f,
            isLugging = true,
            isAboutToLug = false
        )

        val p2 = TripPoint(
            timestamp = 2000L,
            latitude = 45.4230,
            longitude = -75.6980,
            altitudeMeters = 106.8,
            speedKmh = 70f,
            accelerationG = -0.15f,
            slopePercent = 1.8f,
            instantLPer100Km = 0.0f,
            fuelFlowLitersPerHour = 0.0f,
            engineRpm = 2000f,
            engineLoad = 10f,
            relativeThrottlePercent = 0f,
            isDfcoActive = true,
            ignitionTiming = 18.0f,
            coolantTempC = 89f,
            intakeAirTempC = 23f,
            shortTermFuelTrim = 0.0f,
            longTermFuelTrim = -2.0f,
            commandedLambda = 1.0f,
            measuredLambda = 1.02f,
            mafGPerSec = 4.2f,
            intakeMapKpa = 28f,
            fuelRailPressureActualBar = 45.0f,
            isLugging = false,
            isAboutToLug = true
        )

        val session = TripSession(
            id = "test-trip-123",
            title = "Mazda 3 Commute Test",
            startTime = 1000L,
            endTime = 3000L,
            distanceKm = 15.5f,
            fuelConsumedLiters = 0.85f,
            dfcoTimeSeconds = 45L,
            ecoScore = 88,
            unsupportedPids = listOf("015B (Hybrid Battery)", "015C (Engine Oil Temp)"),
            points = listOf(p1, p2),
            isManualTrip = true
        )

        assertTrue("Session must have GPS route with >= 2 points", session.hasGpsRoute)
        assertEquals(2, session.geoPoints.size)

        // Test JSON round trip
        val json = session.toJsonString()
        val parsed = TripSession.fromJsonString(json)

        assertNotNull("Deserialized session must not be null", parsed)
        assertEquals("test-trip-123", parsed!!.id)
        assertEquals("Mazda 3 Commute Test", parsed.title)
        assertEquals(15.5f, parsed.distanceKm, 0.01f)
        assertEquals(2, parsed.points.size)
        assertEquals(45.4215, parsed.points[0].latitude!!, 0.0001)
        assertEquals(-75.6972, parsed.points[0].longitude!!, 0.0001)
        assertEquals(105.5, parsed.points[0].altitudeMeters!!, 0.01)
        assertEquals(0.25f, parsed.points[0].accelerationG, 0.001f)
        assertEquals(2.1f, parsed.points[0].slopePercent, 0.01f)
        assertEquals(20f, parsed.points[0].relativeThrottlePercent!!, 0.01f)
        assertEquals(5.2f, parsed.points[0].instantLPer100Km, 0.01f)
        assertTrue(parsed.points[1].isDfcoActive)
        assertEquals(20.0f, parsed.points[0].ignitionTiming!!, 0.01f)
        assertEquals(88f, parsed.points[0].coolantTempC!!, 0.01f)
        assertEquals(1.5f, parsed.points[0].shortTermFuelTrim!!, 0.01f)
        assertEquals(120.5f, parsed.points[0].fuelRailPressureActualBar!!, 0.01f)
        assertTrue(parsed.points[0].isLugging)
        assertFalse(parsed.points[0].isAboutToLug)
        assertEquals(18.0f, parsed.points[1].ignitionTiming!!, 0.01f)
        assertFalse(parsed.points[1].isLugging)
        assertTrue(parsed.points[1].isAboutToLug)
        assertEquals(88, parsed.ecoScore)
        assertTrue(parsed.isManualTrip)
        assertEquals(2, parsed.unsupportedPids.size)
        assertEquals("015B (Hybrid Battery)", parsed.unsupportedPids[0])
    }

    @Test
    fun testCsvStringContainsAllRealParameters() {
        val p = TripPoint(
            timestamp = 1000L,
            latitude = 45.4215,
            longitude = -75.6972,
            altitudeMeters = 105.5,
            speedKmh = 60f,
            accelerationG = 0.125f,
            slopePercent = 2.5f,
            instantLPer100Km = 5.2f,
            fuelFlowLitersPerHour = 3.12f,
            engineRpm = 1800f,
            engineLoad = 42f,
            relativeThrottlePercent = 20f,
            isDfcoActive = false,
            ignitionTiming = 21.5f,
            knockRetard = -0.5f,
            coolantTempC = 88f,
            intakeAirTempC = 25f,
            shortTermFuelTrim = 1.2f,
            longTermFuelTrim = -1.5f,
            commandedLambda = 1.0f,
            measuredLambda = 0.98f,
            mafGPerSec = 15.2f,
            intakeMapKpa = 55f,
            fuelRailPressureActualBar = 135.0f,
            isLugging = false,
            isAboutToLug = false
        )
        val session = TripSession(points = listOf(p))
        val csv = session.toCsvString()

        assertFalse("CSV must NOT contain Instant_MPG column", csv.contains("Instant_MPG"))
        assertFalse("CSV must NOT contain standalone Throttle_pct header", csv.contains(",Throttle_pct,"))
        assertTrue("CSV must contain Relative_Throttle_pct header", csv.contains("Relative_Throttle_pct"))
        assertTrue("CSV must contain Acceleration_g header", csv.contains("Acceleration_g"))
        assertTrue("CSV must contain Altitude_MSL_m header", csv.contains("Altitude_MSL_m"))
        assertTrue("CSV must contain Slope_pct header", csv.contains("Slope_pct"))
        assertTrue("CSV must contain Instant_L_100km column", csv.contains("Instant_L_100km"))
        assertTrue("CSV must include Latitude and Longitude headers", csv.contains("Latitude,Longitude"))
        assertTrue("CSV must contain Knock_Retard_deg header", csv.contains("Knock_Retard_deg"))
        assertTrue("CSV must contain Coolant_Temp_C header", csv.contains("Coolant_Temp_C"))
        assertTrue("CSV must contain IAT_C header", csv.contains("IAT_C"))
        assertTrue("CSV must contain STFT_pct header", csv.contains("STFT_pct"))
        assertTrue("CSV must contain LTFT_pct header", csv.contains("LTFT_pct"))
        assertTrue("CSV must contain Commanded_Lambda header", csv.contains("Commanded_Lambda"))
        assertTrue("CSV must contain Commanded_AFR header", csv.contains("Commanded_AFR"))
        assertTrue("CSV must contain Measured_Lambda header", csv.contains("Measured_Lambda"))
        assertTrue("CSV must contain Measured_AFR header", csv.contains("Measured_AFR"))
        assertTrue("CSV must contain MAF_gps header", csv.contains("MAF_gps"))
        assertTrue("CSV must contain MAP_kpa header", csv.contains("MAP_kpa"))
        assertTrue("CSV must contain Rail_Pressure_Actual_bar header", csv.contains("Rail_Pressure_Actual_bar"))
        assertTrue("CSV must contain Rail_Pressure_Actual_psi header", csv.contains("Rail_Pressure_Actual_psi"))
        assertTrue("CSV must contain Lugging_State header", csv.contains("Lugging_State"))

        // Verify CSV row contains real parameters in correct order
        assertTrue(
            "CSV row must contain real parameters",
            csv.contains(",105.50,2.50,60.0,0.125,5.2,") &&
                csv.contains(",21.5,-0.5,88.0,25.0,1.2,-1.5,1.0,14.7,0.98,") &&
                csv.contains(",15.2,55.0,135.0,") &&
                csv.contains(",NORMAL")
        )
    }

    @Test
    fun testLuggingDetectionState() {
        val detector = com.example.zoomies.data.hypermiling.LuggingDetector()
        val estimator = MazdaGearEstimator()
        val profile = VehicleProfile(
            name = "2012 Mazda 3 GS-SKY (2.0L 6MT)",
            fuelType = FuelType.GASOLINE,
            engineDisplacementLiters = 2.0f,
            tireSets = listOf(com.example.zoomies.data.model.TireSize.MAZDA3_STOCK)
        )

        // fill = cylinder fill fraction (absolute load or MAP ÷ baro)
        fun sustained(speed: Float, rpm: Float, fill: Float): LuggingState {
            detector.reset()
            val gear = estimator.estimateGear(speed, rpm, fill * 100f, profile).gear
            var state = LuggingState.NONE
            for (t in 0L..4000L step 250L) {
                state = detector.update(t, gear, t, rpm, fill, false, true, 0f, profile).state
            }
            return state
        }

        // 1. Normal driving in 4th gear (70 km/h, 2330 RPM, 40% fill)
        assertEquals(LuggingState.NONE, sustained(70f, 2330f, 0.40f))

        // 2. Light cruise at 1650 RPM / 52% fill: normal for a SkyActiv-G, must not warn
        assertEquals(LuggingState.NONE, sustained(50f, 1650f, 0.52f))

        // 3. Moderate fill at low RPM (1350 RPM, 70%) is fine: below the 90% about-to-lug level
        assertEquals(LuggingState.NONE, sustained(40f, 1350f, 0.70f))

        // 4. Sustained 6th gear, ~1200 RPM, manifold near atmospheric (95% fill): lugging
        assertEquals(LuggingState.LUGGING, sustained(55f, 1200f, 0.95f))
    }

    @Test
    fun testMisfireSnapshotsAndKnockEpisodesJsonRoundTrip() {
        val snapshot = MisfireSnapshot(
            timestampMs = 1_500L,
            cylinders = listOf(
                CylinderMisfireSummary(cylinder = 1, currentCycleCount = 0, historyCount = 2),
                CylinderMisfireSummary(
                    cylinder = 2,
                    currentCycleCount = 30,
                    currentCycleLimit = 25,
                    historyCount = 112,
                    historyLimit = 100,
                    passed = false
                )
            ),
            allCylindersCurrentCycle = 30
        )
        val episode = KnockEpisode(
            startMs = 1_000L,
            endMs = 2_500L,
            peakRetardDeg = 3.2f,
            avgRetardDeg = 2.1f,
            flagged = true,
            maxFill = 0.9f,
            rpmAtPeak = 3_000f,
            speedAtPeakKmh = 80f,
            timingAtPeakDeg = 15f,
            coolantC = 90f,
            iatC = 25f,
            hardPull = true,
            sampleCount = 4
        )
        val session = TripSession(
            id = "misfire-trip",
            points = listOf(
                TripPoint(timestamp = 1_000L, speedKmh = 60f, engineRpm = 2_000f, engineLoad = 30f, isDfcoActive = false)
            ),
            misfireSnapshots = listOf(snapshot),
            misfireSupported = true,
            knockEpisodes = listOf(episode),
            knockEpisodesTruncated = false
        )

        val parsed = TripSession.fromJsonString(session.toJsonString())!!
        assertEquals(1, parsed.misfireSnapshots.size)
        assertEquals(30, parsed.misfireSnapshots[0].allCylindersCurrentCycle)
        assertEquals(2, parsed.misfireSnapshots[0].cylinders.size)
        assertEquals(112, parsed.misfireSnapshots[0].cylinder(2)!!.historyCount)
        assertTrue(parsed.misfireSupported == true)
        assertEquals(1, parsed.knockEpisodes.size)
        assertEquals(3.2f, parsed.knockEpisodes[0].peakRetardDeg, 0.001f)
        assertTrue(parsed.knockEpisodes[0].flagged)
        assertTrue(parsed.knockEpisodes[0].hardPull)

        // The summary sidecar carries both lists, so the trip list needs no point log.
        val summary = TripSession.fromJsonString(session.toSummaryJsonString())!!
        assertTrue(summary.points.isEmpty())
        assertEquals(1, summary.misfireSnapshots.size)
        assertEquals(1, summary.knockEpisodes.size)
        assertEquals(2, summary.misfireChanges().size)
    }

    @Test
    fun testLegacyJsonWithoutEpisodesDerivesThemFromPoints() {
        val legacy = """
            {"id":"legacy","title":"Old trip","startTime":1000,"endTime":3000,
             "points":[
               {"t":1000,"spd":50,"rpm":2000,"load":30,"dfco":false,"kr":-2.0,"fill":0.9},
               {"t":2000,"spd":55,"rpm":2100,"load":31,"dfco":false,"kr":-1.0,"fill":0.9,"knockFlag":true},
               {"t":3000,"spd":60,"rpm":2200,"load":32,"dfco":false,"kr":0.0,"fill":0.9}
             ]}
        """.trimIndent()

        val parsed = TripSession.fromJsonString(legacy)!!
        assertTrue("No reads key in old files", parsed.misfireSnapshots.isEmpty())
        assertNull(parsed.misfireSupported)

        val episode = parsed.knockEpisodes.single()
        assertEquals(1_000L, episode.startMs)
        assertEquals(3_000L, episode.endMs)
        assertEquals(2.0f, episode.peakRetardDeg, 0.001f)
        assertTrue(episode.flagged)
        assertTrue("Derived from the point log", episode.derivedFromPoints)
    }

    @Test
    fun testCsvPutsMisfireReadOnTheFirstPointAtOrAfterTheRead() {
        val p1 = TripPoint(timestamp = 1_000L, speedKmh = 50f, engineRpm = 1_500f, engineLoad = 30f, isDfcoActive = false)
        val p2 = TripPoint(timestamp = 2_000L, speedKmh = 55f, engineRpm = 1_600f, engineLoad = 31f, isDfcoActive = false)
        val session = TripSession(
            points = listOf(p1, p2),
            misfireSnapshots = listOf(
                MisfireSnapshot(
                    timestampMs = 1_500L,
                    cylinders = listOf(
                        CylinderMisfireSummary(cylinder = 1, currentCycleCount = 0),
                        CylinderMisfireSummary(cylinder = 2, currentCycleCount = 30)
                    ),
                    allCylindersCurrentCycle = 30
                )
            )
        )

        val lines = session.toCsvString().trim().lines()
        assertEquals(3, lines.size) // header + 2 points
        assertFalse("The read happened after this point", lines[1].contains("MISFIRE_READ"))
        assertTrue(
            "The first point at or after the read carries the token",
            lines[2].contains("MISFIRE_READ c1=0 c2=30 c3=— c4=— all=30")
        )
        assertFalse("No commas inside the event token", lines[2].contains("MISFIRE_READ c1=0,"))
    }

    @Test
    fun missingPidValuesRoundTripAsNullAndAreOmittedFromJson() {
        val point = TripPoint(
            timestamp = 1_000L,
            speedKmh = 50f,
            engineRpm = null,
            engineLoad = null,
            isDfcoActive = false
        )
        val json = TripSession(id = "nulls", points = listOf(point)).toJsonString()

        assertFalse("a missing rpm must not be written as 0", json.contains("\"rpm\""))
        assertFalse("a missing coolant value must not be written", json.contains("\"ect\""))
        assertFalse("a missing knock value must not be written", json.contains("\"kr\""))

        val parsed = TripSession.fromJsonString(json)!!
        assertNull(parsed.points[0].engineRpm)
        assertNull(parsed.points[0].engineLoad)
        assertNull(parsed.points[0].coolantTempC)
        assertNull(parsed.points[0].knockRetard)
        assertNull(parsed.points[0].commandedLambda)
    }

    @Test
    fun oldFilesThatWroteEveryKeyKeepTheirStoredZeros() {
        // Old files always wrote every key; their zeros stay zeros (do not guess them away).
        val legacy = """
            {"id":"old","title":"Old","startTime":1000,"endTime":2000,
             "points":[{"t":1000,"spd":50,"rpm":0,"load":0,"dfco":false,
                        "ect":0,"iat":0,"stft":0,"ltft":0,"clam":1,"mlam":1,
                        "maf":0,"map":0,"frp_act":0,"kr":0}]}
        """.trimIndent()
        val parsed = TripSession.fromJsonString(legacy)!!
        val p = parsed.points.single()
        assertEquals(0f, p.engineRpm!!, 0.001f)
        assertEquals(0f, p.coolantTempC!!, 0.001f)
        assertEquals(1f, p.commandedLambda!!, 0.001f)
        assertEquals(0f, p.knockRetard!!, 0.001f)
    }

    @Test
    fun missingPidValuesAreBlankCsvCellsNotZeros() {
        val point = TripPoint(
            timestamp = 1_000L,
            speedKmh = 50f,
            engineRpm = null,
            engineLoad = null,
            isDfcoActive = false
        )
        val lines = TripSession(points = listOf(point)).toCsvString().trim().lines()
        val header = lines[0].split(",")
        val row = lines[1].split(",")
        fun cell(name: String) = row[header.indexOf(name)]

        assertEquals("", cell("RPM"))
        assertEquals("", cell("Engine_Load"))
        assertEquals("", cell("Coolant_Temp_C"))
        assertEquals("", cell("IAT_C"))
        assertEquals("", cell("Knock_Retard_deg"))
        assertEquals("", cell("Commanded_Lambda"))
        // The non-null speed-derived columns are still present.
        assertEquals("50.0", cell("Speed_kmh"))
    }

    @Test
    fun flaggedCountComesFromEpisodesNotPointFlagTransitions() {
        // The 1 Hz points show three flag transitions (18-like case in miniature) ...
        val points = (0 until 7).map { i ->
            TripPoint(
                timestamp = 1_000L + i * 1_000L,
                speedKmh = 50f,
                engineRpm = 2_000f,
                engineLoad = 30f,
                isDfcoActive = false,
                knockFlagged = i in 1..2 || i in 4..4 || i in 6..6
            )
        }
        val episodes = listOf(
            KnockEpisode(
                startMs = 1_000L, endMs = 3_000L, peakRetardDeg = 2f, avgRetardDeg = 1f,
                flagged = true, maxFill = null, rpmAtPeak = null, speedAtPeakKmh = null,
                timingAtPeakDeg = null, coolantC = null, iatC = null
            ),
            KnockEpisode(
                startMs = 4_000L, endMs = 5_000L, peakRetardDeg = 1f, avgRetardDeg = 1f,
                flagged = false, maxFill = null, rpmAtPeak = null, speedAtPeakKmh = null,
                timingAtPeakDeg = null, coolantC = null, iatC = null
            ),
            KnockEpisode(
                startMs = 6_000L, endMs = 7_000L, peakRetardDeg = 1f, avgRetardDeg = 1f,
                flagged = false, maxFill = null, rpmAtPeak = null, speedAtPeakKmh = null,
                timingAtPeakDeg = null, coolantC = null, iatC = null
            )
        )
        val withEpisodes = TripSession(id = "ep", points = points, knockEpisodes = episodes)
        assertEquals("flagged episodes are the source of truth", 1, withEpisodes.knockEventCount)

        // No episode list at all: fall back to the point-transition count.
        val fallback = TripSession(id = "fallback", points = points)
        assertEquals(3, fallback.knockEventCount)
    }

    @Test
    fun extraPolledPidsEcuStatusAndDailyMode06RoundTripInTheSidecar() {
        val point = TripPoint(
            timestamp = 1_000L,
            speedKmh = 50f,
            engineRpm = 1_500f,
            engineLoad = 30f,
            isDfcoActive = false,
            fuelSystemStatus = 2f,
            controlModuleVoltage = 14.2f,
            fuelLevelPercent = 55f,
            ambientAirTempC = 12f,
            catalystTempC = 430f,
            evapPurgePercent = 18f,
            evapVaporPressurePa = -25f
        )
        val ecuStatus = EcuStatusSnapshot(
            timestampMs = 2_000L,
            engineRunTimeSeconds = 120L,
            warmUpsSinceCodesCleared = 7,
            kmSinceCodesCleared = 320,
            minutesSinceCodesCleared = 500,
            kmWithMilOn = 40,
            minutesWithMilOn = 25,
            milOn = false,
            dtcCount = 0,
            readinessMonitors = listOf(
                ReadinessMonitor("Fuel System Monitor", isAvailable = true, isComplete = true),
                ReadinessMonitor("Oxygen Sensor", isAvailable = true, isComplete = false)
            )
        )
        val mode06 = Mode06MonitorRecord(
            mid = "$21", tid = "$01", name = "Catalyst Monitor Bank 1",
            value = 0.72f, minLimit = 0f, maxLimit = 1f, unit = "ratio", passed = true
        )
        val session = TripSession(
            id = "extra",
            points = listOf(point),
            ecuStatus = listOf(ecuStatus),
            mode06Monitors = listOf(mode06)
        )

        val parsed = TripSession.fromJsonString(session.toJsonString())!!
        val p = parsed.points.single()
        assertEquals(2f, p.fuelSystemStatus!!, 0.001f)
        assertEquals(14.2f, p.controlModuleVoltage!!, 0.001f)
        assertEquals(55f, p.fuelLevelPercent!!, 0.001f)
        assertEquals(12f, p.ambientAirTempC!!, 0.001f)
        assertEquals(430f, p.catalystTempC!!, 0.001f)
        assertEquals(18f, p.evapPurgePercent!!, 0.001f)
        assertEquals(-25f, p.evapVaporPressurePa!!, 0.001f)

        val status = parsed.ecuStatus.single()
        assertEquals(120L, status.engineRunTimeSeconds)
        assertEquals(7, status.warmUpsSinceCodesCleared)
        assertEquals(320, status.kmSinceCodesCleared)
        assertFalse(status.milOn!!)
        assertEquals(2, status.readinessMonitors.size)
        assertFalse(status.readinessMonitors[1].isComplete)
        assertEquals(1, parsed.mode06Monitors.size)
        assertEquals(0.72f, parsed.mode06Monitors[0].value, 0.001f)

        // Both live in the point-free summary sidecar too.
        val summary = TripSession.fromJsonString(session.toSummaryJsonString())!!
        assertTrue(summary.points.isEmpty())
        assertEquals(1, summary.ecuStatus.size)
        assertEquals(1, summary.mode06Monitors.size)
    }

    @Test
    fun testObdPidDecoders() {
        // Test Relative Throttle Position (0145): bytes[0] * 100 / 255
        val halfThrottleBytes = listOf(128)
        assertEquals(128 * 100f / 255f, ObdPid.RELATIVE_THROTTLE_POS.parseResponse(halfThrottleBytes)!!, 0.01f)

        // Test Commanded Lambda (0144): ratio = (A*256+B)/32768
        // 32768 = 0x8000 -> lambda = 1.0
        val lambdaBytes = listOf(0x80, 0x00)
        assertEquals(1.0f, ObdPid.COMMANDED_LAMBDA.parseResponse(lambdaBytes)!!, 0.001f)

        // Test Measured Lambda (0124): ratio = (A*256+B)/32768
        assertEquals(1.0f, ObdPid.MEASURED_LAMBDA.parseResponse(lambdaBytes)!!, 0.001f)

        // Test DI Fuel Rail Pressure (0123): ((A*256+B)*10)/100 = Bar
        // For 150 Bar = 15,000 kPa -> (A*256+B) = 1500 = 0x05DC
        val frpBytes = listOf(0x05, 0xDC)
        assertEquals(150.0f, ObdPid.FUEL_RAIL_PRESSURE_DIRECT.parseResponse(frpBytes)!!, 0.01f)

        // EVAP commanded purge (012E): A × 100 / 255.
        assertEquals(100f, ObdPid.EVAP_PURGE.parseResponse(listOf(255))!!, 0.01f)
        // EVAP vapour pressure (0132): signed 16-bit / 4 Pa. 0xFF9C = -100 -> -25 Pa.
        assertEquals(-25f, ObdPid.EVAP_VAPOR_PRESSURE.parseResponse(listOf(0xFF, 0x9C))!!, 0.01f)
    }
}
