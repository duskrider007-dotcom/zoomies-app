package com.example.zoomies

import com.example.zoomies.data.hypermiling.TelemetrySample
import com.example.zoomies.data.hypermiling.TripRecorder
import com.example.zoomies.data.model.TripPoint
import com.example.zoomies.data.model.TripSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The history list holds summary sidecars (trips/index/<id>.json), never point logs. These
 * tests cover the one-time migration of point-log-only files, the full-trip loader, and the
 * keep-in-sync rules for save/delete/clear.
 */
class TripRecorderIndexTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun trip(
        id: String,
        startTime: Long,
        withGps: Boolean = true,
        withKnock: Boolean = true
    ): TripSession {
        val points = (0 until 10).map { i ->
            TripPoint(
                timestamp = startTime + i * 1000L,
                latitude = if (withGps) 49.0 + i * 0.001 else null,
                longitude = if (withGps) -122.0 - i * 0.001 else null,
                speedKmh = 50f,
                engineRpm = 1500f,
                engineLoad = 30f,
                isDfcoActive = false,
                knockFlagged = withKnock && i >= 5
            )
        }
        return TripSession(
            id = id,
            title = "Trip $id",
            startTime = startTime,
            endTime = startTime + 10_000L,
            distanceKm = 1.5f,
            fuelConsumedLiters = 0.1f,
            points = points
        )
    }

    private fun drive(r: TripRecorder, seconds: Int) {
        for (i in 0..seconds * 2) {
            r.recordSample(
                TelemetrySample(
                    timestampMs = 1_000_000L + i * 500L,
                    obdSpeedKmh = 60f,
                    fuelFlowLph = 3.6f,
                    rpm = 2000f
                )
            )
        }
    }

    @Test
    fun migratesFullTripFilesIntoSummaries() {
        val trips = tmp.newFolder("trips")
        val exports = tmp.newFolder("exports")
        val older = trip("a", 1_000_000L)
        val newer = trip("b", 2_000_000L, withGps = false, withKnock = false)
        // Only full files, exactly as the current app stores them; no index/ yet.
        File(trips, "${older.id}.json").writeText(older.toJsonString())
        File(trips, "${newer.id}.json").writeText(newer.toJsonString())

        val recorder = TripRecorder(trips, exports)
        recorder.awaitReady()

        val history = recorder.tripHistory.value
        assertEquals("Every existing trip must appear", 2, history.size)
        assertEquals("Newest first", "b", history[0].id)
        assertTrue("History entries must not carry points", history.all { it.points.isEmpty() })

        val a = history.first { it.id == "a" }
        assertEquals(10, a.pointCount)
        assertEquals(10, a.geoPointCount)
        assertTrue("GPS route derived from the point log", a.hasGpsRoute)
        assertEquals("One knock episode (flag starts at point 5)", 1, a.knockEventCount)

        val b = history.first { it.id == "b" }
        assertEquals(10, b.pointCount)
        assertEquals(0, b.geoPointCount)
        assertFalse(b.hasGpsRoute)
        assertEquals(0, b.knockEventCount)

        val sidecar = File(trips, "index/a.json")
        assertTrue("A summary sidecar is written for each migrated trip", sidecar.isFile)
        val sidecarTrip = TripSession.fromJsonString(sidecar.readText())!!
        assertTrue("The sidecar contains no points", sidecarTrip.points.isEmpty())
        assertEquals(1, sidecarTrip.storedKnockEventCount)
        assertEquals(10, sidecarTrip.storedPointCount)

        // A second startup must use the sidecars and must not mistake index/ for trips.
        val restarted = TripRecorder(trips, exports)
        restarted.awaitReady()
        assertEquals(2, restarted.tripHistory.value.size)
    }

    @Test
    fun loadFullTripReturnsThePointLog() = runBlocking {
        val trips = tmp.newFolder("trips")
        val exports = tmp.newFolder("exports")
        val full = trip("a", 1_000_000L)
        File(trips, "${full.id}.json").writeText(full.toJsonString())

        val recorder = TripRecorder(trips, exports)
        recorder.awaitReady()
        assertTrue(recorder.tripHistory.value.first { it.id == "a" }.points.isEmpty())

        val loaded = recorder.loadFullTrip("a")
        assertNotNull(loaded)
        assertEquals(10, loaded!!.points.size)
        assertEquals(49.0, loaded.points[0].latitude!!, 0.0001)
        assertNull("Missing file", recorder.loadFullTrip("does-not-exist"))
    }

    @Test
    fun saveDeleteAndClearKeepTheIndexInSync() {
        val trips = tmp.newFolder("trips")
        val exports = tmp.newFolder("exports")
        val recorder = TripRecorder(trips, exports)
        recorder.startTrip()
        drive(recorder, 5)
        val finished = recorder.finishTrip()!!
        recorder.flushPendingWrites()

        val tripFile = File(trips, "${finished.id}.json")
        val indexFile = File(trips, "index/${finished.id}.json")
        assertTrue("Full trip saved", tripFile.isFile)
        assertTrue("Sidecar saved", indexFile.isFile)
        assertEquals(1, recorder.tripHistory.value.size)
        assertTrue(recorder.tripHistory.value.single().points.isEmpty())

        recorder.deleteTrip(finished.id)
        recorder.flushPendingWrites()
        assertFalse("deleteTrip removes the full trip", tripFile.exists())
        assertFalse("deleteTrip removes the sidecar", indexFile.exists())
        assertTrue(recorder.tripHistory.value.isEmpty())

        // A second trip, then clear all: the non-empty index/ directory must go too.
        recorder.startTrip()
        drive(recorder, 5)
        val second = recorder.finishTrip()!!
        recorder.flushPendingWrites()
        assertTrue(File(trips, "index/${second.id}.json").isFile)

        recorder.clearAllTripData()
        recorder.flushPendingWrites()
        assertFalse("Trip files removed", File(trips, "${second.id}.json").exists())
        assertFalse("Index directory contents removed", File(trips, "index/${second.id}.json").exists())
        assertFalse("Index directory removed", File(trips, "index").exists())
        assertTrue(recorder.tripHistory.value.isEmpty())
    }

    @Test
    fun oldSummarySidecarIsRebuiltFromTheFullTripAtStartup() {
        val trips = tmp.newFolder("trips")
        val exports = tmp.newFolder("exports")
        File(trips, "index").mkdirs()
        // Old full trip: no knockEpisodes / misfire fields, only a point log.
        val fullJson = """
            {"id":"a","title":"Old trip","startTime":1000,"endTime":3000,"distanceKm":1.0,
             "points":[
               {"t":1000,"spd":50,"rpm":2000,"load":30,"dfco":false,"kr":-2.0,"fill":0.9},
               {"t":2000,"spd":55,"rpm":2100,"load":31,"dfco":false,"kr":-1.0,"fill":0.9,"knockFlag":true},
               {"t":3000,"spd":60,"rpm":2200,"load":32,"dfco":false,"kr":0.0,"fill":0.9}
             ]}
        """.trimIndent()
        File(trips, "a.json").writeText(fullJson)
        // Old sidecar: no summaryVersion and no derived episodes.
        File(trips, "index/a.json").writeText(
            """{"id":"a","title":"Old trip","startTime":1000,"endTime":3000,"pointCount":3}"""
        )

        val recorder = TripRecorder(trips, exports)
        recorder.awaitReady()

        val summary = recorder.tripHistory.value.single()
        assertEquals("Startup must rebuild the sidecar and derive episodes", 1, summary.knockEpisodes.size)
        assertTrue(summary.knockEpisodes.single().derivedFromPoints)

        val rebuilt = org.json.JSONObject(File(trips, "index/a.json").readText())
        // The rebuilt sidecar is stamped with the current version; this is what makes the next
        // startup trust it instead of rebuilding again. (Kept relative so a version bump here
        // does not have to be chased through the tests.)
        assertEquals(TripSession.SUMMARY_VERSION, rebuilt.optInt("summaryVersion", 0))
        assertEquals(1, rebuilt.getJSONArray("knockEpisodes").length())
    }

    @Test
    fun oldJsonWithoutCachedDerivedValuesStillLoads() {
        val legacy = """
            {"id":"legacy","title":"Old trip","startTime":1000,"endTime":3000,
             "distanceKm":2.0,"fuelConsumedLiters":0.2,
             "points":[
               {"t":1000,"lat":49.1,"lon":-122.1,"spd":50,"rpm":1500,"load":30,"dfco":false},
               {"t":2000,"lat":49.2,"lon":-122.2,"spd":51,"rpm":1600,"load":31,"dfco":false}
             ]}
        """.trimIndent()
        val direct = TripSession.fromJsonString(legacy)
        assertNotNull(direct)
        assertNull("Old files have no cached counts", direct!!.storedPointCount)
        assertEquals(2, direct.pointCount)
        assertTrue(direct.hasGpsRoute)

        val trips = tmp.newFolder("trips")
        File(trips, "legacy.json").writeText(legacy)
        val recorder = TripRecorder(trips, tmp.newFolder("exports"))
        recorder.awaitReady()
        val summary = recorder.tripHistory.value.single()
        assertEquals(2, summary.pointCount)
        assertTrue(summary.hasGpsRoute)
        assertEquals(2, recorder.loadFullTripBlocking("legacy")!!.points.size)
    }

    @Test
    fun crashRecoveredTripIsDeliveredByFinishedTripsIncludingRecovered() = runBlocking {
        val trips = tmp.newFolder("trips")
        val exports = tmp.newFolder("exports")
        val now = System.currentTimeMillis()
        val start = now - 60 * 60 * 1000L
        val points = (0 until 10).map { i ->
            TripPoint(
                timestamp = start + i * 1000L,
                latitude = 49.0 + i * 0.001,
                longitude = -122.0 - i * 0.001,
                speedKmh = 50f,
                engineRpm = 1500f,
                isDfcoActive = false
            )
        }
        val summary = TripSession(
            id = "recovered1",
            title = "Recovered",
            startTime = start,
            distanceKm = 1.5f,
            points = emptyList()
        )
        // Crash journal: S line (summary, no points) + P line (points), last point >15 min old.
        File(trips, "active_trip.journal").writeText(
            "S" + summary.toJsonString() + "\n" +
                "P" + TripSession(points = points).toJsonString() + "\n"
        )

        val recorder = TripRecorder(trips, exports)
        val recovered = withTimeout(10_000L) { recorder.finishedTripsIncludingRecovered().first() }
        assertEquals("recovered1", recovered.id)
        assertEquals(10, recovered.points.size)
        assertEquals(points.first().timestamp, recovered.points.first().timestamp)
    }
}
