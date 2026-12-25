package com.example.zoomies

import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.model.TripSession
import com.example.zoomies.data.obd.ConnectionState
import com.example.zoomies.data.power.PowerMode
import com.example.zoomies.data.power.PowerPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BatteryPolicyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun modesFollowConnectionAndTrip() {
        assertEquals(PowerMode.DRIVING, PowerPolicy.mode(ConnectionState.CONNECTED, tripActive = false))
        assertEquals("GPS-only leg after engine off still records", PowerMode.DRIVING, PowerPolicy.mode(ConnectionState.DISCONNECTED, tripActive = true))
        assertEquals(PowerMode.PARKED, PowerPolicy.mode(ConnectionState.CONNECTED_NO_DATA, tripActive = false))
        assertEquals(PowerMode.AWAY, PowerPolicy.mode(ConnectionState.DISCONNECTED, tripActive = false))
        assertEquals(PowerMode.AWAY, PowerPolicy.mode(ConnectionState.CONNECTING, tripActive = false))
    }

    @Test
    fun gpsWakeLockAndScreenOnlyWhileDriving() {
        for (mode in listOf(PowerMode.PARKED, PowerMode.AWAY)) {
            assertFalse(PowerPolicy.gpsWanted(mode))
            assertFalse(PowerPolicy.wakeLockWanted(mode))
            assertFalse(PowerPolicy.keepScreenOn(mode, settingEnabled = true))
        }
        assertTrue(PowerPolicy.gpsWanted(PowerMode.DRIVING))
        assertTrue(PowerPolicy.wakeLockWanted(PowerMode.DRIVING))
        assertTrue(PowerPolicy.keepScreenOn(PowerMode.DRIVING, settingEnabled = true))
        assertFalse(PowerPolicy.keepScreenOn(PowerMode.DRIVING, settingEnabled = false))
    }

    @Test
    fun parkedProbingSlowsThenDisconnects() {
        assertEquals(3_000L, PowerPolicy.probeIntervalMs(0))
        assertEquals(3_000L, PowerPolicy.probeIntervalMs(119_000))
        assertEquals(30_000L, PowerPolicy.probeIntervalMs(121_000))
        assertFalse(PowerPolicy.shouldDisconnectParked(9 * 60_000L))
        assertTrue(PowerPolicy.shouldDisconnectParked(10 * 60_000L))
    }

    @Test
    fun reconnectBacksOffToOneThenFiveMinutes() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L), (1..5).map { PowerPolicy.reconnectDelayMs(it, 0) })
        assertEquals(60_000L, PowerPolicy.reconnectDelayMs(6, 5 * 60_000L))
        assertEquals(60_000L, PowerPolicy.reconnectDelayMs(20, 29 * 60_000L))
        assertEquals(300_000L, PowerPolicy.reconnectDelayMs(40, 31 * 60_000L))
        assertFalse(PowerPolicy.useQuickConnect(4))
        assertTrue(PowerPolicy.useQuickConnect(5))
    }

    @Test
    fun backgroundCheckCadenceIsFiveThenFifteenThenThirtyMinutes() {
        assertEquals(5 * 60_000L, PowerPolicy.backgroundCheckIntervalMs(0))
        assertEquals(5 * 60_000L, PowerPolicy.backgroundCheckIntervalMs(2 * 60 * 60_000L - 1))
        assertEquals(15 * 60_000L, PowerPolicy.backgroundCheckIntervalMs(2 * 60 * 60_000L))
        assertEquals(15 * 60_000L, PowerPolicy.backgroundCheckIntervalMs(24 * 60 * 60_000L - 1))
        assertEquals(30 * 60_000L, PowerPolicy.backgroundCheckIntervalMs(24 * 60 * 60_000L))
        assertEquals(30 * 60_000L, PowerPolicy.backgroundCheckIntervalMs(72 * 60 * 60_000L))
    }

    @Test
    fun backgroundCheckOnlyStaysUpForARunningEngine() {
        assertFalse(PowerPolicy.shouldKeepServiceAfterBackgroundCheck(null))
        assertFalse(PowerPolicy.shouldKeepServiceAfterBackgroundCheck(0f))
        assertFalse(PowerPolicy.shouldKeepServiceAfterBackgroundCheck(299f))
        assertTrue(PowerPolicy.shouldKeepServiceAfterBackgroundCheck(300f))
        assertTrue(PowerPolicy.shouldKeepServiceAfterBackgroundCheck(1_500f))
    }

    @Test
    fun backgroundChecksNeedAdapterAssociationAndAutoTrip() {
        assertTrue(PowerPolicy.shouldScheduleBackgroundChecks(adapterSaved = true, companionAssociated = true, autoTripRecording = true))
        assertFalse(PowerPolicy.shouldScheduleBackgroundChecks(adapterSaved = false, companionAssociated = true, autoTripRecording = true))
        assertFalse(PowerPolicy.shouldScheduleBackgroundChecks(adapterSaved = true, companionAssociated = false, autoTripRecording = true))
        assertFalse(PowerPolicy.shouldScheduleBackgroundChecks(adapterSaved = true, companionAssociated = true, autoTripRecording = false))
    }

    // ---------------- Trip recorder: summary-only emits and append-only journal ----------------

    private fun drive(r: TripRecorder, seconds: Int) {
        for (i in 0..seconds * 2) {
            r.recordSample(TelemetrySample(timestampMs = 1_000_000L + i * 500L, obdSpeedKmh = 60f, fuelFlowLph = 3.6f, rpm = 2000f))
        }
    }

    @Test
    fun liveTripHasTotalsButNoPointCopy() {
        val r = TripRecorder(tmp.newFolder(), tmp.newFolder())
        r.startTrip()
        drive(r, 120)
        // Samples are stamped in the past, so emit timing is by sample clock; force a finish to compare.
        val live = r.currentTrip.value!!
        assertTrue("Live trip must not carry the point list", live.points.isEmpty())
        val done = r.finishTrip()!!
        assertTrue(done.points.size > 100)
    }

    @Test
    fun crashJournalAppendsAndRecoversEveryPoint() {
        val trips = tmp.newFolder("trips")
        val exports = tmp.newFolder("exports")
        val r = TripRecorder(trips, exports)
        r.startTrip()
        drive(r, 125) // > 4 checkpoints at 30 s
        r.flushPendingWrites()
        val journal = File(trips, "active_trip.journal")
        assertTrue(journal.exists())
        val lines = journal.readLines()
        assertTrue("Summary lines present", lines.any { it.startsWith("S") })
        assertTrue("Point chunks present", lines.count { it.startsWith("P") } >= 4)
        // Each P line holds only new points: no point is written twice.
        val journaled = lines.filter { it.startsWith("P") }.flatMap { TripSession.fromJsonString(it.substring(1))!!.points }
        assertEquals(journaled.size, journaled.map { it.timestamp }.distinct().size)

        // "Crash": a new recorder on the same folder finalizes the old trip from the journal
        // (its samples are > 15 min old), with points and totals intact.
        val recoveredRecorder = TripRecorder(trips, exports)
        recoveredRecorder.awaitReady()
        val summary = recoveredRecorder.tripHistory.value.firstOrNull()
        assertNotNull(summary)
        assertTrue("History entries are points-free summaries", summary!!.points.isEmpty())
        val recovered = recoveredRecorder.loadFullTripBlocking(summary.id)
        assertNotNull(recovered)
        assertEquals(journaled.size, recovered!!.points.size)
        assertTrue("Distance restored from the last summary", recovered.distanceKm > 1.5f)
        assertFalse(journal.exists())
    }

    @Test
    fun legacySnapshotFileIsStillRecovered() {
        val trips = tmp.newFolder("trips")
        val exports = tmp.newFolder("exports")
        val r = TripRecorder(trips, exports)
        r.startTrip()
        drive(r, 20)
        val finished = r.finishTrip()!!
        r.flushPendingWrites()
        File(trips, "${finished.id}.json").delete()
        // Pretend an old app version left its whole-trip snapshot behind.
        File(trips, "active_trip.json").writeText(finished.copy(endTime = null).toJsonString())
        val recoveredRecorder = TripRecorder(trips, exports)
        recoveredRecorder.awaitReady()
        val summary = recoveredRecorder.tripHistory.value.firstOrNull { it.id == finished.id }
        assertNotNull(summary)
        val recovered = recoveredRecorder.loadFullTripBlocking(summary!!.id)
        assertNotNull(recovered)
        assertEquals(finished.points.size, recovered!!.points.size)
    }
}
