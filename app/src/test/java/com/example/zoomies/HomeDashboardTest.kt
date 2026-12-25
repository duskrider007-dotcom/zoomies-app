package com.example.zoomies

import com.example.zoomies.data.diagnostics.CylinderMisfireSummary
import com.example.zoomies.data.diagnostics.DiagnosticScanResult
import com.example.zoomies.data.fuel.FuelFillUp
import com.example.zoomies.data.fuel.FuelGrade
import com.example.zoomies.data.model.DtcCode
import com.example.zoomies.data.model.MisfireSnapshot
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.ui.screens.home.HomeDashboardRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class HomeDashboardTest {

    private val now = 1_700_000_000_000L // 2023-11-14T22:13:20Z
    private val dayMs = 86_400_000L

    private fun trip(
        id: String,
        start: Long,
        km: Float,
        fuel: Float = 0f,
        endTime: Long? = start + 600_000L,
        misfireSupported: Boolean? = null,
        misfireSnapshots: List<MisfireSnapshot> = emptyList()
    ) = TripSession(
        id = id,
        startTime = start,
        endTime = endTime,
        distanceKm = km,
        fuelConsumedLiters = fuel,
        misfireSupported = misfireSupported,
        misfireSnapshots = misfireSnapshots
    )

    private fun build(
        live: Boolean = false,
        instant: Float = 6.0f,
        dfco: Boolean = false,
        fuelKnown: Boolean = true,
        coolant: Float? = null,
        currentTrip: TripSession? = null,
        history: List<TripSession> = emptyList(),
        tripCost: (TripSession) -> Double? = { null },
        auto: Boolean = false,
        fill: FuelFillUp? = null,
        scan: DiagnosticScanResult = DiagnosticScanResult()
    ) = HomeDashboardRules.build(
        live = live,
        instantLPer100Km = instant,
        isDfcoActive = dfco,
        fuelFlowKnown = fuelKnown,
        coolantC = coolant,
        currentTrip = currentTrip,
        history = history,
        tripCost = tripCost,
        autoTripRecording = auto,
        currentFill = fill,
        scan = scan,
        nowMs = now,
        zone = ZoneOffset.UTC
    )

    @Test
    fun liveNullWhenNotLiveAndNotRecording() {
        assertNull(build(live = false, currentTrip = null).live)
    }

    @Test
    fun livePresentWhenRecordingEvenIfNotConnected() {
        val current = trip("cur", now - 18 * 60_000L, 12.34f, endTime = null)
        val d = build(live = false, currentTrip = current)
        assertEquals(3, d.live!!.size)
        assertEquals("Recording", d.status.title)
        assertTrue(d.status.recording)
        assertEquals("12.3 km · 18 min", d.status.subtitle)
    }

    @Test
    fun recordingDurationOverAnHourFormatsPadded() {
        val current = trip("cur", now - 65 * 60_000L, 30f, endTime = null)
        assertEquals("30.0 km · 1 h 05 min", build(currentTrip = current).status.subtitle)
    }

    @Test
    fun notRecordingSubtitles() {
        val auto = build(auto = true)
        assertEquals("Not recording", auto.status.title)
        assertEquals("Starts automatically when the engine runs", auto.status.subtitle)
        assertEquals("Tap Start when you set off", build(auto = false).status.subtitle)
    }

    @Test
    fun dfcoShowsFuelCutZero() {
        val d = build(live = true, dfco = true, instant = 0f)
        assertEquals("Fuel cut", d.live!![0].label)
        assertEquals("0.0", d.live[0].value)
    }

    @Test
    fun unknownFuelFlowShowsDash() {
        assertEquals("—", build(live = true, fuelKnown = false, instant = 5f).live!![0].value)
        assertEquals("—", build(live = true, fuelKnown = true, instant = Float.NaN).live!![0].value)
        assertEquals("—", build(live = true, fuelKnown = true, instant = 0f).live!![0].value)
    }

    @Test
    fun knownInstantAndIdleInfinity() {
        assertEquals("6.0", build(live = true).live!![0].value)
        assertEquals("∞", build(live = true, instant = Float.POSITIVE_INFINITY).live!![0].value)
    }

    @Test
    fun coolantAlertDashAndNormal() {
        val hot = build(live = true, coolant = 110f).live!![2]
        assertEquals("110", hot.value)
        assertEquals("°", hot.unit)
        assertTrue(hot.alert)

        val normal = build(live = true, coolant = 90f).live!![2]
        assertEquals("90", normal.value)
        assertFalse(normal.alert)

        val missing = build(live = true, coolant = null).live!![2]
        assertEquals("—", missing.value)
        assertEquals("", missing.unit)
        assertFalse(missing.alert)
    }

    @Test
    fun tripAvgCellFromCurrentTrip() {
        val current = trip("cur", now - 600_000L, 10f, fuel = 0.7f, endTime = null)
        assertEquals("7.0", build(live = true, currentTrip = current).live!![1].value)
        assertEquals("—", build(live = true, currentTrip = null).live!![1].value)
    }

    @Test
    fun lastTripSkipsNewerShortTrip() {
        val older = trip("older", now - dayMs, 10f, fuel = 0.7f)
        val newerShort = trip("short", now, 0.2f)
        val d = build(history = listOf(newerShort, older), tripCost = { 1.4 })
        assertEquals("older", d.lastTrip!!.tripId)
        val cells = d.lastTrip.cells
        assertEquals("L/100", cells[0].label); assertEquals("7.0", cells[0].value)
        assertEquals("km", cells[1].label); assertEquals("10.0", cells[1].value); assertEquals("km", cells[1].unit)
        assertEquals("Time", cells[2].label); assertEquals("10 min", cells[2].value)
        assertEquals("Cost", cells[3].label); assertEquals("$1.40", cells[3].value)
        assertEquals(older, HomeDashboardRules.lastTrip(listOf(newerShort, older)))
        assertEquals(0.5f, HomeDashboardRules.MIN_TRIP_KM, 0f)
    }

    @Test
    fun lastTripCostUnknownIsDashAndNoTripIsNull() {
        val t = trip("t", now - dayMs, 10f, fuel = 0.7f)
        assertEquals("—", build(history = listOf(t)).lastTrip!!.cells[3].value)
        assertNull(build(history = emptyList()).lastTrip)
        assertNull(build(history = listOf(trip("s", now, 0.2f))).lastTrip)
    }

    @Test
    fun weekAggregatesCountsWeightedEconomyAndCost() {
        val t1 = trip("t1", now - dayMs, 10f, fuel = 0.7f)
        val t2 = trip("t2", now - 2 * dayMs, 20f, fuel = 1.6f)
        val shortTrip = trip("short", now - dayMs, 0.2f, fuel = 0.1f)
        val old = trip("old", now - 10 * dayMs, 100f, fuel = 10f)
        val costs = mapOf("t1" to 1.0, "t2" to 2.5, "short" to 99.0, "old" to 99.0)
        val week = build(history = listOf(t1, t2, shortTrip, old), tripCost = { costs[it.id] }).week
        // totalKm (WeeklyDistance) sums every trip in the window, including the short one.
        assertEquals("30", week[0].value); assertEquals("km", week[0].unit)
        assertEquals("2", week[1].value)
        assertEquals("7.7", week[2].value) // (0.7 + 1.6) / 30 km * 100
        assertEquals("$3.50", week[3].value)
    }

    @Test
    fun weekNothingKnownShowsDashes() {
        val week = build(history = emptyList()).week
        assertEquals("0", week[0].value)
        assertEquals("0", week[1].value)
        assertEquals("—", week[2].value)
        assertEquals("—", week[3].value)
    }

    @Test
    fun fuelSectionTitleSubtitleAndSinceFill() {
        val fill = FuelFillUp(
            timestampMs = now - 3 * dayMs,
            grade = FuelGrade.PREMIUM_91,
            octane = 91,
            brand = "Shell",
            pricePerLitre = 1.5,
            litres = 40.0
        )
        val before = trip("before", now - 5 * dayMs, 5f, fuel = 1f)
        val after1 = trip("after1", now - 2 * dayMs, 10f, fuel = 0.8f)
        val after2 = trip("after2", now - dayMs, 15.5f, fuel = 1.2f)
        val d = build(history = listOf(before, after1, after2), fill = fill)
        assertEquals("Premium 91 · Shell · $1.50/L", d.fuel!!.title)
        assertEquals("filled Nov 11 · 40.00 L · $60.00", d.fuel.subtitle)
        assertEquals("Since fill-up: 25.5 km · 2.0 L used", d.fuel.sinceFill)
    }

    @Test
    fun fuelSinceFillNullWhenNoTripAfterFillAndSectionNullWithoutFill() {
        val fill = FuelFillUp(timestampMs = now - dayMs, grade = FuelGrade.REGULAR_87, octane = 87)
        val before = trip("before", now - 5 * dayMs, 5f, fuel = 1f)
        assertNull(build(history = listOf(before), fill = fill).fuel!!.sinceFill)
        assertNull(build(history = listOf(before), fill = null).fuel)
    }

    private fun code(name: String) = DtcCode(code = name, title = name, system = "P", description = "")

    @Test
    fun codesNotScanned() {
        val engine = build().engine
        assertEquals("Codes: not scanned", engine.codes)
        assertFalse(engine.codesAlert)
    }

    @Test
    fun codesNoneAfterScan() {
        val engine = build(scan = DiagnosticScanResult(lastScanTimestamp = now)).engine
        assertEquals("No codes · scanned Nov 14, 10:13 PM", engine.codes)
        assertFalse(engine.codesAlert)
    }

    @Test
    fun codesMilOnButNoneRead() {
        val scan = DiagnosticScanResult(milStatus = true, lastScanTimestamp = now)
        val engine = build(scan = scan).engine
        assertEquals("Check engine ON · no codes read", engine.codes)
        assertTrue(engine.codesAlert)
    }

    @Test
    fun codesMilPlusManyListsThreeAndMore() {
        val scan = DiagnosticScanResult(
            milStatus = true,
            storedCodes = listOf(code("P0171"), code("P0300"), code("P0420")),
            pendingCodes = listOf(code("P0001")),
            permanentCodes = listOf(code("P0002")),
            lastScanTimestamp = now
        )
        val engine = build(scan = scan).engine
        assertEquals("Check engine ON · 5 code(s): P0171, P0300, P0420 +2 more", engine.codes)
        assertTrue(engine.codesAlert)
    }

    private fun snapshot(cyl1: Int, cyl4: Int, at: Long) = MisfireSnapshot(
        timestampMs = at,
        cylinders = listOf(
            CylinderMisfireSummary(cylinder = 1, currentCycleCount = cyl1),
            CylinderMisfireSummary(cylinder = 4, currentCycleCount = cyl4)
        )
    )

    private fun misfireTrip(
        supported: Boolean? = true,
        snapshots: List<MisfireSnapshot>
    ) = trip("mt", now - dayMs, 10f, fuel = 1f, misfireSupported = supported, misfireSnapshots = snapshots)

    @Test
    fun misfiresPositiveIncreasesSortedByDelta() {
        val t = misfireTrip(snapshots = listOf(snapshot(2, 1, now - dayMs), snapshot(5, 8, now - dayMs + 60_000L)))
        val engine = build(history = listOf(t)).engine
        assertEquals("Misfires last trip: cyl 4 +7, cyl 1 +3", engine.misfires)
        assertTrue(engine.misfiresAlert)
    }

    @Test
    fun misfiresNoneWhenNoIncrease() {
        val t = misfireTrip(snapshots = listOf(snapshot(2, 1, now - dayMs), snapshot(2, 1, now - dayMs + 60_000L)))
        val engine = build(history = listOf(t)).engine
        assertEquals("Misfires last trip: none", engine.misfires)
        assertFalse(engine.misfiresAlert)
    }

    @Test
    fun misfiresNullWhenUnsupportedOrNoSnapshots() {
        val unsupported = misfireTrip(supported = false, snapshots = listOf(snapshot(2, 1, now)))
        assertNull(build(history = listOf(unsupported)).engine.misfires)

        val noSnapshots = misfireTrip(supported = null, snapshots = emptyList())
        assertNull(build(history = listOf(noSnapshots)).engine.misfires)

        assertNull(build(history = emptyList()).engine.misfires)
    }
}
