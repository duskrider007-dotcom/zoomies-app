package com.example.zoomies

import com.example.zoomies.data.bluetooth.DeviceKind
import com.example.zoomies.data.bluetooth.DiscoveredBluetoothDevice
import com.example.zoomies.data.bluetooth.PairingFlow
import com.example.zoomies.data.hypermiling.BsfcStatus
import com.example.zoomies.data.hypermiling.EconomyFormat
import com.example.zoomies.data.hypermiling.EngineFill
import com.example.zoomies.data.hypermiling.FillSource
import com.example.zoomies.data.hypermiling.GearDisplay
import com.example.zoomies.data.hypermiling.HypermilingCalculator
import com.example.zoomies.data.hypermiling.KnockMonitor
import com.example.zoomies.data.hypermiling.MazdaGearEstimator
import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.model.TireSize
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.model.VehicleProfile
import com.example.zoomies.data.obd.ConnectionFailure
import com.example.zoomies.data.obd.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CalibrationAndLeewayTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ---------------- ∞ at idle ----------------

    @Test
    fun idleEconomyIsInfinityEverywhere() {
        val inf = Float.POSITIVE_INFINITY
        assertEquals("∞", EconomyFormat.lPer100(inf))
        assertEquals("0.0", EconomyFormat.lPer100(0f))
        assertEquals("--", EconomyFormat.lPer100(0f, zeroText = "--"))
        assertEquals("0.0", EconomyFormat.mpg(inf))
        assertEquals(EconomyFormat.CHART_CAP_L100, EconomyFormat.forChart(inf), 0f)
        assertEquals(6.2f, EconomyFormat.forChart(6.2f), 0f)
        assertEquals("inf", EconomyFormat.csv(inf))
        assertEquals(inf, EconomyFormat.parseCsv("inf"))
        assertEquals(5.5f, EconomyFormat.parseCsv("5.5")!!, 0f)
    }

    @Test
    fun calculatorGivesInfinityOnlyWhenStoppedWithFuelFlowing() {
        val calc = HypermilingCalculator()
        val p = VehicleProfile()
        val idle = calc.calculate(0f, 750f, 2.0f, 0f, 18f, 85f, null, 20f, p)
        assertTrue(idle.instantLPer100Km.isInfinite())
        val engineOff = calc.calculate(0f, 0f, null, 0f, 0f, 20f, null, null, p)
        assertEquals(0f, engineOff.instantLPer100Km, 0f)
        val rolling = calc.calculate(1f, 800f, 2.0f, 0f, 18f, 85f, null, 20f, p)
        assertFalse("1 km/h and up is a real number", rolling.instantLPer100Km.isInfinite())
    }

    @Test
    fun infinityRoundTripsThroughJsonAndCsv() {
        val trip = TripSession(
            points = listOf(
                TripPoint(timestamp = 1L, speedKmh = 0f, instantLPer100Km = Float.POSITIVE_INFINITY, engineRpm = 750f, engineLoad = 20f, isDfcoActive = false, knockFlagged = true, fill = 0.3f, fillSource = "MAP_BARO"),
                TripPoint(timestamp = 2L, speedKmh = 50f, instantLPer100Km = 5f, engineRpm = 1500f, engineLoad = 30f, isDfcoActive = false)
            )
        )
        val back = TripSession.fromJsonString(trip.toJsonString())!!
        assertTrue(back.points[0].instantLPer100Km.isInfinite())
        assertTrue(back.points[0].knockFlagged)
        assertEquals("MAP_BARO", back.points[0].fillSource)
        val csv = trip.toCsvString()
        assertTrue(csv.contains(",inf,"))
        // New PID columns are appended after Event, so find Event by header name.
        val header = csv.lines()[0].split(",")
        val eventColumn = header.indexOf("Event")
        assertTrue(eventColumn >= 0)
        assertEquals("KNOCK_START", csv.lines()[1].split(",")[eventColumn])
        assertEquals("KNOCK_END", csv.lines()[2].split(",")[eventColumn])
    }

    // ---------------- Tire size ----------------

    @Test
    fun tireSizesParseAndGiveTheRightCorrection() {
        val stock = TireSize.parse("205/55R16")!!
        val fitted = TireSize.parse("215/60 R16")!!
        assertEquals(1985.2, stock.circumferenceMm, 0.1)
        assertEquals(2087.3, fitted.circumferenceMm, 0.1)
        assertEquals(TireSize(215, 60, 16), TireSize.parse("215/60/16"))
        assertNull(TireSize.parse("215/60"))
        assertNull(TireSize.parse("banana"))
        assertNull("implausible sizes are rejected", TireSize.parse("999/60R16"))

        val p = VehicleProfile() // fitted 215/60R16 on a 205/55R16 car
        assertEquals(1.0514f, p.tireSpeedCorrection, 0.0005f)

        // A set that differs in every dimension (wider, lower, bigger rim) is handled the same way.
        val other = TireSize.parse("225/45R17", "Summer")!!
        val p2 = p.copy(tireSets = p.tireSets + other, activeTireIndex = 1)
        assertEquals(other.circumferenceMm / stock.circumferenceMm, p2.tireSpeedCorrection.toDouble(), 0.0005)
        assertEquals("Summer · 225/45R17", other.displayName())
        assertEquals(other, TireSize.decode(other.encode()))

        // Measured rollout overrides the size.
        val p3 = p.copy(tireRolloutOverrideMm = 2080f)
        assertEquals(2080f / 1985.2f, p3.tireSpeedCorrection, 0.0005f)
    }

    @Test
    fun gearDetectionUsesTheFittedTire() {
        val estimator = MazdaGearEstimator()
        val p = VehicleProfile()
        // 4th gear at 1660 RPM: raw OBD 48 km/h on the factory tire is 50.5 km/h true speed.
        val trueSpeed = 48f * p.totalSpeedCorrection
        assertEquals(GearDisplay.GEAR_4, estimator.estimateGear(trueSpeed, 1660f, 40f, p).gear)
        assertEquals(0.971f, estimator.estimateGear(trueSpeed, 1660f, 40f, p).calculatedRatio, 0.01f)
    }

    @Test
    fun gpsCrossCheckFlagsAWrongTireSetting() {
        fun runCheck(obd: Float, gps: Float): TripSession {
            val r = TripRecorder(tmp.newFolder(), tmp.newFolder())
            r.startTrip()
            for (t in 0L..120_000L step 500L) {
                r.recordSample(
                    TelemetrySample(
                        timestampMs = 1_000_000L + t, obdSpeedKmh = obd, gpsSpeedKmh = gps, fuelFlowLph = 3f,
                        rpm = 1800f, latitude = 49.0 + t * 1e-7, longitude = -122.9, horizontalAccuracyM = 4f, gpsAgeMs = 200L
                    )
                )
            }
            return r.finishTrip()!!
        }
        val off = runCheck(60f, 63f)
        assertEquals(1.05f, off.speedCheckRatio!!, 0.001f)
        assertTrue(off.speedCheckNeedsAttention)
        val ok = runCheck(60f, 60.6f)
        assertFalse(ok.speedCheckNeedsAttention)
        // Slow or brief driving gives no verdict.
        val slow = runCheck(20f, 21f)
        assertNull(slow.speedCheckRatio)
    }

    // ---------------- Fuel coverage ----------------

    @Test
    fun economyUsesOnlyDistanceWithFuelData() {
        val r = TripRecorder(tmp.newFolder(), tmp.newFolder())
        r.startTrip()
        var t = 1_000_000L
        // 10 min at 60 km/h with 3.0 L/h: 10 km, 0.5 L
        repeat(1201) { r.recordSample(TelemetrySample(timestampMs = t, obdSpeedKmh = 60f, fuelFlowLph = 3.0f, rpm = 1800f)); t += 500 }
        // Engine off, GPS only: another 10 km, no fuel data
        repeat(1200) { r.recordSample(TelemetrySample(timestampMs = t, obdSpeedKmh = null, gpsSpeedKmh = 60f, fuelFlowLph = null)); t += 500 }
        val trip = r.finishTrip()!!
        assertEquals(20f, trip.distanceKm, 0.05f)
        assertEquals(10f, trip.economyDistanceKm, 0.05f)
        assertEquals("0.5 L over 10 km, not over 20 km", 5.0f, trip.averageLPer100Km, 0.05f)
        assertEquals(0.5f, trip.fuelCoverage, 0.01f)
        assertTrue(trip.hasPartialFuelCoverage)
        assertEquals(1, trip.obdLostPoints.size)
    }

    @Test
    fun oldTripsWithoutCoverageStillAverageOverAllDistance() {
        val old = TripSession(distanceKm = 10f, fuelConsumedLiters = 0.6f, fuelKnownDistanceKm = null)
        assertEquals(6f, old.averageLPer100Km, 0.001f)
        assertFalse(old.hasPartialFuelCoverage)
    }

    // ---------------- Cylinder fill ----------------

    @Test
    fun fillPrefersMapBaroThenAbsoluteLoadThenCalculatedLoad() {
        // Logged on this car: MAP 95 kPa at 2100 RPM with absolute load only 54%.
        val mb = EngineFill.compute(54.5f, 95f, 101f, 58f)!!
        assertEquals(FillSource.MAP_BARO, mb.source)
        assertEquals(95f / 101f, mb.fraction, 0.001f)
        assertEquals(FillSource.ABSOLUTE_LOAD, EngineFill.compute(88f, 95f, null, 70f)!!.source)
        assertEquals(FillSource.CALCULATED_LOAD, EngineFill.compute(null, 95f, null, 70f)!!.source)
        assertNull(EngineFill.compute(null, null, null, null))
    }

    @Test
    fun heavyLoadUsesFillNotThrottle() {
        val p = VehicleProfile()
        val calc = HypermilingCalculator()
        // 3000 RPM, manifold at 97 kPa (fill 0.96), relative throttle only 23% (this engine's max).
        val m = calc.calculate(80f, 3000f, 40f, 23.1f, 80f, 88f, 97f, 25f, p, baroKpa = 101f, commandedLambda = 0.9f)
        assertEquals(BsfcStatus.HEAVY_LOAD, m.bsfcStatus)
        assertEquals(FillSource.MAP_BARO, m.fillSource)
    }

    // ---------------- Knock leeway ----------------

    private val profile = VehicleProfile()

    private fun run(monitor: KnockMonitor, retard: Float, fill: Float, fromMs: Long, toMs: Long): Boolean {
        var flagged = false
        for (t in fromMs..toMs step 100L) flagged = monitor.update(t, retard, fill, profile).flagged
        return flagged
    }

    @Test
    fun timingAdvanceAndTinyRetardAreNeverFlagged() {
        val m = KnockMonitor()
        assertFalse(run(m, +2.0f, 0.3f, 0, 10_000))
        assertFalse(run(m, -0.1f, 0.3f, 0, 10_000))
        assertFalse(run(m, -0.05f, 0.95f, 0, 10_000))
    }

    @Test
    fun hardPullGetsLeeway() {
        val m = KnockMonitor()
        // 0.5° (what the log shows) during a hard pull: never flagged, however long.
        assertFalse(run(m, -0.5f, 0.92f, 0, 20_000))
        // Up to 1.0° is still fine.
        m.reset()
        assertFalse(run(m, -1.0f, 0.92f, 0, 20_000))
        // More than 1.0° is excused for under 3 s...
        m.reset()
        assertFalse(run(m, -1.5f, 0.92f, 0, 2_900))
        // ...and flagged once it lasts 3 s.
        assertTrue(run(m, -1.5f, 0.92f, 3_000, 3_100))
    }

    @Test
    fun tipInKnockThatBecomesAHardPullIsOneExcusedEpisode() {
        // Logged 2026-09-26: -1.5° at MAP/baro 0.81, then -1.21° at 0.90, then -0.91° at 0.82.
        val m = KnockMonitor()
        assertFalse(m.update(0, -1.5f, 0.81f, profile).flagged)
        assertFalse(m.update(1_160, -1.21f, 0.90f, profile).flagged)
        assertFalse(m.update(2_320, -0.91f, 0.82f, profile).flagged)
        assertFalse(m.update(2_900, 0f, 0.30f, profile).flagged)
    }

    @Test
    fun lightLoadRetardIsFlaggedAfterOneSecond() {
        val m = KnockMonitor()
        assertFalse(run(m, -0.3f, 0.40f, 0, 900))
        assertTrue(run(m, -0.3f, 0.40f, 1_000, 1_100))
        // Clears as soon as the retard goes away.
        assertFalse(m.update(1_200, 0f, 0.40f, profile).flagged)
    }

    // ---------------- DFCO ----------------

    @Test
    fun fuelCutDetectedFromPedalEvenWhenThrottleReadsAFewPercent() {
        val p = VehicleProfile()
        val calc = HypermilingCalculator()
        // Learn the pedal rest position (15.29% on this car).
        calc.calculate(0f, 750f, 2.3f, 3.5f, 25f, 85f, 34f, 25f, p, pedalPercent = 15.29f)
        // Coasting in gear: throttle 3.9%, measured lambda 2.0, pedal at rest, low airflow.
        val cut = calc.calculate(50f, 1900f, 2.4f, 3.92f, 12f, 85f, 16f, 25f, p,
            commandedLambda = 1.0f, measuredLambda = 2.0f, pedalPercent = 15.29f)
        assertTrue(cut.isDfcoActive)
        assertEquals(0f, cut.fuelFlowLitersPerHour, 0f)
        // Tip-in: sensor still reads lean but the pedal is pressed and airflow is high.
        val tipIn = calc.calculate(50f, 1900f, 21.9f, 23.5f, 60f, 85f, 90f, 25f, p,
            commandedLambda = 0.99f, measuredLambda = 2.0f, pedalPercent = 33.3f)
        assertFalse(tipIn.isDfcoActive)
        // Clutch in, coasting: pedal released but lambda normal (engine idling on fuel).
        val clutch = calc.calculate(50f, 800f, 2.4f, 3.5f, 25f, 85f, 34f, 25f, p,
            commandedLambda = 1.0f, measuredLambda = 0.99f, pedalPercent = 15.29f)
        assertFalse(clutch.isDfcoActive)
    }

    // ---------------- Export name and engine-off rows ----------------

    @Test
    fun exportNamesShowDurationDateAndTripNumber() {
        val zone = java.time.ZoneId.of("America/Vancouver")
        val day = java.time.ZonedDateTime.of(2026, 9, 21, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val first = TripSession(id = "a", startTime = day, endTime = day + 12 * 60_000)
        val second = TripSession(id = "b", startTime = day + 3_600_000, endTime = day + 3_600_000 + 24 * 60_000 + 10_000)
        val long = TripSession(id = "c", startTime = day + 7_200_000, endTime = day + 7_200_000 + 65 * 60_000)
        val all = listOf(long, second, first)
        assertEquals("Zoomies_Trip_12Min_Sep21_1st.csv", com.example.zoomies.data.hypermiling.TripExportName.forTrip(first, all, zone))
        assertEquals("Zoomies_Trip_24Min_Sep21_2nd.csv", com.example.zoomies.data.hypermiling.TripExportName.forTrip(second, all, zone))
        assertEquals("Zoomies_Trip_1h05Min_Sep21_3rd.csv", com.example.zoomies.data.hypermiling.TripExportName.forTrip(long, all, zone))
        assertEquals("11th", com.example.zoomies.data.hypermiling.TripExportName.ordinal(11))
        assertEquals("22nd", com.example.zoomies.data.hypermiling.TripExportName.ordinal(22))
    }

    @Test
    fun engineOffRowsHaveEmptyEngineColumns() {
        val trip = TripSession(points = listOf(
            TripPoint(timestamp = 1L, speedKmh = 0f, engineRpm = 0f, engineLoad = 0f, isDfcoActive = false, obdStale = true)
        ))
        val row = trip.toCsvString().lines()[1].split(",")
        val header = trip.toCsvString().lines()[0].split(",")
        assertEquals(header.size, row.size)
        assertEquals("", row[header.indexOf("RPM")])
        assertEquals("", row[header.indexOf("Commanded_Lambda")])
        assertEquals("", row[header.indexOf("Lugging_State")])
        assertEquals("1", row[header.indexOf("OBD_Stale")])
    }

    @Test
    fun gpsJitterWhileParkedAddsNoDistance() {
        val r = TripRecorder(tmp.newFolder(), tmp.newFolder())
        r.startTrip()
        val jitter = listOf(0f, 1.98f, 7.8f, 0.6f, 2.7f, 1.2f, 0f)
        jitter.forEachIndexed { i, v ->
            r.recordSample(TelemetrySample(timestampMs = 1_000_000L + i * 1000L, obdSpeedKmh = null, gpsSpeedKmh = v, fuelFlowLph = null))
        }
        assertEquals(0f, r.finishTrip()!!.distanceKm, 0.0001f)
    }

    // ---------------- Pairing ----------------

    @Test
    fun devicesAreClassifiedAndMerged() {
        assertEquals(DeviceKind.LIKELY_OBD, PairingFlow.classify("OBDII", null))
        assertEquals(DeviceKind.LIKELY_OBD, PairingFlow.classify("Veepeak", 0x1F00))
        assertEquals(DeviceKind.AUDIO, PairingFlow.classify("Mazda", 0x0400))
        assertEquals(DeviceKind.PHONE_OR_COMPUTER, PairingFlow.classify("Pixel 9", 0x0200))
        assertEquals(DeviceKind.OTHER, PairingFlow.classify(null, null))

        val obd = DiscoveredBluetoothDevice("OBDII", "AA:BB:CC:00:00:01", isBonded = true, kind = DeviceKind.LIKELY_OBD)
        val stereo = DiscoveredBluetoothDevice("Mazda", "AA:BB:CC:00:00:02", isBonded = true, kind = DeviceKind.AUDIO)
        val obdSeen = DiscoveredBluetoothDevice("OBDII", "aa:bb:cc:00:00:01", rssi = -55, kind = DeviceKind.LIKELY_OBD)
        val unknown = DiscoveredBluetoothDevice("Bluetooth Device", "AA:BB:CC:00:00:03", rssi = -80)

        val list = PairingFlow.mergeDevices(listOf(obd, stereo), listOf(obdSeen, unknown), showAll = false)
        assertEquals("Same adapter paired and seen appears once; the stereo is hidden", 2, list.size)
        assertEquals("OBDII", list[0].name)
        assertTrue(list[0].isBonded)
        assertEquals(-55, list[0].rssi)
        assertEquals(1, PairingFlow.hiddenCount(listOf(obd, stereo), listOf(obdSeen, unknown)))
        assertEquals(3, PairingFlow.mergeDevices(listOf(obd, stereo), listOf(obdSeen, unknown), showAll = true).size)
    }

    @Test
    fun pairingProgressFollowsTheConnection() {
        fun p(s: ConnectionState, f: ConnectionFailure? = null) = PairingFlow.progress(s, f)
        assertEquals(PairingFlow.Step.CONNECTING, p(ConnectionState.CONNECTING).step)
        assertEquals(PairingFlow.Step.ADAPTER_FOUND, p(ConnectionState.INITIALIZING_ELM327).step)
        val carOff = p(ConnectionState.CONNECTED_NO_DATA)
        assertEquals(PairingFlow.Step.TALKING_TO_CAR, carOff.step)
        assertEquals(ConnectionFailure.CAR_OFF, carOff.failure)
        assertFalse(carOff.done)
        assertTrue("Only live data finishes the flow", p(ConnectionState.CONNECTED).done)
        assertEquals(PairingFlow.Step.CONNECTING, p(ConnectionState.DISCONNECTED, ConnectionFailure.ADAPTER_UNREACHABLE).step)
        assertEquals(PairingFlow.Step.ADAPTER_FOUND, p(ConnectionState.DISCONNECTED, ConnectionFailure.NOT_AN_OBD_ADAPTER).step)
    }
}
